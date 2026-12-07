package io.github.dawndream0.silent.core

import org.json.JSONArray
import org.json.JSONObject

/** One wake lock tag / alarm group with system counts and module-side block counters. */
data class ItemStat(
    val name: String,
    /** Successful acquisitions reported by BatteryStats (or 0 for a block-only tag). */
    val count: Long = 0,
    /** Acquisitions rejected by the module. */
    val blocked: Long = 0,
    /** Accumulated held time reported by BatteryStats, in milliseconds. */
    val heldMs: Long = 0,
)

data class AppStat(
    val uid: Int,
    val pkg: String = "",
    /** Module-side rejected acquire count. */
    val wakeLocks: Long = 0,
    /** Successful acquisitions from BatteryStats (blocked acquires never reach PMS). */
    val wakes: Long = 0,
    /** Held time from BatteryStats, in milliseconds. */
    val heldMs: Long = 0,
    val alarms: Long = 0,
    val permissions: Long = 0,
    val appOps: Long = 0,
    /** Last module-side block time; system stats have no per-tag timestamp. */
    val lastAt: Long = 0,
    val wakeLockTags: List<ItemStat> = emptyList(),
    val alarmTags: List<ItemStat> = emptyList(),
)

data class HookStatus(
    val name: String,
    val ok: Boolean,
    val detail: String,
)

data class BlockEvent(
    val at: Long,
    val uid: Int,
    val pkg: String,
    val kind: String,
    val detail: String,
)

/** One installed instance: a package can exist in several users (dual apps). */
data class AppInstance(
    val uid: Int,
    val pkg: String,
    val userId: Int,
    val label: String = "",
    val system: Boolean = false,
    val version: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("u", uid)
        .put("p", pkg)
        .put("l", label)
        .put("s", system)
        .put("v", version)
}

/**
 * Snapshot published by system_server through the app's private provider and read by the UI.
 * Published on an explicit UI request, not on a periodic timer.
 */
data class StatsSnapshot(
    val timestamp: Long = 0,
    val wakeLocks: Long = 0,
    val alarms: Long = 0,
    val permissions: Long = 0,
    val appOps: Long = 0,
    val apps: List<AppStat> = emptyList(),
    val hooks: List<HookStatus> = emptyList(),
    val events: List<BlockEvent> = emptyList(),
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("ts", timestamp)
        root.put("wl", wakeLocks)
        root.put("al", alarms)
        root.put("pm", permissions)
        root.put("op", appOps)

        val appsJson = JSONArray()
        apps.forEach {
            appsJson.put(
                JSONObject()
                    .put("u", it.uid)
                    .put("p", it.pkg)
                    .put("wl", it.wakeLocks)
                    .put("wk", it.wakes)
                    .put("hm", it.heldMs)
                    .put("al", it.alarms)
                    .put("pm", it.permissions)
                    .put("op", it.appOps)
                    .put("t", it.lastAt)
                    .put("wlt", items(it.wakeLockTags))
                    .put("alt", items(it.alarmTags)),
            )
        }
        root.put("apps", appsJson)

        val hooksJson = JSONArray()
        hooks.forEach {
            hooksJson.put(
                JSONObject()
                    .put("n", it.name)
                    .put("ok", it.ok)
                    .put("d", it.detail),
            )
        }
        root.put("hooks", hooksJson)

        val eventsJson = JSONArray()
        events.forEach {
            eventsJson.put(
                JSONObject()
                    .put("t", it.at)
                    .put("u", it.uid)
                    .put("p", it.pkg)
                    .put("k", it.kind)
                    .put("d", it.detail),
            )
        }
        root.put("ev", eventsJson)
        return root.toString()
    }

    private fun items(list: List<ItemStat>): JSONArray {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject().put("n", it.name).put("c", it.count)
                    .put("b", it.blocked).put("h", it.heldMs),
            )
        }
        return array
    }

    companion object {
        fun fromJson(raw: String?): StatsSnapshot? {
            if (raw.isNullOrBlank()) return null
            return try {
                val root = JSONObject(raw)
                StatsSnapshot(
                    timestamp = root.optLong("ts"),
                    wakeLocks = root.optLong("wl"),
                    alarms = root.optLong("al"),
                    permissions = root.optLong("pm"),
                    appOps = root.optLong("op"),
                    apps = root.optJSONArray("apps").objects { o ->
                        AppStat(
                            uid = o.optInt("u"),
                            pkg = o.optString("p"),
                            wakeLocks = o.optLong("wl"),
                            wakes = o.optLong("wk"),
                            heldMs = o.optLong("hm"),
                            alarms = o.optLong("al"),
                            permissions = o.optLong("pm"),
                            appOps = o.optLong("op"),
                            lastAt = o.optLong("t"),
                            wakeLockTags = o.optJSONArray("wlt").items(),
                            alarmTags = o.optJSONArray("alt").items(),
                        )
                    },
                    hooks = root.optJSONArray("hooks").objects { o ->
                        HookStatus(
                            name = o.optString("n"),
                            ok = o.optBoolean("ok"),
                            detail = o.optString("d"),
                        )
                    },
                    events = root.optJSONArray("ev").objects { o ->
                        BlockEvent(
                            at = o.optLong("t"),
                            uid = o.optInt("u"),
                            pkg = o.optString("p"),
                            kind = o.optString("k"),
                            detail = o.optString("d"),
                        )
                    },
                )
            } catch (_: Throwable) {
                null
            }
        }

        /** Parses the instance list published by system_server. */
        fun instancesFromJson(raw: String?): List<AppInstance> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(raw)
                val out = ArrayList<AppInstance>(array.length())
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val uid = o.optInt("u")
                    val pkg = o.optString("p")
                    if (uid < 0 || pkg.isEmpty()) continue
                    out.add(
                        AppInstance(
                            uid = uid,
                            pkg = pkg,
                            userId = uid / 100_000,
                            label = o.optString("l"),
                            system = o.optBoolean("s", false),
                            version = o.optString("v"),
                        ),
                    )
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }

        /** Parses `silent_perms`: uid -> granted runtime permissions published by system_server. */
        fun grantedFromJson(raw: String?): Map<Int, Set<String>> {
            if (raw.isNullOrBlank()) return emptyMap()
            return try {
                val root = JSONObject(raw)
                val out = HashMap<Int, Set<String>>(root.length())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val uid = key.toIntOrNull() ?: continue
                    val array = root.optJSONArray(key) ?: continue
                    val set = HashSet<String>(array.length())
                    for (i in 0 until array.length()) {
                        array.optString(i).takeIf { it.isNotEmpty() }?.let { set.add(it) }
                    }
                    out[uid] = set
                }
                out
            } catch (_: Throwable) {
                emptyMap()
            }
        }

        private fun JSONArray?.items(): List<ItemStat> {
            if (this == null) return emptyList()
            val out = ArrayList<ItemStat>(length())
            for (i in 0 until length()) {
                val o = optJSONObject(i) ?: continue
                out.add(
                    ItemStat(o.optString("n"), o.optLong("c"), o.optLong("b"), o.optLong("h")),
                )
            }
            return out
        }

        private fun <T> JSONArray?.objects(map: (JSONObject) -> T): List<T> {
            if (this == null) return emptyList()
            val out = ArrayList<T>(length())
            for (i in 0 until length()) {
                optJSONObject(i)?.let { out.add(map(it)) }
            }
            return out
        }
    }
}
