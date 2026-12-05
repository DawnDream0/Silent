package io.github.dawndream0.silent.xposed

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.ItemStat
import io.github.dawndream0.silent.core.Keys
import io.github.dawndream0.silent.core.StatsSnapshot
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Aggregates block counters inside system_server and publishes a compact JSON snapshot through
 * Settings.Global (the only one-way channel that a normal app can read without permissions).
 *
 * Everything is keyed by uid so dual apps (应用分身) keep separate statistics.
 * Besides block counters it also records *observed* wake lock tags and alarm groups: the UI needs
 * that list to offer per-tag switches, and it can only be collected here.
 */
internal class StatsReporter(
    private val xp: XposedInterface,
    initialContext: Context?,
    private val enabled: () -> Boolean,
    private val configured: (Int) -> Boolean = { false },
) {
    @Volatile
    private var context: Context? = initialContext

    private fun ctx(): Context? = context ?: SystemContext.get()?.also { context = it }

    private class Counters {
        val wakeLocks = AtomicLong()
        val wakes = AtomicLong()
        val heldMs = AtomicLong()
        val alarms = AtomicLong()
        val permissions = AtomicLong()
        val appOps = AtomicLong()
        @Volatile var lastAt = 0L

        fun total(): Long =
            wakeLocks.get() + wakes.get() + alarms.get() + permissions.get() + appOps.get()
    }

    private class Item {
        val count = AtomicLong()
        val blocked = AtomicLong()
        val heldMs = AtomicLong()
        @Volatile var lastAt = 0L
    }

    private class Hold(val uid: Int, val tag: String, val at: Long)

    private class AppItems {
        val wakeLocks = ConcurrentHashMap<String, Item>()
        val alarms = ConcurrentHashMap<String, Item>()

        fun size(): Int = wakeLocks.size + alarms.size
    }

    private val permissionChecks = AtomicLong()
    private val permissionHits = AtomicLong()

    private val wakeLocks = AtomicLong()
    private val alarms = AtomicLong()
    private val permissions = AtomicLong()
    private val appOps = AtomicLong()
    private val perApp = ConcurrentHashMap<Int, Counters>()
    private val items = ConcurrentHashMap<Int, AppItems>()

    private val nameCache = ConcurrentHashMap<Int, String>()

    /** token -> acquisition start, only for wake locks that were allowed through. */
    private val holds = ConcurrentHashMap<android.os.IBinder, Hold>()

    private val thread = HandlerThread("SilentStats").apply { start() }
    private val handler = Handler(thread.looper)
    private var started = false

    /** Last published charging state; null until the first battery read. */
    private var lastPlugged: Int? = null

    /** Set once the boot_count comparison has been persisted, so hot reloads do not reset again. */
    private var bootChecked = false

    private val flusher = object : Runnable {
        override fun run() {
            try {
                publish()
            } catch (t: Throwable) {
                Log.w(TAG, "publish failed", t)
            }
            handler.postDelayed(this, FLUSH_INTERVAL)
        }
    }

    fun start() {
        if (started) return
        started = true
        handler.postDelayed(flusher, 1_000L)
    }

    /** Clears every counter, per-app item and event; used by the UI "重置统计" action. */
    fun reset() {
        wakeLocks.set(0)
        alarms.set(0)
        permissions.set(0)
        appOps.set(0)
        permissionChecks.set(0)
        permissionHits.set(0)
        perApp.clear()
        items.clear()
        holds.clear()
        Diagnostics.clearEvents()
        publishNow()
    }

    /**
     * Starts a new stats session (boot / charger unplug): zeroes the aggregate and per-tag
     * counters but keeps the observed tag maps, so per-tag switches remain available without
     * waiting for the app to trigger again.
     */
    private fun resetSessionCounters() {
        wakeLocks.set(0)
        alarms.set(0)
        for (c in perApp.values) {
            c.wakeLocks.set(0)
            c.wakes.set(0)
            c.heldMs.set(0)
            c.alarms.set(0)
            c.lastAt = 0L
        }
        for (app in items.values) {
            for (item in app.wakeLocks.values) {
                item.count.set(0)
                item.blocked.set(0)
                item.heldMs.set(0)
                item.lastAt = 0L
            }
            for (item in app.alarms.values) {
                item.count.set(0)
                item.blocked.set(0)
                item.heldMs.set(0)
                item.lastAt = 0L
            }
        }
        holds.clear()
    }

    /** Stops the flusher and the HandlerThread before the classloader is retired. */
    fun shutdown() {
        started = false
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        holds.clear()
    }

    private fun publishNow() {
        handler.post { runCatching { publish() } }
    }

    private fun counters(uid: Int): Counters = perApp.computeIfAbsent(uid) { Counters() }

    private fun appItems(uid: Int): AppItems = items.computeIfAbsent(uid) { AppItems() }

    /** Seeds the uid -> package map from the policy snapshot. */
    fun hookMaps(packages: Map<Int, String>) {
        nameCache.putAll(packages)
    }

    fun packageOf(uid: Int): String {
        if (uid <= 0) return ""
        nameCache[uid]?.let { return it }
        val name = try {
            ctx()?.packageManager?.getNameForUid(uid)
        } catch (_: Throwable) {
            null
        } ?: ""
        val pkg = name.substringBefore(':')
        nameCache[uid] = pkg
        return pkg
    }

    // -----------------------------------------------------------------------------------------
    // Observation. Runs on every wake lock acquire / alarm schedule, so it must stay cheap.
    // -----------------------------------------------------------------------------------------

    fun observeWakeLock(uid: Int, tag: String, token: android.os.IBinder? = null) {
        if (uid <= 0 || tag.isEmpty()) return
        counters(uid).wakes.incrementAndGet()
        val limit = wakeTagLimit(uid)
        val map = appItems(uid).wakeLocks
        if (map.size < limit || map.containsKey(tag)) {
            val item = map.computeIfAbsent(tag) { Item() }
            item.count.incrementAndGet()
            item.lastAt = System.currentTimeMillis()
            counters(uid).lastAt = item.lastAt
        }
        if (token != null) {
            if (holds.size >= MAX_HOLDS) holds.clear()
            holds[token] = Hold(uid, tag, SystemClock.elapsedRealtime())
        }
    }

    /** A blocked acquire never really held the lock, so drop its start marker. */
    fun forgetHold(token: android.os.IBinder?) {
        if (token != null) holds.remove(token)
    }

    /** Adds the real held time when a wake lock is released (or re-acquired/emptied). */
    fun onWakeLockReleased(token: android.os.IBinder?) {
        val hold = if (token != null) holds.remove(token) else null
        if (hold == null) return
        val elapsed = (SystemClock.elapsedRealtime() - hold.at).coerceAtLeast(0L)
        if (elapsed <= 0L) return
        counters(hold.uid).heldMs.addAndGet(elapsed)
        itemOf(hold.uid, hold.tag)?.heldMs?.addAndGet(elapsed)
    }

    private fun itemOf(uid: Int, tag: String): Item? =
        appItems(uid).wakeLocks[tag]

    /** System UIDs tend to use far more distinct tags than normal apps. */
    private fun wakeTagLimit(uid: Int): Int =
        if (uid < FirstApp.Uid) MAX_SYSTEM_TAGS else MAX_TAGS

    private fun alarmTagLimit(uid: Int): Int =
        if (uid < FirstApp.Uid) MAX_SYSTEM_ALARM_TAGS else MAX_ALARM_TAGS

    fun observeAlarm(uid: Int, key: String) {
        if (uid <= 0 || key.isEmpty()) return
        val map = appItems(uid).alarms
        val limit = alarmTagLimit(uid)
        if (map.size >= limit && !map.containsKey(key)) return
        val item = map.computeIfAbsent(key) { Item() }
        item.count.incrementAndGet()
        item.lastAt = System.currentTimeMillis()
        counters(uid).lastAt = item.lastAt
    }

    // -----------------------------------------------------------------------------------------
    // Block counters
    // -----------------------------------------------------------------------------------------

    fun onWakeLockBlocked(uid: Int, tag: String) {
        wakeLocks.incrementAndGet()
        val c = counters(uid)
        c.wakeLocks.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        if (tag.isNotEmpty()) {
            appItems(uid).wakeLocks.computeIfAbsent(tag) { Item() }.blocked.incrementAndGet()
        }
        Diagnostics.event(uid, "wl", tag, pkg = packageOf(uid))
    }

    fun onAlarmBlocked(uid: Int, key: String) {
        alarms.incrementAndGet()
        val c = counters(uid)
        c.alarms.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        if (key.isNotEmpty()) {
            appItems(uid).alarms.computeIfAbsent(key) { Item() }.blocked.incrementAndGet()
        }
        Diagnostics.event(uid, "alarm", key, pkg = packageOf(uid))
    }

    fun onPermissionChecked() {
        permissionChecks.incrementAndGet()
    }

    fun onPermissionHit() {
        permissionHits.incrementAndGet()
    }

    fun onPermissionBlocked(uid: Int, permission: String) {
        permissions.incrementAndGet()
        val c = counters(uid)
        c.permissions.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        Diagnostics.event(uid, "perm", permission, pkg = packageOf(uid))
    }

    fun onAppOpBlocked(uid: Int, op: String) {
        appOps.incrementAndGet()
        val c = counters(uid)
        c.appOps.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        Diagnostics.event(uid, "op", op, pkg = packageOf(uid))
    }

    /** Called when a pending apply fails, so the settings screen can surface it. */
    fun noteError(scope: String, message: String) {
        Diagnostics.hook(scope, false, message)
        xp.log(Log.WARN, TAG, "$scope: $message")
    }

    /**
     * Boot and charger-unplug both start a fresh stats session. The comparison against
     * `boot_count` keeps hot reloads from clearing the counters.
     */
    private fun checkSessionBoundaries() {
        checkBootCount()
        checkCharging()
    }

    private fun checkBootCount() {
        if (bootChecked) return
        val c = ctx() ?: return
        val bootCount = try {
            Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: Throwable) {
            -1
        }
        if (bootCount < 0) return
        bootChecked = true
        val last = try {
            Settings.Global.getInt(c.contentResolver, Keys.SETTINGS_STATS_BOOT, -1)
        } catch (_: Throwable) {
            -1
        }
        val previousStats = try {
            Settings.Global.getString(c.contentResolver, Keys.SETTINGS_STATS)
        } catch (_: Throwable) {
            null
        }
        if (last == bootCount) {
            // Same boot (module hot reload / system_server restart): keep the tag catalog even
            // though the in-memory counters are gone. Per-tag switches must stay usable without
            // waiting for the app to acquire a lock again.
            restoreObservedTags(previousStats)
            return
        }
        try {
            Settings.Global.putInt(c.contentResolver, Keys.SETTINGS_STATS_BOOT, bootCount)
        } catch (_: Throwable) {
            // Best effort; the next boot retries the comparison.
        }
        resetSessionCounters()
        restoreObservedTags(previousStats)
        Log.i(TAG, "boot $bootCount: wake-lock/alarm counters reset")
    }

    /** Keeps the tag names from the previous boot so the per-tag switches survive a reboot. */
    private fun restoreObservedTags(raw: String?) {
        val snapshot = StatsSnapshot.fromJson(raw) ?: return
        for (stat in snapshot.apps) {
            counters(stat.uid)
            val app = appItems(stat.uid)
            stat.wakeLockTags.take(wakeTagLimit(stat.uid)).forEach { tag ->
                if (tag.name.isNotEmpty()) app.wakeLocks.computeIfAbsent(tag.name) { Item() }
            }
            stat.alarmTags.take(alarmTagLimit(stat.uid)).forEach { tag ->
                if (tag.name.isNotEmpty()) app.alarms.computeIfAbsent(tag.name) { Item() }
            }
        }
    }

    private fun checkCharging() {
        val c = ctx() ?: return
        val intent = try {
            c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        } ?: return
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
        if (plugged < 0) return
        val previous = lastPlugged
        lastPlugged = plugged
        if (previous != null && previous != 0 && plugged == 0) {
            resetSessionCounters()
            Log.i(TAG, "charger disconnected: wake-lock/alarm counters reset")
        }
    }

    private fun publish() {
        val ctx = ctx() ?: return

        // Heartbeat is always published so the UI can tell "module inactive" from "stats off".
        try {
            Settings.Global.putLong(
                ctx.contentResolver,
                Keys.SETTINGS_HEARTBEAT,
                System.currentTimeMillis(),
            )
        } catch (_: Throwable) {
            return
        }

        checkSessionBoundaries()

        if (!enabled()) return
        trim()

        Diagnostics.hook(
            "PermissionRuntime",
            permissionChecks.get() > 0,
            "checks=${permissionChecks.get()} policyHits=${permissionHits.get()}",
        )

        val candidates = perApp.entries
            .asSequence()
            .filter {
                it.value.total() > 0 || (items[it.key]?.size() ?: 0) > 0 || configured(it.key)
            }
            .toList()
        val ranked = candidates
            .sortedWith(
                compareByDescending<Map.Entry<Int, Counters>> { it.value.total() }
                    .thenByDescending { it.value.lastAt },
            )
            .take(MAX_APPS)
        // Configured apps and every app with a recorded tag catalog must reach the UI even when
        // their counters were just reset and they fall out of the top-N ranking. Otherwise the
        // detail page loses its per-tag switches until the app produces new traffic.
        val forced = candidates.filter {
            configured(it.key) || (items[it.key]?.size() ?: 0) > 0
        }
        val apps = (ranked + forced)
            .distinctBy { it.key }
            .map { entry ->
                val item = items[entry.key]
                AppStat(
                    uid = entry.key,
                    pkg = packageOf(entry.key),
                    wakes = entry.value.wakes.get(),
                    heldMs = entry.value.heldMs.get(),
                    wakeLocks = entry.value.wakeLocks.get(),
                    alarms = entry.value.alarms.get(),
                    permissions = entry.value.permissions.get(),
                    appOps = entry.value.appOps.get(),
                    lastAt = entry.value.lastAt,
                    wakeLockTags = top(item?.wakeLocks, wakeTagLimit(entry.key)),
                    alarmTags = top(item?.alarms, alarmTagLimit(entry.key)),
                )
            }

        val snapshot = StatsSnapshot(
            timestamp = System.currentTimeMillis(),
            wakeLocks = wakeLocks.get(),
            alarms = alarms.get(),
            permissions = permissions.get(),
            appOps = appOps.get(),
            apps = apps,
            hooks = Diagnostics.hooks(),
            events = Diagnostics.events(),
        )

        try {
            Settings.Global.putString(ctx.contentResolver, Keys.SETTINGS_STATS, snapshot.toJson())
        } catch (t: Throwable) {
            Log.w(TAG, "unable to publish stats to Settings.Global", t)
        }
    }

    private fun top(map: Map<String, Item>?, limit: Int): List<ItemStat> {
        if (map.isNullOrEmpty()) return emptyList()
        return map.entries
            .sortedByDescending { it.value.count.get() }
            .take(limit)
            .map { ItemStat(it.key, it.value.count.get(), it.value.blocked.get(), it.value.heldMs.get()) }
    }

    private fun trim() {
        if (perApp.size > MAX_TRACKED_APPS) {
            val keep = perApp.entries
                .sortedByDescending { it.value.total() + (items[it.key]?.size() ?: 0) }
                .take(MAX_TRACKED_APPS)
                .mapTo(HashSet()) { it.key }
            perApp.keys.retainAll(keep)
            items.keys.retainAll(keep)
            return
        }
        for ((uid, app) in items) {
            val wlLimit = wakeTagLimit(uid)
            val alarmLimit = alarmTagLimit(uid)
            if (app.wakeLocks.size > wlLimit * 2) drop(app.wakeLocks, wlLimit)
            if (app.alarms.size > alarmLimit * 2) drop(app.alarms, alarmLimit)
        }
    }

    private fun drop(map: ConcurrentHashMap<String, Item>, keep: Int) {
        map.entries.sortedBy { it.value.count.get() }
            .take(map.size - keep)
            .forEach { map.remove(it.key) }
    }

    companion object {
        private const val TAG = "Silent"
        private const val FLUSH_INTERVAL = 10_000L
        private const val MAX_APPS = 50
        private const val MAX_TRACKED_APPS = 200
        private const val MAX_HOLDS = 4096
        private const val MAX_TAGS = 15
        private const val MAX_ALARM_TAGS = 8
        private const val MAX_SYSTEM_TAGS = 40
        private const val MAX_SYSTEM_ALARM_TAGS = 24
    }
}

/** Android's first application UID; UIDs below it are system/shared UIDs. */
internal object FirstApp {
    const val Uid = 10_000
}
