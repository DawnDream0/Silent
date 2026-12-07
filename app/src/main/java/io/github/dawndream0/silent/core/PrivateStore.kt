package io.github.dawndream0.silent.core

import android.content.Context
import android.provider.Settings

/**
 * App-side private storage for data produced inside system_server.
 *
 * This file lives in the app's private SharedPreferences and is not readable by other apps.
 * During a module/app version transition, reads fall back to the legacy [Settings.Global] keys so
 * the UI keeps working until the new module publishes its first private snapshot.
 */
object PrivateStore {

    private const val FILE = "silent_private"
    private const val KEY_STATS = "stats"
    private const val KEY_HEARTBEAT = "heartbeat"
    private const val KEY_APPS = "apps"
    private const val KEY_PERMS = "perms"

    fun stats(context: Context): String? {
        val private = prefs(context).getString(KEY_STATS, null)
        if (private != null) return private
        return runCatching {
            Settings.Global.getString(context.contentResolver, Keys.SETTINGS_STATS)
        }.getOrNull()
    }

    fun heartbeat(context: Context): Long {
        val private = prefs(context).getLong(KEY_HEARTBEAT, 0L)
        if (private > 0L) return private
        return runCatching {
            Settings.Global.getLong(context.contentResolver, Keys.SETTINGS_HEARTBEAT, 0L)
        }.getOrDefault(0L)
    }

    fun apps(context: Context): String? {
        val private = prefs(context).getString(KEY_APPS, null)
        if (private != null) return private
        return runCatching {
            Settings.Global.getString(context.contentResolver, Keys.SETTINGS_APPS)
        }.getOrNull()
    }

    fun perms(context: Context): String? {
        val private = prefs(context).getString(KEY_PERMS, null)
        if (private != null) return private
        return runCatching {
            Settings.Global.getString(context.contentResolver, Keys.SETTINGS_PERMS)
        }.getOrNull()
    }

    fun writeStats(context: Context, json: String, heartbeat: Long): Boolean = try {
        prefs(context).edit()
            .putString(KEY_STATS, json)
            .putLong(KEY_HEARTBEAT, heartbeat)
            .apply()
        true
    } catch (_: Throwable) {
        false
    }

    fun writeInventory(context: Context, apps: String, perms: String): Boolean = try {
        prefs(context).edit()
            .putString(KEY_APPS, apps)
            .putString(KEY_PERMS, perms)
            .apply()
        true
    } catch (_: Throwable) {
        false
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
