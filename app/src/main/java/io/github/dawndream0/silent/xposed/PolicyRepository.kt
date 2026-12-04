package io.github.dawndream0.silent.xposed

import android.app.AppOpsManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log
import io.github.dawndream0.silent.core.AppPolicy
import io.github.dawndream0.silent.core.Keys
import io.github.dawndream0.silent.core.PolicyParser
import io.github.dawndream0.silent.core.PolicySnapshot
import io.github.dawndream0.silent.core.State
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Owns the policy snapshot inside system_server.
 *
 * Remote preferences are read-only in hooked processes, so this class only reads. Every change is
 * applied to the real system state (dangerous permissions + app ops) on a worker thread.
 * Everything is keyed by uid, so a dual app (应用分身) is reconciled independently.
 */
internal class PolicyRepository(
    private val xp: XposedInterface,
    initialContext: Context?,
    private val stats: StatsReporter,
) {
    @Volatile
    private var context: Context? = initialContext

    private fun ctx(): Context? = context ?: SystemContext.get()?.also { context = it }

    @Volatile
    var current: PolicySnapshot = PolicySnapshot.EMPTY
        private set

    /** uid -> non-default permission states, used on the permission check hot path. */
    @Volatile
    private var statesByUid: Map<Int, Map<String, Int>> = emptyMap()

    /** package -> appId, to rebuild a uid from `(pkg, ..., userId)` style signatures. */
    @Volatile
    private var appIdByPackage: Map<String, Int> = emptyMap()

    /** uid -> package name, cached for stats and for grant/revoke calls. */
    @Volatile
    private var packageByUid: Map<Int, String> = emptyMap()

    private val permBridge = PermissionBridge(xp) { ctx() }
    private val appOps = AppOpsBridge { ctx() }
    private var prefs: SharedPreferences? = null
    private var loadedOnce = false
    private var lastStatsResetAt = 0L

    /**
     * Kept in a strong field: RemotePreferences stores listeners in a WeakHashMap, so an inline
     * lambda would be collected and configuration changes would silently stop arriving.
     */
    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> scheduleReload() }

    /** Lazily probed accessors for [android.os.WorkSource]. */
    @Volatile
    private var contextReady = false

    private val ignoreHistory = ConcurrentHashMap<Int, MutableSet<String>>()

    private val uidPkgCache = ConcurrentHashMap<Int, String>()

    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "SilentPolicy").apply { isDaemon = true }
    }

    fun start() {
        val p = try {
            xp.getRemotePreferences(Keys.GROUP)
        } catch (t: Throwable) {
            xp.log(Log.ERROR, TAG, "remote preferences unavailable", t)
            null
        }
        prefs = p
        if (p == null) {
            Diagnostics.hook("RemotePreferences", false, "not bound yet, will retry")
        } else {
            Diagnostics.hook("RemotePreferences", true, "group=${Keys.GROUP}")
            try {
                p.registerOnSharedPreferenceChangeListener(prefListener)
            } catch (t: Throwable) {
                xp.log(Log.WARN, TAG, "preference listener unavailable, falling back to polling", t)
            }
            worker.execute { reloadNow(apply = false) }
        }

        worker.scheduleWithFixedDelay({ ensureContext() }, 3, 3, TimeUnit.SECONDS)
        worker.schedule({ reconcile(current) }, 15, TimeUnit.SECONDS)
        worker.schedule({ reconcile(current) }, 90, TimeUnit.SECONDS)
        worker.scheduleWithFixedDelay({ pollRevision() }, 2, 2, TimeUnit.SECONDS)
        worker.scheduleWithFixedDelay({ reconcile(current) }, 30, 30, TimeUnit.MINUTES)
    }

    /**
     * Stops the policy thread and drops every reference to the old generation. The old hook
     * closures may still run until the new generation unhooks them, so [current] is cleared to an
     * empty snapshot first: those calls then fall through to the system instead of blocking a
     * half-retired policy engine.
     */
    fun shutdown() {
        current = PolicySnapshot.EMPTY
        statesByUid = emptyMap()
        appIdByPackage = emptyMap()
        packageByUid = emptyMap()
        ignoreHistory.clear()
        uidPkgCache.clear()
        worker.shutdownNow()
        try {
            prefs?.unregisterOnSharedPreferenceChangeListener(prefListener)
        } catch (_: Throwable) {
            // Unregistering is best effort; the old classloader is dropped afterwards.
        }
        prefs = null
        loadedOnce = false
        contextReady = false
    }

    private fun scheduleReload() {
        worker.schedule({ reloadNow() }, 300, TimeUnit.MILLISECONDS)
    }

    private fun pollRevision() {
        val fresh = try {
            xp.getRemotePreferences(Keys.GROUP)
        } catch (_: Throwable) {
            null
        }
        val p = fresh ?: prefs ?: return
        try {
            val rev = p.getLong(Keys.REV, -1L)
            if (!loadedOnce || rev != current.rev) {
                if (fresh != null && fresh !== prefs) prefs = fresh
                reloadNow()
            }
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun reloadNow(apply: Boolean = true) {
        // Re-fetch on every reload. RemotePreferences exposes a snapshot map; the framework may
        // hand out a new object after another process commits, and a cached old object would keep
        // returning the stale values forever.
        val p = try {
            xp.getRemotePreferences(Keys.GROUP).also { prefs = it }
        } catch (_: Throwable) {
            prefs
        } ?: return
        val values = try {
            p.all
        } catch (t: Throwable) {
            Log.w(TAG, "read remote preferences failed", t)
            return
        }
        val snapshot = PolicyParser.parse(values)
        if (loadedOnce && snapshot.rev == current.rev &&
            snapshot.enabled == current.enabled &&
            snapshot.permissionEnforce == current.permissionEnforce
        ) {
            return
        }
        loadedOnce = true
        current = snapshot
        if (snapshot.statsResetAt != lastStatsResetAt) {
            lastStatsResetAt = snapshot.statsResetAt
            stats.reset()
        }
        rebuildMaps(snapshot)
        Diagnostics.hook(
            "Policy",
            true,
            "instances=${snapshot.apps.size} configured=${snapshot.configuredAppCount} rev=${snapshot.rev}",
        )
        if (apply) reconcile(snapshot)
    }

    private fun rebuildMaps(snapshot: PolicySnapshot) {
        val pm = ctx()?.packageManager
        val states = HashMap<Int, Map<String, Int>>()
        val appIds = HashMap<String, Int>()
        val packages = HashMap<Int, String>()

        for ((uid, policy) in snapshot.apps) {
            if (uid < FirstApp.Uid) continue
            // PackageManager may not be ready yet. Keep the permission map anyway: permission
            // checks carry the uid/permission directly and must not depend on package resolution.
            if (policy.activePermissions.isNotEmpty()) states[uid] = policy.activePermissions
            val pkg = resolvePackage(uid) ?: policy.packageName.takeIf { it.isNotEmpty() } ?: continue
            packages[uid] = pkg
            appIds.putIfAbsent(pkg, uid % PER_USER_RANGE)
        }

        statesByUid = states
        appIdByPackage = appIds
        packageByUid = packages
        stats.hookMaps(packages)
        Diagnostics.hook(
            "PermissionMap",
            true,
            "states=${states.size} packages=${packages.size} pm=${pm != null}",
        )
        if (pm != null) {
            Diagnostics.hook("PolicyContext", true, "PackageManager 就绪，权限对账已可用")
        } else {
            Diagnostics.hook("PolicyContext", false, "等待 PackageManager，稍后自动重试")
        }
    }

    private fun resolvePackage(uid: Int): String? {
        uidPkgCache[uid]?.let { return it.ifEmpty { null } }
        val name = try {
            ctx()?.packageManager?.getNameForUid(uid)
        } catch (_: Throwable) {
            null
        } ?: return null
        val pkg = name.substringBefore(':')
        uidPkgCache[uid] = pkg
        return pkg
    }

    // ---------------------------------------------------------------------------------------
    // Hook-side queries. These run on hot paths, so they must stay allocation free.
    // ---------------------------------------------------------------------------------------

    fun policyForUid(uid: Int): AppPolicy? {
        val snapshot = current
        if (!snapshot.enabled) return null
        return snapshot.apps[uid]
    }

    fun shouldBlockWakeLock(uid: Int, tag: String): Boolean {
        val app = policyForUid(uid) ?: return false
        return app.wakeLockBlocked || (tag.isNotEmpty() && tag in app.wakeLockTags)
    }

    fun shouldBlockAlarm(uid: Int, key: String): Boolean {
        val app = policyForUid(uid) ?: return false
        return app.alarmBlocked || (key.isNotEmpty() && key in app.alarmTags)
    }

    fun packageNameOf(uid: Int): String = packageByUid[uid] ?: stats.packageOf(uid)

    /** A permission check that must be answered by the module instead of the system. */
    data class PermissionHit(val uid: Int, val permission: String, val state: Int)

    /**
     * Value-based permission matcher: works for old `(perm, pid, uid)`, new
     * `(pkg, perm, deviceId, userId)` and `(uid, perm, deviceId)` style signatures.
     *
     * v1.3.5 起 DENY 和 IGNORE 都返回拒绝：IGNORE 仍会尽量写入 AppOps MODE_IGNORED，但不再依赖
     * AppOps 单独兜底，避免在 HyperOS 上变成事实放行。ALLOW 返回授予，DEFAULT 放行给系统。
     */
    fun matchPermission(args: List<Any?>): PermissionHit? {
        val states = statesByUid
        if (states.isEmpty()) return null

        // Case 1: the uid itself is one of the arguments.
        for (arg in args) {
            if (arg !is Int) continue
            val permissions = states[arg] ?: continue
            for (other in args) {
                if (other is String) {
                    val state = permissions[other] ?: continue
                    return PermissionHit(arg, other, state)
                }
            }
        }

        // Case 2: (packageName, permission, deviceId, userId) - rebuild the uid from appId.
        for (arg in args) {
            if (arg !is String) continue
            val appId = appIdByPackage[arg] ?: continue
            for (other in args) {
                if (other !is Int) continue
                val uid = other * PER_USER_RANGE + appId
                val permissions = states[uid] ?: continue
                for (perm in args) {
                    if (perm is String && perm != arg) {
                        val state = permissions[perm] ?: continue
                        return PermissionHit(uid, perm, state)
                    }
                }
            }
        }
        return null
    }

    // ---------------------------------------------------------------------------------------
    // Reconciliation against the real system state.
    // ---------------------------------------------------------------------------------------

    private fun ensureContext() {
        if (contextReady) return
        val c = ctx() ?: return
        if (c.packageManager == null) return
        contextReady = true
        Diagnostics.hook("PolicyContext", true, "PackageManager 就绪，权限对账已可用")
        rebuildMaps(current)
        if (current.apps.isNotEmpty()) reconcile(current)
    }

    private fun reconcile(snapshot: PolicySnapshot) {
        val ctx = ctx() ?: return
        if (!snapshot.enabled) return
        rebuildMaps(snapshot)
        val pm = ctx.packageManager

        Diagnostics.hook("PermissionBridge", permBridge.available, permBridge.status())

        // v1.3 不再调用 grant/revoke 修改系统授权，只做一次性修复：把 v1.1 时代真实撤销过的
        // 危险权限还回系统，避免升级后应用仍处于被撤销状态。
        migrateRealState(pm, snapshot)

        for ((uid, policy) in snapshot.apps) {
            if (uid < FirstApp.Uid) continue
            val pkg = packageByUid[uid] ?: continue

            for ((permission, state) in policy.permissions) {
                try {
                    applyPermission(pkg, permission, state, uid)
                } catch (t: Throwable) {
                    stats.noteError("Permission:$pkg", describe(t))
                }
            }

            for ((op, state) in policy.appOps) {
                try {
                    applyAppOp(pkg, op, state, uid)
                } catch (t: Throwable) {
                    stats.noteError("AppOp:$pkg", describe(t))
                }
            }
        }

        Diagnostics.hook("AppOps", appOps.available, if (appOps.available) "available" else "setMode not found")
    }

    /**
     * Permissions are enforced by [PermissionHook]; the only system state we still touch is the
     * extra AppOps MODE_IGNORED layer kept for the "忽略" semantic.
     */
    private fun applyPermission(pkg: String, permission: String, state: Int, uid: Int) {
        val op = permissionOp(permission) ?: return
        when (state) {
            State.IGNORE -> {
                if (appOps.set(op, uid, pkg, AppOpsManager.MODE_IGNORED) &&
                    appOps.currentMode(op, uid, pkg) == AppOpsManager.MODE_IGNORED
                ) {
                    ignoreHistory.computeIfAbsent(uid) { HashSet() }.add(op)
                }
            }
            else -> {
                val touched = ignoreHistory[uid]?.contains(op) == true
                if (touched && appOps.currentMode(op, uid, pkg) == AppOpsManager.MODE_IGNORED) {
                    appOps.set(op, uid, pkg, AppOpsManager.MODE_DEFAULT)
                }
                if (state == State.DEFAULT) ignoreHistory[uid]?.remove(op)
            }
        }
    }

    /** Restores the real system grants that Silent 1.1 revoked, exactly once after the upgrade. */
    private fun migrateRealState(pm: PackageManager, snapshot: PolicySnapshot) {
        val c = ctx() ?: return
        val done = try {
            android.provider.Settings.Global.getLong(c.contentResolver, Keys.SETTINGS_MIGRATED, 0L)
        } catch (_: Throwable) {
            0L
        }
        if (done >= MIGRATION_VERSION) return

        for ((uid, policy) in snapshot.apps) {
            if (uid < FirstApp.Uid) continue
            val pkg = packageByUid[uid] ?: continue
            for ((permission, _) in policy.permissions) {
                if (!isDangerous(pm, permission)) continue
                if (permBridge.granted(pkg, permission, uid) != false) continue
                permBridge.updateFlags(pkg, permission, FLAG_MASK, 0, uid)
                permBridge.grant(pkg, permission, uid)
            }
        }
        try {
            android.provider.Settings.Global.putLong(
                c.contentResolver,
                Keys.SETTINGS_MIGRATED,
                MIGRATION_VERSION,
            )
        } catch (_: Throwable) {
            // Retried next boot if it fails.
            return
        }
        Diagnostics.hook("PermissionMigration", true, "已把旧版真实撤销的权限还给系统")
    }

    private fun applyAppOp(pkg: String, op: String, state: Int, uid: Int) {
        if (!appOps.available) return
        val desired = when (state) {
            State.ALLOW -> AppOpsManager.MODE_ALLOWED
            State.DENY, State.IGNORE -> AppOpsManager.MODE_IGNORED
            else -> AppOpsManager.MODE_DEFAULT
        }
        if (appOps.currentMode(op, uid, pkg) != desired) {
            if (!appOps.set(op, uid, pkg, desired)) {
                stats.noteError("AppOp:$pkg", "setMode($op) failed")
            }
        }
    }

    private fun resetPermissionOp(pkg: String, op: String?, uid: Int) {
        if (op == null || !appOps.available) return
        if (appOps.currentMode(op, uid, pkg) == AppOpsManager.MODE_IGNORED) {
            appOps.set(op, uid, pkg, AppOpsManager.MODE_DEFAULT)
        }
    }

    private fun permissionOp(permission: String): String? = try {
        AppOpsManager.permissionToOp(permission)
    } catch (_: Throwable) {
        null
    }

    private fun isDangerous(pm: PackageManager, permission: String): Boolean = try {
        val info = pm.getPermissionInfo(permission, 0)
        (info.protectionLevel and 0xF) == 1
    } catch (_: Throwable) {
        false
    }

    private fun describe(t: Throwable): String {
        val cause = (t as? java.lang.reflect.InvocationTargetException)?.cause ?: t
        return "${cause.javaClass.simpleName}: ${cause.message}"
    }

    companion object {
        private const val TAG = "Silent"
        private const val MIGRATION_VERSION = 2L
        private const val PER_USER_RANGE = 100_000

        // PackageManager.FLAG_PERMISSION_USER_SET | FLAG_PERMISSION_USER_FIXED
        private const val FLAG_MASK = 0x1 or 0x2
    }
}
