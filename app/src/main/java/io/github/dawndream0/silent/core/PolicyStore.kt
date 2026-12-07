package io.github.dawndream0.silent.core

import android.content.SharedPreferences

/**
 * App-side writer for the remote preference policy group.
 *
 * Every mutation bumps [Keys.REV] so system_server can detect the change cheaply.
 * All policies are keyed by uid, so a dual app (应用分身) has its own independent rule set.
 */
class PolicyStore(private val prefs: SharedPreferences) {

    fun snapshot(): PolicySnapshot = PolicyParser.parse(prefs.all)

    fun revision(): Long = prefs.getLong(Keys.REV, 0L)

    fun setGlobalEnabled(enabled: Boolean) = update {
        putBoolean(Keys.GLOBAL_ENABLED, enabled)
    }

    fun setPermissionEnforce(enabled: Boolean) = update {
        putBoolean(Keys.GLOBAL_PERM_ENFORCE, enabled)
    }

    fun setStatsEnabled(enabled: Boolean) = update {
        putBoolean(Keys.GLOBAL_STATS, enabled)
    }

    /** Test-only recording of module-side blocks; off means the hook path only returns verdicts. */
    fun setBlockStatsEnabled(enabled: Boolean) = update {
        putBoolean(Keys.GLOBAL_BLOCK_STATS, enabled)
    }

    /** Asks system_server to clear counters; the timestamp is the idempotence token. */
    fun resetStats() = update {
        putLong(Keys.STATS_RESET, System.currentTimeMillis())
    }

    /**
     * Requests one stats snapshot / one dual-app inventory scan. These tokens deliberately do
     * not bump [Keys.REV]: they are read requests, not policy changes, and must not trigger a
     * full policy reconciliation.
     */
    fun requestStats(): Long = request(Keys.STATS_REQUEST)

    fun requestApps(): Long = request(Keys.APPS_REQUEST)

    private fun request(key: String): Long {
        val at = System.currentTimeMillis()
        return try {
            prefs.edit().putLong(key, at).commit()
            at
        } catch (_: Throwable) {
            at
        }
    }

    fun setWakeLock(uid: Int, pkg: String, blocked: Boolean) = update {
        touch(uid, pkg)
        putBoolean(Keys.wakeLock(uid), blocked)
    }

    /** [blocked] false removes the key so the preference file does not grow forever. */
    fun setWakeLockTag(uid: Int, pkg: String, tag: String, blocked: Boolean): Boolean {
        if (blocked && SystemRisk.isAlwaysProtectedWakeLock(tag)) return false
        if (blocked && uid < 10_000 && SystemRisk.isCriticalWakeLock(tag)) return false
        return update {
            touch(uid, pkg)
            val key = Keys.wakeLockTag(uid, tag)
            if (blocked) putBoolean(key, true) else remove(key)
        }
    }

    fun setAlarm(uid: Int, pkg: String, blocked: Boolean) = update {
        touch(uid, pkg)
        putBoolean(Keys.alarm(uid), blocked)
    }

    fun setAlarmTag(uid: Int, pkg: String, key: String, blocked: Boolean): Boolean {
        if (blocked && uid < 10_000 && SystemRisk.isCriticalAlarmKey(key)) return false
        return update {
            touch(uid, pkg)
            val prefKey = Keys.alarmTag(uid, key)
            if (blocked) putBoolean(prefKey, true) else remove(prefKey)
        }
    }

    fun setPermission(uid: Int, pkg: String, permission: String, state: Int) = update {
        touch(uid, pkg)
        putInt(Keys.permission(uid, permission), state)
    }

    fun setAppOp(uid: Int, pkg: String, op: String, state: Int) = update {
        touch(uid, pkg)
        putInt(Keys.appOp(uid, op), state)
    }

    /**
     * Drops a DEFAULT entry once the framework has applied it. Leaving DEFAULT keys behind would
     * keep the app in the "已配置" list forever after the user reverted every setting.
     */
    fun dropPermission(uid: Int, permission: String) = update {
        remove(Keys.permission(uid, permission))
    }

    fun dropAppOp(uid: Int, op: String) = update {
        remove(Keys.appOp(uid, op))
    }

    /** Removes every policy of one instance (used by "恢复该应用全部设置"). */
    fun clearApp(uid: Int) = update {
        val prefix = Keys.appPrefix(uid)
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { remove(it) }
    }

    private fun SharedPreferences.Editor.touch(uid: Int, pkg: String) {
        // Store the package name once so system_server can resolve the uid even for dual apps.
        if (pkg.isNotEmpty()) putString(Keys.packageHint(uid), pkg)
    }

    /**
     * `commit()` instead of `apply()`: the UI immediately re-reads [snapshot] after a click, and
     * RemotePreferences implementations are not guaranteed to expose an `apply()` write to
     * `all` before the async disk flush. The writes here are tiny, so blocking is acceptable.
     */
    private fun update(block: SharedPreferences.Editor.() -> Unit): Boolean {
        val editor = prefs.edit()
        editor.putLong(Keys.REV, prefs.getLong(Keys.REV, 0L) + 1L)
        editor.block()
        return try {
            editor.commit()
        } catch (_: Throwable) {
            false
        }
    }
}
