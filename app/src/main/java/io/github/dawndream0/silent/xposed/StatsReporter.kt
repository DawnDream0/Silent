package io.github.dawndream0.silent.xposed

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.ItemStat
import io.github.dawndream0.silent.core.StatsSnapshot
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Publishes a compact snapshot through the app's private ContentProvider when the UI asks for one.
 *
 * Wake-lock counts and held time come from the framework's `BatteryStats`, which already keeps
 * per-UID/per-tag history. The module only keeps the counters it alone can know: how many
 * acquires it rejected. There is no periodic JSON rewrite and no per-acquire bookkeeping on the
 * hook path.
 */
internal class StatsReporter(
    private val xp: XposedInterface,
    initialContext: Context?,
    private val enabled: () -> Boolean,
    private val blockStats: () -> Boolean = { false },
    private val configured: (Int) -> Boolean = { false },
    private val loader: ClassLoader,
) {
    @Volatile
    private var context: Context? = initialContext

    private fun ctx(): Context? = context ?: SystemContext.get()?.also { context = it }

    private class Counters {
        val wakeLocks = AtomicLong()
        val alarms = AtomicLong()
        val permissions = AtomicLong()
        val appOps = AtomicLong()

        @Volatile
        var lastAt = 0L

        fun total(): Long =
            wakeLocks.get() + alarms.get() + permissions.get() + appOps.get()
    }

    /** Only blocked tags need to be remembered by the module; successful ones come from BatteryStats. */
    private class Item {
        val blocked = AtomicLong()

        @Volatile
        var lastAt = 0L
    }

    private class AppItems {
        val wakeLocks = ConcurrentHashMap<String, Item>()
        val alarms = ConcurrentHashMap<String, Item>()
    }

    private val wakeLocks = AtomicLong()
    private val alarms = AtomicLong()
    private val permissions = AtomicLong()
    private val appOps = AtomicLong()
    private val perApp = ConcurrentHashMap<Int, Counters>()
    private val items = ConcurrentHashMap<Int, AppItems>()
    private val nameCache = ConcurrentHashMap<Int, String>()

    /**
     * Raw BatteryStats snapshot captured when the user presses "重置统计". BatteryStats itself is
     * cumulative and cannot be cleared per app, so later snapshots subtract this baseline and show
     * only data accumulated after the reset.
     */
    @Volatile
    private var systemBaseline: Map<Int, AppStat> = emptyMap()

    private val thread = HandlerThread("SilentStats").apply {
        priority = Process.THREAD_PRIORITY_BACKGROUND
        start()
    }
    private val handler = Handler(thread.looper)

    @Volatile
    private var started = false

    @Volatile
    private var lastRequest = Long.MIN_VALUE

    /** Kept for lifecycle symmetry; the worker has no periodic task to start. */
    fun start() {
        started = true
    }

    fun shutdown() {
        started = false
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }

    /**
     * Zeros module-side block counters and events without touching the system BatteryStats.
     *
     * The tag maps intentionally survive: they are also the catalogue that keeps per-tag switches
     * visible, so clearing statistics must not make a configured wake-lock/alarm tag disappear.
     */
    fun clearBlocks() {
        wakeLocks.set(0)
        alarms.set(0)
        permissions.set(0)
        appOps.set(0)
        for (c in perApp.values) {
            c.wakeLocks.set(0)
            c.alarms.set(0)
            c.permissions.set(0)
            c.appOps.set(0)
            c.lastAt = 0L
        }
        for (app in items.values) {
            for (item in app.wakeLocks.values) {
                item.blocked.set(0L)
                item.lastAt = 0L
            }
            for (item in app.alarms.values) {
                item.blocked.set(0L)
                item.lastAt = 0L
            }
        }
        Diagnostics.clearEvents()
    }

    /**
     * Clears every block counter/event and captures a BatteryStats baseline so the next snapshot
     * starts from zero for the user-visible wake statistics as well.
     */
    fun reset() {
        lastRequest = Long.MIN_VALUE
        if (!started) return
        handler.post {
            runCatching {
                clearBlocks()
                systemBaseline = captureSystemBaseline()
                publish(force = true, request = 0L)
            }
        }
    }

    /** Captures raw BatteryStats before the first post-reset snapshot is built. */
    private fun captureSystemBaseline(): Map<Int, AppStat> = SystemStatsReader.read(
        loader = loader,
        maxApps = MAX_TRACKED_APPS,
        configured = { false },
        packageOf = ::packageOf,
    ).associateBy { it.uid }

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
    // Block counters. These run only when a hook actually rejects something, never per check.
    // -----------------------------------------------------------------------------------------

    fun onWakeLockBlocked(uid: Int, tag: String, pkg: String? = null) {
        if (!blockStats()) return
        wakeLocks.incrementAndGet()
        val c = counters(uid)
        c.wakeLocks.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        if (tag.isNotEmpty()) {
            val item = appItems(uid).wakeLocks.computeIfAbsent(tag) { Item() }
            item.blocked.incrementAndGet()
            item.lastAt = c.lastAt
        }
        Diagnostics.event(uid, "wl", tag, pkg = pkg.orEmpty())
    }

    fun onAlarmBlocked(uid: Int, key: String, pkg: String? = null) {
        if (!blockStats()) return
        alarms.incrementAndGet()
        val c = counters(uid)
        c.alarms.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        if (key.isNotEmpty()) {
            appItems(uid).alarms.computeIfAbsent(key) { Item() }.blocked.incrementAndGet()
        }
        Diagnostics.event(uid, "alarm", key, pkg = pkg.orEmpty())
    }

    /**
     * Records only the existence of an alarm group, never a count. This keeps per-group switches
     * discoverable without restoring the old per-delivery counters; BatteryStats does not expose
     * AlarmManager's type+statsTag grouping.
     */
    fun observeAlarmTag(uid: Int, key: String) {
        // Tag discovery is configuration data, not a block counter. Keep it independent from the
        // test recorder so per-group alarm switches remain usable while block recording is off.
        if (!enabled() || uid <= 0 || key.isEmpty()) return
        val now = System.currentTimeMillis()
        val map = appItems(uid).alarms
        // Trim by recency instead of refusing new groups: an app can use more than eight distinct
        // groups over time, and the user must still be able to discover the newest one.
        map.computeIfAbsent(key) { Item() }.lastAt = now
        if (map.size > alarmTagLimit(uid) * 2) drop(map, alarmTagLimit(uid))
    }

    fun onPermissionBlocked(uid: Int, permission: String, pkg: String? = null) {
        if (!blockStats()) return
        permissions.incrementAndGet()
        val c = counters(uid)
        c.permissions.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        Diagnostics.event(uid, "perm", permission, pkg = pkg.orEmpty())
    }

    fun onAppOpBlocked(uid: Int, op: String, pkg: String? = null) {
        if (!blockStats()) return
        appOps.incrementAndGet()
        val c = counters(uid)
        c.appOps.incrementAndGet()
        c.lastAt = System.currentTimeMillis()
        Diagnostics.event(uid, "op", op, pkg = pkg.orEmpty())
    }

    /** Called when a pending apply fails, so the settings screen can surface it. */
    fun noteError(scope: String, message: String) {
        Diagnostics.hook(scope, false, message)
        xp.log(Log.WARN, TAG, "$scope: $message")
    }

    private fun counters(uid: Int): Counters = perApp.computeIfAbsent(uid) { Counters() }

    private fun appItems(uid: Int): AppItems = items.computeIfAbsent(uid) { AppItems() }

    private fun wakeTagLimit(uid: Int): Int =
        if (uid < FirstApp.Uid) MAX_SYSTEM_TAGS else MAX_TAGS

    private fun alarmTagLimit(uid: Int): Int =
        if (uid < FirstApp.Uid) MAX_SYSTEM_ALARM_TAGS else MAX_ALARM_TAGS

    // -----------------------------------------------------------------------------------------
    // On-demand publication
    // -----------------------------------------------------------------------------------------

    fun publishNow(force: Boolean = false, request: Long = 0L) {
        if (!started) return
        handler.post { runCatching { publish(force, request) } }
    }

    private fun publish(force: Boolean, request: Long) {
        // "统计与心跳" off means no heartbeat and no snapshot publication. A forced publish is
        // only used by reset(), which still needs to clear the last snapshot once.
        if (!enabled() && !force) return
        val ctx = ctx() ?: return
        // The request token is written to RemotePreferences by the app. It is not a private-store
        // key; reading it from the app-private file would always return the fallback and suppress
        // every snapshot.
        if (!force) {
            // Only an exact duplicate callback is coalesced. A backwards wall-clock adjustment
            // (NTP or manual time change) must not freeze the snapshot channel.
            if (request == lastRequest) return
            lastRequest = request
        }

        val now = System.currentTimeMillis()
        val snapshot = if (!enabled()) {
            emptySnapshot(now)
        } else {
            buildSnapshot(now)
        }
        try {
            if (!PrivateBridge.publishStats(ctx, encodeSnapshot(snapshot), now)) {
                Log.w(TAG, "unable to publish stats to the private store")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "unable to publish stats to the private store", t)
        }
    }

    /**
     * The private provider carries a Binder-backed string. A pathological package/tag set must not
     * make the whole snapshot fail to land, so progressively drop apps, tags, hooks and events
     * until the JSON is comfortably below the provider limit. Normal snapshots pass through whole.
     */
    private fun encodeSnapshot(snapshot: StatsSnapshot): String {
        var appsLimit = snapshot.apps.size
        var tagLimit = MAX_JSON_TAGS
        var eventsLimit = snapshot.events.size
        var hooksLimit = snapshot.hooks.size
        repeat(8) {
            val apps = snapshot.apps.take(appsLimit).map { app ->
                app.copy(
                    wakeLockTags = app.wakeLockTags.take(tagLimit),
                    alarmTags = app.alarmTags.take(tagLimit),
                )
            }
            val json = snapshot.copy(
                apps = apps,
                hooks = snapshot.hooks.take(hooksLimit),
                events = snapshot.events.take(eventsLimit),
            ).toJson()
            if (json.length <= MAX_STATS_JSON_CHARS) return json
            appsLimit = (appsLimit / 2).coerceAtLeast(if (snapshot.apps.isEmpty()) 0 else 1)
            tagLimit = (tagLimit / 2).coerceAtLeast(1)
            eventsLimit /= 2
            hooksLimit /= 2
        }
        // Extremely long package names or event details can still exceed the budget one item at
        // a time; keep one minimal app and drop diagnostics rather than sending invalid JSON.
        return snapshot.copy(
            apps = snapshot.apps.take(1).map {
                it.copy(
                    wakeLockTags = it.wakeLockTags.take(1),
                    alarmTags = it.alarmTags.take(1),
                )
            },
            hooks = emptyList(),
            events = emptyList(),
        ).toJson()
    }

    private fun emptySnapshot(now: Long): StatsSnapshot = StatsSnapshot(
        timestamp = now,
        hooks = Diagnostics.hooks(),
        events = Diagnostics.events(),
    )

    private fun buildSnapshot(now: Long): StatsSnapshot {
        trim()
        val system = SystemStatsReader.read(
            loader = loader,
            // Read enough UIDs to subtract the reset baseline before choosing the final top-N.
            // Using MAX_APPS here would let pre-reset heavy hitters occupy every slot with zero
            // delta and hide apps that only became active after the reset.
            maxApps = MAX_TRACKED_APPS,
            configured = configured,
            packageOf = ::packageOf,
        )
        val byUid = LinkedHashMap<Int, AppStat>()
        val baseline = effectiveBaseline(system)
        for (raw in system) {
            val stat = subtractSystemBaseline(raw, baseline[raw.uid]) ?: continue
            val c = perApp[stat.uid]
            val item = items[stat.uid]
            byUid[stat.uid] = stat.copy(
                pkg = stat.pkg.ifEmpty { packageOf(stat.uid) },
                wakeLocks = c?.wakeLocks?.get() ?: 0L,
                alarms = c?.alarms?.get() ?: 0L,
                permissions = c?.permissions?.get() ?: 0L,
                appOps = c?.appOps?.get() ?: 0L,
                lastAt = c?.lastAt ?: 0L,
                wakeLockTags = mergeTags(stat.wakeLockTags, item?.wakeLocks, wakeTagLimit(stat.uid)),
                alarmTags = mergeTags(emptyList(), item?.alarms, alarmTagLimit(stat.uid)),
            )
        }

        // Configured apps and apps with discovered/blocked tags must stay visible even when
        // BatteryStats has no successful lock for them (for example because every acquire was
        // blocked, or the app only schedules alarms and never holds a wake lock).
        for (uid in perApp.keys + items.keys) {
            if (byUid.containsKey(uid)) continue
            val c = perApp[uid]
            val item = items[uid]
            val hasTags = !item?.wakeLocks.isNullOrEmpty() || !item?.alarms.isNullOrEmpty()
            if ((c?.total() ?: 0L) == 0L && !configured(uid) && !hasTags) continue
            byUid[uid] = AppStat(
                uid = uid,
                pkg = packageOf(uid),
                wakeLocks = c?.wakeLocks?.get() ?: 0L,
                wakes = 0,
                heldMs = 0,
                alarms = c?.alarms?.get() ?: 0L,
                permissions = c?.permissions?.get() ?: 0L,
                appOps = c?.appOps?.get() ?: 0L,
                lastAt = c?.lastAt ?: 0L,
                wakeLockTags = mergeTags(emptyList(), item?.wakeLocks, wakeTagLimit(uid)),
                alarmTags = mergeTags(emptyList(), item?.alarms, alarmTagLimit(uid)),
            )
        }

        val ranked = byUid.values
            .sortedWith(
                compareByDescending<AppStat> {
                    it.wakes + it.wakeLocks + it.alarms + it.permissions + it.appOps
                }
                    .thenByDescending { it.lastAt }
                    .thenBy { it.uid },
            )
            .take(MAX_APPS)
        // Configured apps and apps with a tag catalogue must reach the UI even when every counter
        // is zero: the detail page needs them for the per-tag switches.
        val forced = byUid.values.filter {
            configured(it.uid) || it.wakeLockTags.isNotEmpty() || it.alarmTags.isNotEmpty()
        }
        val apps = (ranked + forced)
            .distinctBy { it.uid }
            .take(MAX_LISTED_APPS)

        return StatsSnapshot(
            timestamp = now,
            wakeLocks = wakeLocks.get(),
            alarms = alarms.get(),
            permissions = permissions.get(),
            appOps = appOps.get(),
            apps = apps,
            hooks = Diagnostics.hooks(),
            events = Diagnostics.events(),
        )
    }

    /**
     * BatteryStats counters are cumulative "since charged"; the framework starts a new session on
     * a charge cycle. A baseline captured before that would subtract from a fresh counter and
     * clamp every app to zero, so it is dropped as soon as any counter goes backwards.
     */
    private fun effectiveBaseline(system: List<AppStat>): Map<Int, AppStat> {
        val baseline = systemBaseline
        if (baseline.isEmpty()) return baseline
        val frameworkReset = system.any { raw ->
            val base = baseline[raw.uid] ?: return@any false
            raw.wakes < base.wakes || raw.heldMs < base.heldMs
        }
        if (!frameworkReset) return baseline
        systemBaseline = emptyMap()
        Log.i(TAG, "BatteryStats session reset detected, stats baseline dropped")
        return emptyMap()
    }

    /**
     * Subtracts the raw BatteryStats snapshot captured at reset. Counts can go backwards when the
     * framework itself resets (reboot, charger cycle), so every result is clamped at zero.
     */
    private fun subtractSystemBaseline(stat: AppStat, baseline: AppStat?): AppStat? {
        if (baseline == null) return stat
        val baseTags = baseline.wakeLockTags.associateBy { it.name }
        val tags = ArrayList<ItemStat>(stat.wakeLockTags.size)
        for (item in stat.wakeLockTags) {
            val base = baseTags[item.name]
            val count = (item.count - (base?.count ?: 0L)).coerceAtLeast(0L)
            val held = (item.heldMs - (base?.heldMs ?: 0L)).coerceAtLeast(0L)
            if (count > 0L || held > 0L) tags += item.copy(count = count, heldMs = held)
        }
        val wakes = (stat.wakes - baseline.wakes).coerceAtLeast(0L)
        val heldMs = (stat.heldMs - baseline.heldMs).coerceAtLeast(0L)
        if (wakes == 0L && heldMs == 0L && tags.isEmpty() && !configured(stat.uid)) return null
        return stat.copy(wakes = wakes, heldMs = heldMs, wakeLockTags = tags)
    }

    private fun mergeTags(
        observed: List<ItemStat>,
        blocked: Map<String, Item>?,
        limit: Int,
    ): List<ItemStat> {
        val merged = LinkedHashMap<String, ItemStat>()
        for (item in observed) {
            if (item.name.isNotEmpty()) merged[item.name] = item
        }
        blocked?.forEach { (tag, item) ->
            if (tag.isEmpty()) return@forEach
            val count = item.blocked.get()
            val old = merged[tag]
            merged[tag] = if (old == null) {
                ItemStat(tag, count = 0, blocked = count, heldMs = 0)
            } else {
                old.copy(blocked = count)
            }
        }
        return merged.values
            .sortedByDescending { it.count + it.blocked }
            .take(limit)
    }

    private fun trim() {
        if (perApp.size > MAX_TRACKED_APPS) {
            val keep = perApp.entries
                .sortedByDescending { it.value.total() + (items[it.key]?.wakeLocks?.size ?: 0) }
                .take(MAX_TRACKED_APPS)
                .mapTo(HashSet()) { it.key }
            perApp.keys.retainAll(keep)
            items.keys.retainAll(keep)
        }
        for ((uid, app) in items) {
            val wlLimit = wakeTagLimit(uid)
            val alarmLimit = alarmTagLimit(uid)
            if (app.wakeLocks.size > wlLimit * 2) drop(app.wakeLocks, wlLimit)
            if (app.alarms.size > alarmLimit * 2) drop(app.alarms, alarmLimit)
        }
    }

    /** Drops the least recently seen tags first, so a newly discovered group always survives. */
    private fun drop(map: ConcurrentHashMap<String, Item>, keep: Int) {
        map.entries.sortedWith(
            compareBy<Map.Entry<String, Item>> { it.value.lastAt }
                .thenBy { it.value.blocked.get() },
        )
            .take((map.size - keep).coerceAtLeast(0))
            .forEach { map.remove(it.key) }
    }

    companion object {
        private const val TAG = "Silent"
        private const val MAX_APPS = 50
        /** Ranked list plus forced (configured / tag-carrying) apps, kept well below the JSON budget. */
        private const val MAX_LISTED_APPS = 80
        private const val MAX_TRACKED_APPS = 200
        private const val MAX_TAGS = 15
        private const val MAX_ALARM_TAGS = 8
        private const val MAX_SYSTEM_TAGS = 40
        private const val MAX_SYSTEM_ALARM_TAGS = 24

        /** Keep the JSON under SettingsProvider's per-value budget with room for UTF-8 payloads. */
        private const val MAX_STATS_JSON_CHARS = 48_000
        private const val MAX_JSON_TAGS = 40
    }
}

/** Android's first application UID; UIDs below it are system/shared UIDs. */
internal object FirstApp {
    const val Uid = 10_000
}
