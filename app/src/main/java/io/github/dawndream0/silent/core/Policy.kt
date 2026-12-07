package io.github.dawndream0.silent.core

/**
 * Keys shared by the app and the hook side.
 *
 * Policy values live in the libxposed remote preference group [GROUP]. The `PRIVATE_*` constants
 * describe the app-private provider channel; the `SETTINGS_*` constants are legacy public keys
 * kept only for migration cleanup and a one-time read fallback.
 */
object Keys {
    const val GROUP = "policy"

    /** Monotonic revision, bumped on every change so the hook side can cheaply detect updates. */
    const val REV = "rev"

    /** Master switch. When false every hook passes through untouched. */
    const val GLOBAL_ENABLED = "global/enabled"

    /** Whether "deny" on a dangerous permission is applied to the real system state. */
    const val GLOBAL_PERM_ENFORCE = "global/perm_enforce"

    /** Whether the hook side publishes counters/heartbeat through the app-private provider. */
    const val GLOBAL_STATS = "global/stats"

    /**
     * Test-only module-side interception recording. When off, block hooks only return the verdict
     * and do not touch counters, maps or events; system BatteryStats still provides successful
     * wake-lock counts when [GLOBAL_STATS] is on.
     */
    const val GLOBAL_BLOCK_STATS = "global/block_stats"

    /**
     * Legacy public channels. New builds publish through [PRIVATE_AUTHORITY] and only keep these
     * names for migration cleanup / a one-time fallback while the old module is still loaded.
     */
    const val SETTINGS_STATS = "silent_stats"
    const val SETTINGS_HEARTBEAT = "silent_heartbeat"

    /** Instance list of every user (dual apps), published by system_server. */
    const val SETTINGS_APPS = "silent_apps"

    /** Granted runtime permissions per uid, published by system_server for other users. */
    const val SETTINGS_PERMS = "silent_perms"

    /**
     * system_server -> app private channel. The provider lives in the app process, accepts calls
     * only from the system UID, and persists into the app's private SharedPreferences.
     */
    const val PRIVATE_AUTHORITY = "io.github.dawndream0.silent.private"
    const val PRIVATE_METHOD_STATS = "publishStats"
    const val PRIVATE_METHOD_INVENTORY = "publishInventory"
    const val PRIVATE_EXTRA_STATS = "stats"
    const val PRIVATE_EXTRA_HEARTBEAT = "heartbeat"
    const val PRIVATE_EXTRA_APPS = "apps"
    const val PRIVATE_EXTRA_PERMS = "perms"
    const val PRIVATE_RESULT_OK = "ok"
    const val PRIVATE_RESULT_ERROR = "error"

    /**
     * App -> system_server request tokens. The hook side no longer publishes stats or rescans
     * packages on a timer; it only reacts when the UI asks for a fresh snapshot.
     */
    const val STATS_REQUEST = "global/stats_request"
    const val APPS_REQUEST = "global/apps_request"

    /** Last boot_count whose wake-lock/alarm counters were reset; survives hot reloads. */
    const val SETTINGS_STATS_BOOT = "silent_stats_boot"

    /** Monotonic token: when it changes, the hook side clears all counters. */
    const val STATS_RESET = "global/stats_reset"

    private const val UID = "uid/"

    fun wakeLock(uid: Int): String = "$UID$uid/wl"

    fun wakeLockTag(uid: Int, tag: String): String = "$UID$uid/wl/$tag"

    fun alarm(uid: Int): String = "$UID$uid/alarm"

    fun alarmTag(uid: Int, key: String): String = "$UID$uid/alarm/$key"

    fun permission(uid: Int, permission: String): String = "$UID$uid/perm/$permission"

    fun appOp(uid: Int, op: String): String = "$UID$uid/op/$op"

    /** Package name hint, written together with the first policy key so the hook side can resolve it. */
    fun packageHint(uid: Int): String = "$UID$uid/pkg"

    fun appPrefix(uid: Int): String = "$UID$uid/"
}

/** Four-state permission policy. */
object State {
    const val DEFAULT = 0

    /** Truly granted (`grantRuntimePermission`). */
    const val ALLOW = 1

    /** Hard deny: revoke (dangerous) or soft `PERMISSION_DENIED` (others). */
    const val DENY = 2

    /**
     * "忽略"(Thanox 同款语义): keep the permission granted but switch its backing app-op to
     * `MODE_IGNORED`, so the call is silently ignored instead of throwing a SecurityException.
     * Much less likely to crash an app than a hard revoke.
     */
    const val IGNORE = 3
}

