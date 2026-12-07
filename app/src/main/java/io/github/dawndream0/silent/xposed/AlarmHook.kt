package io.github.dawndream0.silent.xposed

import android.util.Log
import io.github.dawndream0.silent.core.AlarmTag
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.util.ArrayList

/**
 * Alarm interception.
 *
 * Everything is matched by uid (`Alarm.creatorUid`), so a dual app (应用分身) can be blocked
 * independently from its main app.
 *
 * Two layers:
 * 1. `setImplLocked(Alarm)` - keeps new alarms of blocked instances out of the alarm store, so no
 *    kernel alarm is armed at all.
 * 2. `deliverAlarmsLocked(list, now)` / `deliverPendingBackgroundAlarmsLocked` /
 *    `DeliveryTracker.deliverLocked` - drops alarms that were already scheduled before the policy
 *    was enabled. Because the alarm store has already removed the pending alarms when the trigger
 *    list is built, dropping them here is final.
 *
 * Granularity is `type + statsTag` ([AlarmTag]); every delivery is also reported to the stats
 * collector so the UI can list the groups an instance actually uses.
 *
 * AlarmManagerService's own `*alarm*` wake lock is never touched here: it is simply never acquired
 * for a dropped delivery (that separate switch lives in [WakeLockHook]).
 */
internal object AlarmHook {

    private var alarmClass: Class<*>? = null
    private var packageFields: List<Field> = emptyList()
    private var uidFields: List<Field> = emptyList()
    private var typeField: Field? = null
    private var statsTagField: Field? = null

