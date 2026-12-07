package io.github.dawndream0.silent.core

/**
 * Tags that must never be dropped for a system/shared UID.
 *
 * These wake locks are held by core services for Doze, network accounting, alarm delivery,
 * notification dispatch, audio routing and sync. Dropping one of them does not just "save" a
 * wake-up: it can make the service retry in a loop, break Doze/network stats, or destabilise
 * system_server. The UI shows them as protected and the policy layer refuses to block them even
 * if an older preference file still contains the key.
 */
object SystemRisk {

    val criticalWakeLocks: Set<String> = setOf(
        "*alarm*",
        "*walarm*",
        "DozeHost",
        "NetworkStats",
        "SyncLoopWakeLock",
        "NotificationManagerService",
        "AudioMix",
        "AlarmManagerService",
        "PowerManagerService",
    )

    /**
     * Display/camera pipeline lock. It is held by WindowManagerService while a display or camera
     * surface is being brought up; dropping it can leave a black screen or a stuck camera session.
     * Display IDs are dynamic, so match the prefix rather than one exact tag.
     */
    private const val DISPLAY_WAKE_LOCK_PREFIX = "WindowManager/display"

    fun isCriticalWakeLock(tag: String): Boolean =
        tag in criticalWakeLocks || tag.startsWith(DISPLAY_WAKE_LOCK_PREFIX, ignoreCase = true)

    /**
     * These tags stay unblockable even for a normal app UID: they are not app-owned wake-ups and a
     * blanket "block all wake locks" must not take down the display/camera path.
     */
    fun isAlwaysProtectedWakeLock(tag: String): Boolean =
        tag.startsWith(DISPLAY_WAKE_LOCK_PREFIX, ignoreCase = true)

    /**
     * [AlarmTag.key] is `TYPE|TAG`. System alarm tags that carry the framework's own alarm
     * bookkeeping are protected as well; third-party alarms still remain individually selectable.
     */
    fun isCriticalAlarmKey(key: String): Boolean {
        val tag = key.substringAfter('|', key)
        return tag == "*alarm*" || tag == "*walarm*" ||
            tag == "AlarmManagerService" || tag == "DozeHost" || tag == "NetworkStats"
    }
}