data class AppPolicy(
    val uid: Int,
    val packageName: String = "",
    val wakeLockBlocked: Boolean = false,
    val alarmBlocked: Boolean = false,
    val wakeLockTags: Set<String> = emptySet(),
    val alarmTags: Set<String> = emptySet(),
    val permissions: Map<String, Int> = emptyMap(),
    val appOps: Map<String, Int> = emptyMap(),
) {
    val deniedPermissions: Set<String> = permissions.filterValues { it == State.DENY }.keys

    val ignoredPermissions: Set<String> = permissions.filterValues { it == State.IGNORE }.keys

    val deniedAppOps: Set<String> = appOps.filterValues { it == State.DENY }.keys

    /** Permission name -> ALLOW/DENY/IGNORE. DEFAULT entries are pending clean-up, not config. */
    val activePermissions: Map<String, Int> =
        permissions.filterValues { it != State.DEFAULT }

    val activeAppOps: Map<String, Int> = appOps.filterValues { it != State.DEFAULT }

    val isConfigured: Boolean
        get() = wakeLockBlocked || alarmBlocked ||
            wakeLockTags.isNotEmpty() || alarmTags.isNotEmpty() ||
            activePermissions.isNotEmpty() || activeAppOps.isNotEmpty()
}

/** Immutable view of the whole policy, parsed once per change and then read from hook threads. */
data class PolicySnapshot(
    val rev: Long = 0L,
    val enabled: Boolean = true,
    val permissionEnforce: Boolean = true,
    val statsEnabled: Boolean = true,
    /** Test-only record of module-side blocks; off keeps the hook path allocation-free. */
    val blockStatsEnabled: Boolean = false,
    /** Last reset request written by the UI; hook side compares it with its own watermark. */
    val statsResetAt: Long = 0L,
    val apps: Map<Int, AppPolicy> = emptyMap(),
) {
    /** uid -> non-default permission states, read on the permission check hot path. */
    val permissionStatesByUid: Map<Int, Map<String, Int>> by lazy {
        apps.values.filter { it.activePermissions.isNotEmpty() }
            .associate { it.uid to it.activePermissions }
    }

    val configuredAppCount: Int get() = apps.count { it.value.isConfigured }

    val hasAnyBlock: Boolean get() = apps.values.any { it.isConfigured }

    companion object {
        val EMPTY = PolicySnapshot()
    }
}

/** Parses the flat key/value layout of remote prefs into a [PolicySnapshot]. */
object PolicyParser {
    fun parse(values: Map<String, *>): PolicySnapshot {
        val rev = (values[Keys.REV] as? Number)?.toLong() ?: 0L
        val enabled = values[Keys.GLOBAL_ENABLED] as? Boolean ?: true
        val enforce = values[Keys.GLOBAL_PERM_ENFORCE] as? Boolean ?: true
        val stats = values[Keys.GLOBAL_STATS] as? Boolean ?: true
        val blockStats = values[Keys.GLOBAL_BLOCK_STATS] as? Boolean ?: false
        val statsResetAt = (values[Keys.STATS_RESET] as? Number)?.toLong() ?: 0L

        val builders = LinkedHashMap<Int, Builder>()

        for ((key, value) in values) {
            if (!key.startsWith("uid/")) continue
            val rest = key.substring(4)
            val slash = rest.indexOf('/')
            if (slash <= 0 || slash == rest.length - 1) continue
            val uid = rest.substring(0, slash).toIntOrNull() ?: continue
            val tail = rest.substring(slash + 1)
            val builder = builders.getOrPut(uid) { Builder(uid) }
            when {
                tail == "pkg" -> builder.pkg = value as? String ?: ""
                tail == "wl" -> builder.wakeLock = value as? Boolean ?: false
                tail.startsWith("wl/") -> {
                    val tag = tail.substring(3)
                    if (tag.isNotEmpty() && value == true) builder.wakeLockTags.add(tag)
                }
                tail == "alarm" -> builder.alarm = value as? Boolean ?: false
                tail.startsWith("alarm/") -> {
                    val alarmKey = tail.substring(6)
                    if (alarmKey.isNotEmpty() && value == true) builder.alarmTags.add(alarmKey)
                }
                tail.startsWith("perm/") -> {
                    val permission = tail.substring(5)
                    val state = (value as? Number)?.toInt() ?: State.DEFAULT
                    if (permission.isNotEmpty()) builder.permissions[permission] = state
                }
                tail.startsWith("op/") -> {
                    val op = tail.substring(3)
                    val state = (value as? Number)?.toInt() ?: State.DEFAULT
                    if (op.isNotEmpty()) builder.appOps[op] = state
                }
            }
        }

        return PolicySnapshot(
            rev = rev,
            enabled = enabled,
            permissionEnforce = enforce,
            statsEnabled = stats,
            blockStatsEnabled = blockStats,
            statsResetAt = statsResetAt,
            apps = builders.mapValues { it.value.build() },
        )
    }

    private class Builder(val uid: Int) {
        var pkg = ""
        var wakeLock = false
        var alarm = false
        val wakeLockTags = HashSet<String>()
        val alarmTags = HashSet<String>()
        val permissions = LinkedHashMap<String, Int>()
        val appOps = LinkedHashMap<String, Int>()

        fun build() = AppPolicy(
            uid = uid,
            packageName = pkg,
            wakeLockBlocked = wakeLock,
            alarmBlocked = alarm,
            wakeLockTags = wakeLockTags.toSet(),
            alarmTags = alarmTags.toSet(),
            permissions = permissions.toMap(),
            appOps = appOps.toMap(),
        )
    }
}