    fun install(
        xp: XposedInterface,
        loader: ClassLoader,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Boolean {
        val service = Reflect.findClass(loader, "com.android.server.alarm.AlarmManagerService")
        val alarm = Reflect.findClass(loader, "com.android.server.alarm.Alarm")
        if (service == null || alarm == null) {
            Diagnostics.hook("AlarmManagerService", false, "class not found")
            return false
        }
        alarmClass = alarm
        packageFields = listOfNotNull(
            Reflect.field(alarm, "packageName"),
            Reflect.field(alarm, "sourcePackage"),
        )
        uidFields = listOfNotNull(
            Reflect.field(alarm, "creatorUid"),
            Reflect.field(alarm, "uid"),
        )
        typeField = Reflect.field(alarm, "type")
        statsTagField = Reflect.field(alarm, "statsTag")
        Diagnostics.hook(
            "Alarm.granularity",
            typeField != null,
            "type=${typeField != null} statsTag=${statsTagField != null} uid=${uidFields.size}",
        )

        var hooked = 0
        hooked += hookSetImpl(xp, service, alarm, repo, stats)
        hooked += hookDeliveryList(xp, service, repo, stats)
        hooked += hookDeliveryTracker(xp, loader, alarm, repo, stats)

        if (hooked == 0) {
            Diagnostics.hook("AlarmManagerService", false, "no anchor hooked")
        }
        return hooked > 0
    }

    private fun hookSetImpl(
        xp: XposedInterface,
        service: Class<*>,
        alarmClass: Class<*>,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Int {
        val methods = Reflect.methods(service, "setImplLocked").filter {
            it.parameterTypes.firstOrNull() == alarmClass
        }
        var count = 0
        for (method in methods) {
            try {
                xp.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("silent.alarm.set.${method.parameterCount}")
                    .intercept { chain ->
                        val alarm = chain.args.getOrNull(0)
                        val uid = uidOf(alarm)
                        val key = keyOf(alarm)
                        if (uid != null) stats.observeAlarmTag(uid, key)
                        val blockedNow = try {
                            uid != null && repo.shouldBlockAlarm(uid, key)
                        } catch (_: Throwable) {
                            false
                        }
                        if (blockedNow && uid != null) {
                            stats.onAlarmBlocked(uid, key, packageOf(alarm))
                            null
                        } else {
                            chain.proceed()
                        }
                    }
                count++
                Diagnostics.hook("AlarmManagerService.setImplLocked", true, Reflect.signature(method))
            } catch (t: Throwable) {
                xp.log(Log.ERROR, TAG, "hook setImplLocked failed", t)
                Diagnostics.hook("AlarmManagerService.setImplLocked", false, t.toString())
            }
        }
        return count
    }

    /**
     * `deliverAlarmsLocked` and `deliverPendingBackgroundAlarmsLocked` both take an ArrayList
     * that already came out of `AlarmStore.removePendingAlarms`, so removing entries here is the
     * final decision: the alarm is gone from the store and will not be re-armed.
     */
    private fun hookDeliveryList(
        xp: XposedInterface,
        service: Class<*>,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Int {
        var hooked = 0
        for (name in DELIVERY_LIST_METHODS) {
            val method = Reflect.methods(service, name).firstOrNull {
                it.parameterTypes.size == 2 && it.parameterTypes[0] == ArrayList::class.java
            } ?: continue
            try {
                xp.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("silent.alarm.$name")
                    .intercept { chain ->
                        val list = chain.args.getOrNull(0) as? ArrayList<*>
                        if (list != null && list.isNotEmpty()) {
                            val iterator = list.iterator()
                            while (iterator.hasNext()) {
                                val alarm = iterator.next()
                                val uid = uidOf(alarm) ?: continue
                                val key = keyOf(alarm)
                                stats.observeAlarmTag(uid, key)
                                val blockedNow = try {
                                    repo.shouldBlockAlarm(uid, key)
                                } catch (_: Throwable) {
                                    false
                                }
                                if (blockedNow) {
                                    iterator.remove()
                                    stats.onAlarmBlocked(uid, key, packageOf(alarm))
                                }
                            }
                        }
                        chain.proceed()
                    }
                Diagnostics.hook("AlarmManagerService.$name", true, Reflect.signature(method))
                hooked++
            } catch (t: Throwable) {
                xp.log(Log.ERROR, TAG, "hook $name failed", t)
                Diagnostics.hook("AlarmManagerService.$name", false, t.toString())
            }
        }
        return hooked
    }

    private fun hookDeliveryTracker(
        xp: XposedInterface,
        loader: ClassLoader,
        alarmClass: Class<*>,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Int {
        val tracker = Reflect.findClass(
            loader,
            "com.android.server.alarm.AlarmManagerService\$DeliveryTracker",
        ) ?: return 0
        val method = Reflect.methods(tracker, "deliverLocked").firstOrNull {
            it.parameterTypes.size == 2 && it.parameterTypes[0] == alarmClass
        } ?: return 0
        return try {
            xp.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("silent.alarm.deliverOne")
                .intercept { chain ->
                    val alarm = chain.args.getOrNull(0)
                    val uid = uidOf(alarm)
                    val key = keyOf(alarm)
                    if (uid != null) stats.observeAlarmTag(uid, key)
                    val blockedNow = try {
                        uid != null && repo.shouldBlockAlarm(uid, key)
                    } catch (_: Throwable) {
                        false
                    }
                    if (blockedNow && uid != null) {
                        stats.onAlarmBlocked(uid, key, packageOf(alarm))
                        null
                    } else {
                        chain.proceed()
                    }
                }
            Diagnostics.hook("DeliveryTracker.deliverLocked", true, Reflect.signature(method))
            1
        } catch (t: Throwable) {
            xp.log(Log.ERROR, TAG, "hook DeliveryTracker failed", t)
            Diagnostics.hook("DeliveryTracker.deliverLocked", false, t.toString())
            0
        }
    }

    private fun uidOf(alarm: Any?): Int? {
        if (alarm == null) return null
        var systemUid: Int? = null
        for (field in uidFields) {
            try {
                val value = field.getInt(alarm)
                // Prefer the owning application uid when system_server creates an alarm on behalf
                // of an app. Only fall back to the system uid when both fields are system-owned.
                if (value >= FirstApp.Uid) return value
                if (value >= 0 && systemUid == null) systemUid = value
            } catch (_: Throwable) {
                // try the next field
            }
        }
        return systemUid
    }

    /** Kept for logging/debug: the package the alarm was scheduled by. */
    fun packageOf(alarm: Any?): String? {
        if (alarm == null) return null
        for (field in packageFields) {
            try {
                val value = field.get(alarm) as? String
                if (!value.isNullOrEmpty()) return value
            } catch (_: Throwable) {
                // try the next field
            }
        }
        return null
    }

    private fun keyOf(alarm: Any?): String {
        if (alarm == null) return ""
        val type = try {
            typeField?.getInt(alarm) ?: -1
        } catch (_: Throwable) {
            -1
        }
        val tag = try {
            statsTagField?.get(alarm) as? String
        } catch (_: Throwable) {
            null
        }
        return AlarmTag.key(type, tag)
    }

    private const val TAG = "Silent"

    private val DELIVERY_LIST_METHODS = listOf(
        "deliverAlarmsLocked",
        "deliverPendingBackgroundAlarmsLocked",
    )
}
