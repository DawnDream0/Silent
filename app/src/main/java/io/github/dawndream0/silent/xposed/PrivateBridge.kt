package io.github.dawndream0.silent.xposed

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import io.github.dawndream0.silent.core.Keys

/**
 * system_server -> app private-data channel.
 *
 * The old implementation wrote app inventory, granted permissions and usage statistics into
 * [Settings.Global], where other processes could read them. The replacement calls a small
 * ContentProvider that lives in the Silent app process. The provider accepts calls only from
 * the system UID and stores the payload in the app's private SharedPreferences.
 *
 * The app is alive whenever it asks for a snapshot (the request originates there), so this does
 * not add a background service or a periodic wake-up. Legacy Global keys are removed as soon as
 * the corresponding private payload has landed, keeping the migration window short.
 */
internal object PrivateBridge {

    private const val TAG = "Silent"
    private const val MAX_PAYLOAD_CHARS = 64_000

    private val uri: Uri = Uri.parse("content://${Keys.PRIVATE_AUTHORITY}")

    @Volatile
    private var statsLegacyCleared = false

    @Volatile
    private var inventoryLegacyCleared = false

    fun publishStats(context: Context, json: String, heartbeat: Long): Boolean {
        if (json.length > MAX_PAYLOAD_CHARS) {
            Log.w(TAG, "stats payload too large: ${json.length}")
            return false
        }
        val extras = Bundle().apply {
            putString(Keys.PRIVATE_EXTRA_STATS, json)
            putLong(Keys.PRIVATE_EXTRA_HEARTBEAT, heartbeat)
        }
        val ok = call(context, Keys.PRIVATE_METHOD_STATS, extras)
        if (ok) clearLegacyStats(context)
        return ok
    }

    fun publishInventory(context: Context, apps: String, perms: String): Boolean {
        if (apps.length > MAX_PAYLOAD_CHARS || perms.length > MAX_PAYLOAD_CHARS) {
            Log.w(TAG, "inventory payload too large: apps=${apps.length} perms=${perms.length}")
            return false
        }
        val extras = Bundle().apply {
            putString(Keys.PRIVATE_EXTRA_APPS, apps)
            putString(Keys.PRIVATE_EXTRA_PERMS, perms)
        }
        val ok = call(context, Keys.PRIVATE_METHOD_INVENTORY, extras)
        if (ok) clearLegacyInventory(context)
        return ok
    }

    /**
     * Drops the old public keys at module install. The app has a read-only migration fallback for
     * the case where an old module generation is still writing them; the next private publish
     * (or this call) removes them for good.
     */
    fun clearLegacy(context: Context) {
        clearLegacyStats(context)
        clearLegacyInventory(context)
    }

    private fun clearLegacyStats(context: Context) {
        if (statsLegacyCleared) return
        val a = putGlobalNull(context, Keys.SETTINGS_STATS)
        val b = putGlobalNull(context, Keys.SETTINGS_HEARTBEAT)
        // No longer read or written by this generation; remove the last silent_* key as well.
        val c = putGlobalNull(context, Keys.SETTINGS_STATS_BOOT)
        statsLegacyCleared = a && b && c
    }

    private fun clearLegacyInventory(context: Context) {
        if (inventoryLegacyCleared) return
        val a = putGlobalNull(context, Keys.SETTINGS_APPS)
        val b = putGlobalNull(context, Keys.SETTINGS_PERMS)
        inventoryLegacyCleared = a && b
    }

    private fun putGlobalNull(context: Context, key: String): Boolean = try {
        Settings.Global.putString(context.contentResolver, key, null)
        true
    } catch (t: Throwable) {
        Log.w(TAG, "unable to clear legacy Global key $key", t)
        false
    }

    private fun call(context: Context, method: String, extras: Bundle): Boolean = try {
        val result = context.contentResolver.call(uri, method, null, extras)
        val ok = result?.getBoolean(Keys.PRIVATE_RESULT_OK) == true
        if (!ok) {
            Log.w(TAG, "private provider rejected $method: ${result?.getString(Keys.PRIVATE_RESULT_ERROR)}")
        }
        ok
    } catch (t: Throwable) {
        Log.w(TAG, "private provider unavailable for $method", t)
        false
    }
}
