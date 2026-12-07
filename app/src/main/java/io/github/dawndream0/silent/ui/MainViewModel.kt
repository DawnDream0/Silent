package io.github.dawndream0.silent.ui

import android.app.AppOpsManager
import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.dawndream0.silent.AppCrash
import io.github.dawndream0.silent.AppServices
import io.github.dawndream0.silent.core.AppPolicy
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.BlockEvent
import io.github.dawndream0.silent.core.Keys
import io.github.dawndream0.silent.core.PermissionCatalog
import io.github.dawndream0.silent.core.PermissionEntry
import io.github.dawndream0.silent.core.PolicySnapshot
import io.github.dawndream0.silent.core.PolicyStore
import io.github.dawndream0.silent.core.PrivateStore
import io.github.dawndream0.silent.core.SpecialAccessCatalog
import io.github.dawndream0.silent.core.SpecialAccessEntry
import io.github.dawndream0.silent.core.State
import io.github.dawndream0.silent.core.StatsSnapshot
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One installed instance. `userId != 0` means a dual app (应用分身): same package, own uid,
 * completely independent policy.
 */
data class AppEntry(
    val uid: Int,
    val pkg: String,
    val label: String,
    val userId: Int,
    val system: Boolean,
    val version: String,
) {
    val dual: Boolean get() = userId != 0
}

data class DetailPermission(
    val permission: String,
    val label: String,
    val group: String,
    val protection: Int,
    val kindText: String,
    val dangerous: Boolean,
    /** Normal permission checked at a concrete service entry point (WAKE_LOCK, FGS...). */
    val runtimeEnforced: Boolean,
    /** null when the instance lives in another user and the app cannot ask the framework. */
    val granted: Boolean?,
    /** Backing app-op, present only when "忽略" can be applied. */
    val op: String?,
)

data class AppDetail(
    val uid: Int,
    val pkg: String,
    val permissions: List<DetailPermission>,
    val ops: List<SpecialAccessEntry>,
    val loadError: String? = null,
)

