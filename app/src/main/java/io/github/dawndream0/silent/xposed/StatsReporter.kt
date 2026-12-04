package io.github.dawndream0.silent.xposed

import android.content.Context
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
        handler.postDelayed(flusher, FLUSH_INTERVAL)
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
        if (uid < FirstApp.Uid || tag.isEmpty()) return
        counters(uid).wakes.incrementAndGet()
        val map = appItems(uid).wakeLocks
        if (map.size < MAX_TAGS || map.containsKey(tag)) {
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

    fun observeAlarm(uid: Int, key: String) {
        if (uid < FirstApp.Uid || key.isEmpty()) return
        val map = appItems(uid).alarms
        if (map.size >= MAX_ALARM_TAGS && !map.containsKey(key)) return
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

        if (!enabled()) return
        trim()

        Diagnostics.hook(
            "PermissionRuntime",
            permissionChecks.get() > 0,
            "checks=${permissionChecks.get()} policyHits=${permissionHits.get()}",
        )

        val apps = perApp.entries
            .asSequence()
            .filter {
                it.value.total() > 0 || (items[it.key]?.size() ?: 0) > 0 || configured(it.key)
            }
            .sortedWith(
                compareByDescending<Map.Entry<Int, Counters>> { it.value.total() }
                    .thenByDescending { it.value.lastAt },
            )
            .take(MAX_APPS)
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
                    wakeLockTags = top(item?.wakeLocks, MAX_TAGS),
                    alarmTags = top(item?.alarms, MAX_ALARM_TAGS),
                )
            }
            .toList()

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
        for (app in items.values) {
            if (app.wakeLocks.size > MAX_TAGS * 2) drop(app.wakeLocks, MAX_TAGS)
            if (app.alarms.size > MAX_ALARM_TAGS * 2) drop(app.alarms, MAX_ALARM_TAGS)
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
    }
}

/** Uid threshold below which we never touch anything. */
internal object FirstApp {
    const val Uid = 10_000
}
