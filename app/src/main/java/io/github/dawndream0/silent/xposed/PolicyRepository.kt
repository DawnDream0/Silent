package io.github.dawndream0.silent.xposed

import android.app.AppOpsManager
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.dawndream0.silent.core.AppPolicy
import io.github.dawndream0.silent.core.Keys
import io.github.dawndream0.silent.core.PolicyParser
import io.github.dawndream0.silent.core.PolicySnapshot
import io.github.dawndream0.silent.core.State
import io.github.dawndream0.silent.core.SystemRisk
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
    private val inventory: AppInventory,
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

    private val appOps = AppOpsBridge { ctx() }
    private var prefs: SharedPreferences? = null
    private var loadedOnce = false
    @Volatile
    private var lastStatsResetAt = 0L

    /**
     * Kept in a strong field: RemotePreferences stores listeners in a WeakHashMap, so an inline
     * lambda would be collected and configuration changes would silently stop arriving.
     */
    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                // Explicit, low-cost wake-ups requested by the UI. They do not bump the policy
                // revision, so they must not trigger a full policy reload.
                Keys.STATS_REQUEST -> stats.publishNow(request = requestToken(Keys.STATS_REQUEST))
                Keys.APPS_REQUEST -> inventory.refresh()
                // Reset is a one-shot action; apply it immediately instead of waiting for the
                // policy worker, otherwise a busy reconcile can keep old counters visible.
                Keys.STATS_RESET -> {
                    // Do not use the wall-clock fallback here: a synthetic token could be newer
                    // than the real reset timestamp and make the following reload skip the reset.
                    applyStatsReset(storedToken(Keys.STATS_RESET))
                    scheduleReload()
                }
                else -> scheduleReload()
            }
        }

    /** Lazily probed accessors for [android.os.WorkSource]. */
    @Volatile
    private var contextReady = false

    @Volatile
    private var listenerReady = false

    private var prefsRetryScheduled = false

    private var prefsAttempts = 0

    private var contextAttempts = 0

    private val ignoreHistory = ConcurrentHashMap<Int, MutableSet<String>>()

    private val uidPkgCache = ConcurrentHashMap<Int, String>()

    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "SilentPolicy").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    fun start() {
        val bound = bindPreferences()
        if (!bound) schedulePrefsRetry()

        // The listener is the primary event source. Only when it is unavailable do we keep a
        // low-frequency revision check as a fallback; the old 2-second poll is gone.
        if (!listenerReady) {
            worker.scheduleWithFixedDelay({ pollRevision() }, 60, 60, TimeUnit.SECONDS)
        }
        // PackageManager may not be ready during early boot. Retry only until it is; after that
        // there is no context timer left running.
        worker.schedule({ ensureContext() }, 3, TimeUnit.SECONDS)
        // Late package/AppOps reconciliation once the system has settled. Policy changes trigger
        // their own reconcile through the listener, so these are one-shot only.
        worker.schedule({ reconcile(current) }, 15, TimeUnit.SECONDS)
        worker.schedule({ reconcile(current) }, 90, TimeUnit.SECONDS)
    }

    /** Binds remote preferences and registers the change listener. Returns false when not ready. */
    private fun bindPreferences(): Boolean {
        val p = try {
            xp.getRemotePreferences(Keys.GROUP)
        } catch (t: Throwable) {
            xp.log(Log.ERROR, TAG, "remote preferences unavailable", t)
            null
        }
        prefs = p
        if (p == null) {
            Diagnostics.hook("RemotePreferences", false, "not bound yet, will retry")
            return false
        }
        prefsAttempts = 0
        Diagnostics.hook("RemotePreferences", true, "group=${Keys.GROUP}")
        listenerReady = try {
            p.registerOnSharedPreferenceChangeListener(prefListener)
            true
        } catch (t: Throwable) {
            xp.log(Log.WARN, TAG, "preference listener unavailable, falling back to polling", t)
            false
        }
        worker.execute { reloadNow(apply = false) }
        return true
    }

    /** Short retry only until LSPosed exposes the remote preference group. */
    private fun schedulePrefsRetry() {
        if (prefsRetryScheduled || worker.isShutdown || prefsAttempts >= 8) return
        prefsRetryScheduled = true
        prefsAttempts++
        worker.schedule({
            prefsRetryScheduled = false
            if (!worker.isShutdown && prefs == null && !bindPreferences()) {
                schedulePrefsRetry()
            }
        }, 3, TimeUnit.SECONDS)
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
        listenerReady = false
        prefsRetryScheduled = false
        prefsAttempts = 0
        contextAttempts = 0
    }

    private fun scheduleReload() {
        worker.schedule({ reloadNow() }, 300, TimeUnit.MILLISECONDS)
    }

    private fun storedToken(key: String): Long = try {
        prefs?.getLong(key, 0L) ?: 0L
    } catch (_: Throwable) {
        0L
    }

    private fun requestToken(key: String): Long {
        val stored = storedToken(key)
        // The listener can theoretically race the in-memory map update. A wall-clock fallback is
        // still monotonic for the few-hundred-millisecond window between two UI requests.
        return if (stored > 0L) stored else System.currentTimeMillis()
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
            snapshot.permissionEnforce == current.permissionEnforce &&
            snapshot.blockStatsEnabled == current.blockStatsEnabled &&
            snapshot.statsResetAt == current.statsResetAt
        ) {
            return
        }
        loadedOnce = true
        val previous = current
        current = snapshot
        // Turning the test recorder off must also drop stale block counts; otherwise the config
        // page would keep showing numbers that are no longer being maintained.
        if (previous.blockStatsEnabled && !snapshot.blockStatsEnabled) {
            stats.clearBlocks()
        }
        if (snapshot.statsResetAt != lastStatsResetAt) {
            applyStatsReset(snapshot.statsResetAt)
        }
        rebuildMaps(snapshot)
        Diagnostics.hook(
            "Policy",
            true,
            "instances=${snapshot.apps.size} configured=${snapshot.configuredAppCount} rev=${snapshot.rev}",
        )
        if (apply) reconcile(snapshot)
    }

    /**
     * Applies a reset token exactly once. The pref listener and the policy reload can both observe
     * the same timestamp; without this guard reset() would capture a second baseline and hide data
     * that arrived between the two calls.
     */
    private fun applyStatsReset(token: Long): Boolean {
        if (token <= 0L) return false
        var fresh = false
        synchronized(this) {
            if (token > lastStatsResetAt) {
                lastStatsResetAt = token
                fresh = true
            }
        }
        if (fresh) stats.reset()
        return fresh
    }

    private fun rebuildMaps(snapshot: PolicySnapshot) {
        val pm = ctx()?.packageManager
        val states = HashMap<Int, Map<String, Int>>()
        val appIds = HashMap<String, Int>()
        val packages = HashMap<Int, String>()

        for ((uid, policy) in snapshot.apps) {
            val systemUid = uid < FirstApp.Uid
            // Permissions and AppOps stay closed for system UIDs: they are shared by core
            // services, so changing them could destabilise the whole system. Wake locks and
            // alarms are still matched per tag by the hooks below.
            if (snapshot.enabled && snapshot.permissionEnforce &&
                !systemUid && policy.activePermissions.isNotEmpty()
            ) {
                states[uid] = policy.activePermissions
            }
            // PackageManager may not be ready yet. Keep the permission map anyway: permission
            // checks carry the uid/permission directly and must not depend on package resolution.
            val pkg = resolvePackage(uid) ?: policy.packageName.takeIf { it.isNotEmpty() } ?: continue
            packages[uid] = pkg
            if (!systemUid) appIds.putIfAbsent(pkg, uid % PER_USER_RANGE)
        }

        statesByUid = states
        appIdByPackage = appIds
        packageByUid = packages
        stats.hookMaps(packages)
        Diagnostics.hook(
            "PermissionMap",
            snapshot.enabled,
            if (snapshot.enabled) {
                "states=${states.size} packages=${packages.size} pm=${pm != null}"
            } else {
                "Silent disabled: permission map cleared, all checks pass through"
            },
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
        if (SystemRisk.isAlwaysProtectedWakeLock(tag)) return false
        // Never let a blanket switch take down every lock of a shared system UID. Individual
        // tags are still allowed, and the UI marks them with the 【系统】 prefix.
        if (uid < FirstApp.Uid) {
            if (tag.isEmpty() || SystemRisk.isCriticalWakeLock(tag)) return false
            return tag in app.wakeLockTags
        }
        return app.wakeLockBlocked || (tag.isNotEmpty() && tag in app.wakeLockTags)
    }

    fun shouldBlockAlarm(uid: Int, key: String): Boolean {
        val app = policyForUid(uid) ?: return false
        if (uid < FirstApp.Uid) {
            if (key.isEmpty() || SystemRisk.isCriticalAlarmKey(key)) return false
            return key in app.alarmTags
        }
        return app.alarmBlocked || (key.isNotEmpty() && key in app.alarmTags)
    }

    /** Hot-path safe: only the in-memory policy map, never PackageManager. */
    fun packageNameOf(uid: Int): String = packageByUid[uid] ?: ""

    /** A permission check that must be answered by the module instead of the system. */
    data class PermissionHit(val uid: Int, val permission: String, val state: Int)

    /**
     * Value-based permission matcher: works for old `(perm, pid, uid)`, new
     * `(pkg, perm, deviceId, userId)` and `(uid, perm, deviceId)` style signatures.
     *
     * DENY 和 IGNORE 都返回拒绝：IGNORE 仍会尽量写入 AppOps MODE_IGNORED，但不再依赖
     * AppOps 单独兜底，避免在 HyperOS 上变成事实放行。ALLOW 返回授予，DEFAULT 放行给系统。
     */
    fun matchPermission(args: List<Any?>): PermissionHit? {
        // Master switch is authoritative. Without this check the old statesByUid map made
        // permission denial survive after the user turned Silent off.
        if (!current.enabled || !current.permissionEnforce) return null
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
        if (contextReady || worker.isShutdown) return
        val c = ctx()
        if (c == null || c.packageManager == null) {
            // Retry only until PackageManager exists, with a hard cap so a broken boot cannot
            // leave a timer running forever.
            contextAttempts++
            if (contextAttempts <= 8) {
                runCatching {
                    worker.schedule({ ensureContext() }, 15, TimeUnit.SECONDS)
                }
            }
            return
        }
        contextReady = true
        Diagnostics.hook("PolicyContext", true, "PackageManager 就绪，权限对账已可用")
        rebuildMaps(current)
        if (current.apps.isNotEmpty()) reconcile(current)
    }

    private fun reconcile(snapshot: PolicySnapshot) {
        if (!snapshot.enabled || ctx() == null) return
        rebuildMaps(snapshot)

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

    private fun describe(t: Throwable): String {
        val cause = (t as? java.lang.reflect.InvocationTargetException)?.cause ?: t
        return "${cause.javaClass.simpleName}: ${cause.message}"
    }

    companion object {
        private const val TAG = "Silent"
        private const val PER_USER_RANGE = 100_000

    }
}
