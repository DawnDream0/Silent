package io.github.dawndream0.silent.xposed

import android.os.SystemClock
import android.util.SparseArray
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.ItemStat

/**
 * Reads the framework's own wake-lock counters from `BatteryStatsService`.
 *
 * This is intentionally on-demand: the system already accumulates per-UID/per-tag counts and
 * durations, so the module does not need to observe every acquire on the hot path. The reader is
 * only called when the UI requests a snapshot, on the stats worker thread.
 *
 * `BatteryStats` is a hidden framework API. Its shape is verified against AOSP Android 17; the
 * reflection is defensive and returns an empty list when a ROM changes the accessor, rather than
 * affecting wake-lock interception.
 */
internal object SystemStatsReader {

    private const val STATS_SINCE_CHARGED = 0
    private const val WAKE_TYPE_PARTIAL = 0
    private const val WAKE_TYPE_FULL = 1
    private const val WAKE_TYPE_WINDOW = 2
    private const val MAX_TAGS = 40

    fun read(
        loader: ClassLoader,
        maxApps: Int,
        configured: (Int) -> Boolean,
        packageOf: (Int) -> String,
    ): List<AppStat> {
        val active = activeStatistics(loader)
        if (active == null) {
            Diagnostics.hook("BatteryStats", false, "BatteryStatsService unavailable")
            return emptyList()
        }
        val uidStats = invoke(active, "getUidStats") as? SparseArray<*> ?: run {
            Diagnostics.hook("BatteryStats", false, "getUidStats unavailable")
            return emptyList()
        }
        val rawRealtimeUs = SystemClock.elapsedRealtime() * 1000L
        val result = ArrayList<AppStat>(uidStats.size())
        for (index in 0 until uidStats.size()) {
            val uid = uidStats.keyAt(index)
            if (uid <= 0) continue
            val uidStat = uidStats.valueAt(index) ?: continue
            val wakelocks = invoke(uidStat, "getWakelockStats") as? Map<*, *> ?: continue

            var wakes = 0L
            var heldMs = 0L
            val tags = ArrayList<ItemStat>(wakelocks.size)
            for ((rawTag, rawLock) in wakelocks) {
                val tag = rawTag as? String ?: continue
                if (tag.isEmpty() || rawLock == null) continue
                var count = 0L
                var heldUs = 0L
                for (type in intArrayOf(WAKE_TYPE_PARTIAL, WAKE_TYPE_FULL, WAKE_TYPE_WINDOW)) {
                    val timer = invoke(rawLock, "getWakeTime", type) ?: continue
                    count += (invoke(timer, "getCountLocked", STATS_SINCE_CHARGED) as? Number)
                        ?.toLong() ?: 0L
                    heldUs += (invoke(
                        timer,
                        "getTotalTimeLocked",
                        rawRealtimeUs,
                        STATS_SINCE_CHARGED,
                    ) as? Number)?.toLong() ?: 0L
                }
                if (count == 0L && heldUs == 0L) continue
                wakes += count
                heldMs += (heldUs + 500L) / 1000L
                tags += ItemStat(
                    name = tag,
                    count = count,
                    blocked = 0,
                    heldMs = (heldUs + 500L) / 1000L,
                )
            }

            // A UID can have zero acquire count but non-zero held time (counters reset at the
            // charge cycle while a lock is still held). Keep it when any tag carries data.
            if (wakes == 0L && tags.isEmpty() && !configured(uid)) continue
            val trimmed = tags.sortedByDescending { it.count }.take(MAX_TAGS)
            result += AppStat(
                uid = uid,
                pkg = packageOf(uid),
                wakeLocks = 0,
                wakes = wakes,
                heldMs = heldMs,
                alarms = 0,
                permissions = 0,
                appOps = 0,
                lastAt = 0,
                wakeLockTags = trimmed,
                alarmTags = emptyList(),
            )
        }
        result.sortWith(
            compareByDescending<AppStat> { it.wakes }
                .thenByDescending { it.heldMs }
                .thenBy { it.uid },
        )
        val selected = result.take(maxApps.coerceAtLeast(1))
        Diagnostics.hook(
            "BatteryStats",
            true,
            "uids=${result.size} selected=${selected.size}",
        )
        return selected
    }

    /**
     * `ServiceManager.getService("batterystats")` returns the live `BatteryStatsService` binder
     * inside system_server. `BatteryStatsService.getService()` would return the `IBatteryStats`
     * proxy instead, which has no `getActiveStatistics()`.
     */
    private fun activeStatistics(loader: ClassLoader): Any? {
        val binder = try {
            val serviceManager = Reflect.findClass(loader, "android.os.ServiceManager") ?: return null
            val getService = serviceManager.getMethod("getService", String::class.java)
            getService.invoke(null, "batterystats")
        } catch (_: Throwable) {
            null
        } ?: return null
        val serviceClass = Reflect.findClass(loader, "com.android.server.am.BatteryStatsService")
            ?: return null
        if (!serviceClass.isInstance(binder)) return null
        return invoke(binder, "getActiveStatistics")
    }

    private fun invoke(target: Any, method: String, vararg args: Any?): Any? = try {
        target.javaClass.methods
            .firstOrNull { candidate ->
                candidate.name == method &&
                    candidate.parameterCount == args.size &&
                    candidate.parameterTypes.indices.all { index ->
                        accepts(candidate.parameterTypes[index], args[index])
                    }
            }
            ?.apply { isAccessible = true }
            ?.invoke(target, *args)
    } catch (_: Throwable) {
        null
    }

    /** Reflection sees primitive parameter types, while Kotlin arguments are boxed. */
    private fun accepts(type: Class<*>, value: Any?): Boolean {
        if (value == null) return !type.isPrimitive
        return when (type) {
            java.lang.Integer.TYPE -> value is Int
            java.lang.Long.TYPE -> value is Long
            java.lang.Boolean.TYPE -> value is Boolean
            java.lang.Float.TYPE -> value is Float
            java.lang.Double.TYPE -> value is Double
            java.lang.Byte.TYPE -> value is Byte
            java.lang.Short.TYPE -> value is Short
            java.lang.Character.TYPE -> value is Char
            else -> type.isInstance(value)
        }
    }
}