data class UiState(
    val connected: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val capabilities: Long = 0L,
    val systemServer: String = "",
    val policy: PolicySnapshot = PolicySnapshot.EMPTY,
    val apps: List<AppEntry> = emptyList(),
    val detail: AppDetail? = null,
    val stats: StatsSnapshot? = null,
    /** uid -> runtime permissions the system really granted (published for other users). */
    val grantedByUid: Map<Int, Set<String>> = emptyMap(),
    val heartbeat: Long = 0L,
    val loadingApps: Boolean = true,
    /** False when the remote preference group could not be obtained / written. */
    val policyReady: Boolean = false,
    val policyRev: Long = 0L,
    val policyError: String? = null,
    /** Stack trace of the last UI crash, if the app recorded one. */
    val lastCrash: String? = null,
    val hotReloading: Boolean = false,
    val hotReloadResult: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var store: PolicyStore? = null
    private var serviceRef: XposedService? = null
    private var systemTarget: HookedTarget? = null

    /** Stats are only refreshed while the UI is visible; no 5-second background polling. */
    private var foreground = false
    private var statsJob: Job? = null

    /** `getPermissionInfo` is a binder call; the catalogue does not change while the app runs. */
    private val permissionCache = ConcurrentHashMap<String, PermissionEntry>()

    private var lastPermsRaw: String? = null

    private data class ServiceInfo(
        val name: String,
        val version: String,
        val api: Int,
        val capabilities: Long,
        val targets: List<HookedTarget>,
    )

    private data class PublishedStats(
        val snapshot: StatsSnapshot?,
        val heartbeat: Long,
        val permsRaw: String?,
        val granted: Map<Int, Set<String>>?,
    )

    init {
        _state.update { it.copy(lastCrash = AppCrash.read(getApplication<Application>())) }
        viewModelScope.launch {
            AppServices.service.collect { bindService(it) }
        }
        viewModelScope.launch {
            loadApps()
        }
    }

    /**
     * Called from Activity.onStart/onStop. Starting the loop requests one fresh system snapshot
     * immediately; stopping it cancels the pending tick. The interval is intentionally lower than
     * the old 5 seconds because each tick now asks system_server for a BatteryStats snapshot.
     */
    fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (active) startStatsLoop() else stopStatsLoop()
    }

    private fun startStatsLoop() {
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            while (isActive && foreground) {
                refreshStats()
                delay(STATS_REFRESH_MS)
            }
        }
    }

    private fun stopStatsLoop() {
        statsJob?.cancel()
        statsJob = null
    }

    private suspend fun bindService(service: XposedService?) {
        serviceRef = service
        if (service == null) {
            store = null
            systemTarget = null
            _state.update {
                it.copy(
                    connected = false,
                    systemServer = "",
                    policy = PolicySnapshot.EMPTY,
                    detail = null,
                    policyReady = false,
                    policyError = "LSPosed 服务已断开",
                )
            }
            return
        }

        val info = withContext(Dispatchers.IO) {
            try {
                val api = service.apiVersion
                ServiceInfo(
                    name = service.frameworkName,
                    version = service.frameworkVersion,
                    api = api,
                    capabilities = service.frameworkProperties,
                    targets = if (api >= 102) {
                        runCatching { service.runningTargets }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    },
                )
            } catch (_: Throwable) {
                null
            }
        }

        if (info == null) {
            store = null
            serviceRef = null
            systemTarget = null
            _state.update {
                it.copy(
                    connected = false,
                    systemServer = "",
                    policyReady = false,
                    policyError = "无法读取 LSPosed 服务信息",
                )
            }
            return
        }

        // getRemotePreferences can fail transiently while LSPosed is still wiring the module;
        // retry instead of leaving the UI permanently read-only.
        var prefs: android.content.SharedPreferences? = null
        var lastError: String? = null
        for (attempt in 0 until 4) {
            prefs = withContext(Dispatchers.IO) {
                try {
                    service.getRemotePreferences(Keys.GROUP)
                } catch (t: Throwable) {
                    lastError = t.javaClass.simpleName + ": " + t.message
                    null
                }
            }
            if (prefs != null) break
            delay(400L + attempt * 400L)
        }
        store = prefs?.let { PolicyStore(it) }
        val policy = withContext(Dispatchers.IO) {
            try {
                store?.snapshot() ?: PolicySnapshot.EMPTY
            } catch (t: Throwable) {
                lastError = "读取策略失败: " + (t.message ?: t.javaClass.simpleName)
                PolicySnapshot.EMPTY
            }
        }

        val target = info.targets.firstOrNull {
            val n = it.processName
            n == "system" || n.contains("system_server")
        }
        systemTarget = target

        _state.update {
            it.copy(
                connected = true,
                frameworkName = info.name,
                frameworkVersion = info.version,
                apiVersion = info.api,
                capabilities = info.capabilities,
                systemServer = when {
                    target != null -> "已注入 · PID ${target.pid}"
                    info.targets.isNotEmpty() -> "作用域进程 ${info.targets.size} 个，未发现 system_server"
                    else -> "未发现运行中的作用域进程"
                },
                policy = policy,
                policyReady = store != null,
                policyRev = policy.rev,
                policyError = if (store == null) {
                    "远端配置不可写${lastError?.let { "（$it）" } ?: ""}"
                } else null,
            )
        }

        // Ask system_server once for the dual-app inventory; the list itself is refreshed
        // manually from the app screen, not by a 30-second timer.
        viewModelScope.launch {
            syncDualInstances(_state.value.apps)
            if (foreground) startStatsLoop()
        }
    }

    private suspend fun loadApps() {
        val app = getApplication<Application>()
        val list = withContext(Dispatchers.IO) {
            runCatching { enumerate() }.getOrDefault(emptyList())
        }
        _state.update { it.copy(apps = list.distinctBy { it.pkg to it.userId }, loadingApps = false) }
        syncDualInstances(list)
    }

    /** Manual refresh from the app list. Re-enumerates the local user once, then asks the module. */
    fun refreshApps() {
        if (_state.value.loadingApps) return
        viewModelScope.launch {
            _state.update { it.copy(loadingApps = true) }
            val list = withContext(Dispatchers.IO) {
                runCatching { enumerate() }.getOrDefault(emptyList())
            }
            _state.update {
                it.copy(
                    apps = list.distinctBy { entry -> entry.pkg to entry.userId },
                    loadingApps = false,
                )
            }
            syncDualInstances(list)
        }
    }

    private suspend fun syncDualInstances(current: List<AppEntry>) {
        val store = this.store ?: return
        val app = getApplication<Application>()
        withContext(Dispatchers.IO) { store.requestApps() }
        // The system_server scan is asynchronous. Wait for the private inventory to appear instead
        // of merging an empty snapshot once; a cold scan of ~30 instances can exceed 800 ms.
        repeat(3) { attempt ->
            delay(if (attempt == 0) 800L else 700L)
            val published = withContext(Dispatchers.IO) { PrivateStore.apps(app) != null }
            if (!published) return@repeat
            val fresh = withContext(Dispatchers.IO) {
                runCatching { mergeInstances(current) }.getOrDefault(current)
            }
            if (fresh != current) _state.update { it.copy(apps = fresh) }
            return
        }
    }

    private fun enumerate(): List<AppEntry> {
        val app = getApplication<Application>()
        val pm = app.packageManager
        @Suppress("DEPRECATION")
        val packages = pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        return packages.mapNotNull { pi ->
            val ai = pi.applicationInfo ?: return@mapNotNull null
            if (pi.packageName == app.packageName) return@mapNotNull null
            val systemUid = ai.uid < 10_000
            val rawLabel = runCatching { ai.loadLabel(pm).toString() }
                .getOrDefault(pi.packageName)
                .ifBlank { pi.packageName }
            val label = rawLabel
            AppEntry(
                uid = ai.uid,
                pkg = pi.packageName,
                label = label,
                userId = ai.uid / 100_000,
                system = systemUid || (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                version = pi.versionName ?: "",
            )
        }.distinctBy { it.pkg to it.userId }
            .sortedWith(compareBy({ it.system }, { it.label.lowercase() }))
    }

    /** Adds the dual app instances published by system_server to the local list. */
    private fun mergeInstances(current: List<AppEntry>): List<AppEntry> {
        val app = getApplication<Application>()
        val pm = app.packageManager
        val raw = PrivateStore.apps(app)
        val instances = StatsSnapshot.instancesFromJson(raw)
        if (instances.isEmpty()) return current

        val byKey = current.associateBy { it.pkg to it.userId }.toMutableMap()
        for (instance in instances) {
            val key = instance.pkg to instance.userId
            val existing = byKey[key]
            val main = byKey[instance.pkg to 0]
            val pmInfo = runCatching {
                pm.getApplicationInfo(instance.pkg, PackageManager.ApplicationInfoFlags.of(0))
            }.getOrNull()
            val pmLabel = pmInfo?.let {
                runCatching { it.loadLabel(pm).toString() }.getOrNull()
            }
            val label = listOfNotNull(
                main?.label,
                pmLabel,
                instance.label,
                existing?.label,
            ).firstOrNull {
                it.isNotBlank() && it != instance.pkg
            } ?: instance.pkg
            val pmSystem = pmInfo != null &&
                (pmInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val version = listOfNotNull(
                existing?.version,
                main?.version,
                instance.version,
            ).firstOrNull { it.isNotEmpty() }.orEmpty()
            byKey[key] = AppEntry(
                uid = existing?.uid ?: instance.uid,
                pkg = instance.pkg,
                label = label,
                userId = instance.userId,
                system = existing?.system == true || main?.system == true ||
                    instance.system || pmSystem,
                version = version,
            )
        }
        return byKey.values.sortedWith(compareBy({ it.system }, { it.label.lowercase() }))
    }

    fun openApp(uid: Int, pkg: String) {
        viewModelScope.launch { refreshDetail(uid, pkg) }
    }

    fun closeApp() {
        _state.update { it.copy(detail = null) }
    }

    private suspend fun refreshDetail(uid: Int, pkg: String) {
        val app = getApplication<Application>()
        val entry = _state.value.apps.firstOrNull { it.uid == uid && it.pkg == pkg }
        val detail = withContext(Dispatchers.IO) {
            try {
                val pm = app.packageManager
                @Suppress("DEPRECATION")
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                AppDetail(uid, pkg, permissions(pm, pi, entry), SpecialAccessCatalog.entries)
            } catch (t: Throwable) {
                AppDetail(uid, pkg, emptyList(), SpecialAccessCatalog.entries, t.message)
            }
        }
        _state.update { it.copy(detail = detail) }
    }

    /**
     * Every permission the app declares, sorted by risk: dangerous first, ordinary second,
     * signature/privileged last. For a dual app the manifest is identical, but the framework
     * grant state of that user is not readable from here, so it is reported as unknown.
     */
    private fun permissions(pm: PackageManager, pi: PackageInfo, app: AppEntry?): List<DetailPermission> {
        val requested = pi.requestedPermissions ?: return emptyList()
        val entries = requested.distinct().map { name ->
            permissionCache.getOrPut(name) { PermissionCatalog.entry(pm, name) }
        }.sortedWith { a, b -> PermissionCatalog.compare(a, b) }
        val published = if (app != null && app.dual) {
            _state.value.grantedByUid[app.uid]
        } else {
            null
        }

        return entries.map { entry ->
            DetailPermission(
                permission = entry.permission,
                label = entry.label,
                group = entry.group,
                protection = entry.protection,
                kindText = entry.kindText,
                dangerous = entry.dangerous,
                runtimeEnforced = entry.runtimeEnforced,
                granted = when {
                    app?.dual != true -> isGranted(pm, pi, entry.permission)
                    published != null && entry.dangerous -> entry.permission in published
                    else -> null
                },
                op = permissionOp(entry.permission),
            )
        }
    }

    private fun permissionOp(permission: String): String? = try {
        AppOpsManager.permissionToOp(permission)
    } catch (_: Throwable) {
        null
    }

    private fun isGranted(pm: PackageManager, pi: PackageInfo, permission: String): Boolean {
        val byChecker = try {
            pm.checkPermission(permission, pi.packageName) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        if (byChecker) return true
        val requested = pi.requestedPermissions ?: return false
        val index = requested.indexOf(permission)
        if (index < 0) return false
        val flags = pi.requestedPermissionsFlags ?: return false
        return index < flags.size && (flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
    }

    private suspend fun refreshStats() {
        // The statistics switch is authoritative: do not keep writing request tokens or reading
        // Global values when the user has turned statistics off.
        if (!_state.value.policy.statsEnabled) return
        val app = getApplication<Application>()
        val previousPerms = lastPermsRaw
        // Ask system_server for one snapshot before reading. The token write is tiny and runs on
        // IO; the actual JSON publication happens on the stats worker, not here.
        val requestedAt = withContext(Dispatchers.IO) { store?.requestStats() } ?: 0L
        delay(250)

        fun readPublished(): PublishedStats {
            val statsJson = PrivateStore.stats(app)
            val heartbeat = PrivateStore.heartbeat(app)
            val permsRaw = PrivateStore.perms(app)
            return PublishedStats(
                snapshot = StatsSnapshot.fromJson(statsJson),
                heartbeat = heartbeat,
                permsRaw = permsRaw,
                granted = if (permsRaw != previousPerms) {
                    StatsSnapshot.grantedFromJson(permsRaw)
                } else {
                    null
                },
            )
        }

        var result = withContext(Dispatchers.IO) { readPublished() }
        // BatteryStats reflection can take longer than one 250 ms window on a cold system_server.
        // Re-read once instead of leaving the UI on the previous (often all-zero) snapshot until
        // the next 15-second tick.
        if (requestedAt > 0L &&
            (result.snapshot == null || result.snapshot.timestamp < requestedAt)
        ) {
            delay(400)
            result = withContext(Dispatchers.IO) { readPublished() }
        }
        val grantedChanged = result.granted != null
        if (grantedChanged) lastPermsRaw = result.permsRaw
        if (store != null) refreshPolicy()
        val detail = _state.value.detail
        _state.update {
            it.copy(
                stats = result.snapshot,
                heartbeat = result.heartbeat,
                grantedByUid = result.granted ?: it.grantedByUid,
            )
        }
        if (grantedChanged && detail != null) refreshDetail(detail.uid, detail.pkg)
    }

    // ---------------------------------------------------------------------------------------
    // Policy setters. All of them are keyed by uid.
    // ---------------------------------------------------------------------------------------

    fun setWakeLock(uid: Int, pkg: String, blocked: Boolean) {
        store?.setWakeLock(uid, pkg, blocked)
        refreshPolicy()
    }

    fun setWakeLockTag(uid: Int, pkg: String, tag: String, blocked: Boolean) {
        store?.setWakeLockTag(uid, pkg, tag, blocked)
        refreshPolicy()
    }

    fun setAlarm(uid: Int, pkg: String, blocked: Boolean) {
        store?.setAlarm(uid, pkg, blocked)
        refreshPolicy()
    }

    fun setAlarmTag(uid: Int, pkg: String, key: String, blocked: Boolean) {
        store?.setAlarmTag(uid, pkg, key, blocked)
        refreshPolicy()
    }

    fun setPermission(uid: Int, pkg: String, permission: String, state: Int) {
        val ok = store?.setPermission(uid, pkg, permission, state) ?: false
        // Always refresh: RemotePreferences updates its local map before the server commit, so the
        // badge can reflect the new state even if the binder write reports a transient failure.
        refreshPolicy()
        if (!ok) {
            _state.update {
                it.copy(policyReady = false, policyError = "权限状态写入失败，远端配置未连接")
            }
            return
        }
        // Remote preferences may propagate to system_server asynchronously; verify again shortly.
        viewModelScope.launch {
            delay(350)
            refreshPolicy()
        }
        when (state) {
            State.DEFAULT -> pruneLater(uid, permission, null)
            State.DENY, State.ALLOW, State.IGNORE -> {
                viewModelScope.launch {
                    delay(1_200)
                    refreshDetail(uid, pkg)
                }
            }
        }
    }

    fun setAppOp(uid: Int, pkg: String, op: String, state: Int) {
        val ok = store?.setAppOp(uid, pkg, op, state) ?: false
        refreshPolicy()
        if (!ok) {
            _state.update {
                it.copy(policyReady = false, policyError = "特殊访问状态写入失败，远端配置未连接")
            }
            return
        }
        if (state == State.DEFAULT) pruneLater(uid, null, op)
    }

    /**
     * A DEFAULT entry must reach system_server once so the real state is restored, then the key
     * is removed. Otherwise an app would stay in the "已配置" list forever.
     */
    private fun pruneLater(uid: Int, permission: String?, op: String?) {
        viewModelScope.launch {
            delay(45_000)
            if (permission != null) store?.dropPermission(uid, permission)
            if (op != null) store?.dropAppOp(uid, op)
            refreshPolicy()
        }
    }

    /** Reverts every rule of one instance: permissions, ops, wake locks, alarms. */
    fun restoreApp(uid: Int, pkg: String) {
        val policy = _state.value.policy.apps[uid] ?: return
        policy.activePermissions.keys.forEach { setPermission(uid, pkg, it, State.DEFAULT) }
        policy.activeAppOps.keys.forEach { setAppOp(uid, pkg, it, State.DEFAULT) }
        policy.wakeLockTags.forEach { setWakeLockTag(uid, pkg, it, false) }
        policy.alarmTags.forEach { setAlarmTag(uid, pkg, it, false) }
        setWakeLock(uid, pkg, false)
        setAlarm(uid, pkg, false)
        viewModelScope.launch {
            delay(90_000)
            store?.clearApp(uid)
            refreshPolicy()
        }
    }

    /** Writes every rule of every configured instance back to default. */
    fun restoreAll() {
        _state.value.policy.apps.values.toList().forEach { restoreApp(it.uid, it.packageName) }
    }

    fun setGlobalEnabled(enabled: Boolean) {
        store?.setGlobalEnabled(enabled)
        refreshPolicy()
    }

    fun setPermissionEnforce(enabled: Boolean) {
        store?.setPermissionEnforce(enabled)
        refreshPolicy()
    }

    fun setStatsEnabled(enabled: Boolean) {
        store?.setStatsEnabled(enabled)
        refreshPolicy()
        if (enabled) {
            viewModelScope.launch {
                delay(400)
                refreshStats()
            }
        }
    }

    fun setBlockStatsEnabled(enabled: Boolean) {
        store?.setBlockStatsEnabled(enabled)
        refreshPolicy()
        // Enabling must be visible before the next tick; disabling must also replace the frozen
        // counts with the freshly cleared snapshot.
        viewModelScope.launch {
            delay(if (enabled) 400 else 800)
            refreshStats()
        }
    }

    /** Clear all counters in system_server and immediately blank the UI snapshot. */
    fun resetStats() {
        val ok = store?.resetStats() ?: false
        if (!ok) {
            _state.update { it.copy(policyError = "统计重置写入失败，远端配置未连接") }
            return
        }
        _state.update { it.copy(stats = null, policyError = null) }
        refreshPolicy()
        viewModelScope.launch {
            delay(1_500)
            refreshStats()
        }
    }

    /** Re-read the latest diagnostics/statistics snapshot, used by the Hook dialog. */
    fun refreshNow() {
        viewModelScope.launch { refreshStats() }
    }

    private fun refreshPolicy() {
        val store = this.store
        if (store == null) {
            _state.update { it.copy(policyReady = false, policyError = "远端配置不可写，修改不会生效") }
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { store.snapshot() }
            }
            result.fold(
                onSuccess = { snapshot ->
                    _state.update {
                        it.copy(
                            policy = snapshot,
                            policyReady = true,
                            policyRev = snapshot.rev,
                            policyError = null,
                        )
                    }
                },
                onFailure = { t ->
                    _state.update {
                        it.copy(
                            policyReady = false,
                            policyError = "策略同步失败: " + (t.message ?: t.javaClass.simpleName),
                        )
                    }
                },
            )
        }
    }

    /** Ask LSPosed to reload Silent inside system_server without restarting the device. */
    fun hotReloadSystemServer() {
        val service = serviceRef
        val target = systemTarget
        if (service == null || target == null) {
            _state.update {
                it.copy(
                    hotReloadResult = "没有找到运行中的 system_server 目标；请确认作用域勾选「系统框架」并已注入",
                )
            }
            return
        }
        _state.update { it.copy(hotReloading = true, hotReloadResult = null) }
        try {
            service.hotReloadModule(
                target,
                Bundle(),
                object : XposedService.HotReloadCallback {
                    override fun onHotReloadResult(target: HookedTarget, result: HotReloadResult) {
                        val text = buildString {
                            append(result.status)
                            result.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
                        }
                        _state.update { it.copy(hotReloading = false, hotReloadResult = text) }
                        viewModelScope.launch {
                            delay(1_200)
                            refreshStats()
                            refreshPolicy()
                        }
                    }
                },
            )
        } catch (t: Throwable) {
            _state.update {
                it.copy(
                    hotReloading = false,
                    hotReloadResult = "触发失败: " + (t.message ?: t.javaClass.simpleName),
                )
            }
        }
    }

    fun clearCrash() {
        AppCrash.clear(getApplication<Application>())
        _state.update { it.copy(lastCrash = null) }
    }

    fun policyFor(uid: Int): AppPolicy? = _state.value.policy.apps[uid]

    fun permissionState(uid: Int, permission: String): Int =
        _state.value.policy.apps[uid]?.permissions?.get(permission) ?: State.DEFAULT

    fun appOpState(uid: Int, op: String): Int =
        _state.value.policy.apps[uid]?.appOps?.get(op) ?: State.DEFAULT

    fun wakeLockTagBlocked(uid: Int, tag: String): Boolean =
        _state.value.policy.apps[uid]?.wakeLockTags?.contains(tag) == true

    fun statFor(uid: Int) = _state.value.stats?.apps?.firstOrNull { it.uid == uid }

    fun eventsFor(uid: Int) = _state.value.stats?.events?.filter { it.uid == uid }?.takeLast(10)?.reversed()
        ?: emptyList()

    private companion object {
        /**
         * Foreground refresh interval. The old loop ran every 5 seconds and parsed on the main
         * thread; this one is deliberately slower and only runs while the activity is started.
         */
        const val STATS_REFRESH_MS = 15_000L
    }
}
