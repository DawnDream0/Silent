package io.github.dawndream0.silent.core

/**
 * Identity of an alarm inside `AlarmManagerService`.
 *
 * AOSP/HyperOS alarms carry a `statsTag` (the tag passed to `AlarmManager.set*(..., tag, ...)`)
 * and a `type` (RTC / RTC_WAKEUP / ELAPSED / ELAPSED_WAKEUP). Together they are the finest
 * granularity that is available without unparcelling the target `PendingIntent`, so the module
 * groups alarms by `type + tag`.
 *
 * Keys are stored directly in remote preference names, therefore the format must be stable:
 * `TYPE|TAG` with an empty tag meaning "every alarm of that type".
 */
object AlarmTag {

    private const val SEP = '|'

    private val TYPE_NAMES = arrayOf(
        "RTC_WAKEUP",
        "RTC",
        "ELAPSED_WAKEUP",
        "ELAPSED",
    )

    fun typeName(type: Int): String =
        TYPE_NAMES.getOrNull(type) ?: "TYPE_$type"

    fun key(type: Int, statsTag: String?): String =
        typeName(type) + SEP + (statsTag ?: "")

    /** Human readable form: `RTC_WAKEUP · *walarm*`. */
    fun label(key: String): String {
        val sep = key.indexOf(SEP)
        if (sep < 0) return key
        val type = key.substring(0, sep)
        val tag = key.substring(sep + 1)
        return if (tag.isEmpty()) "$type · 未命名" else "$type · $tag"
    }
}
