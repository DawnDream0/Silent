package io.github.dawndream0.silent

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import io.github.dawndream0.silent.core.Keys
import io.github.dawndream0.silent.core.PrivateStore

/**
 * Receives system_server snapshots and stores them in this app's private SharedPreferences.
 *
 * The provider is exported because system_server must be able to call it, but every call checks
 * the caller UID and only UID 1000 is accepted. It implements no read operation: other apps cannot
 * query the inventory, permission map or statistics through it.
 */
class PrivateDataProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val result = Bundle()
        if (Binder.getCallingUid() != Process.SYSTEM_UID) {
            result.putBoolean(Keys.PRIVATE_RESULT_OK, false)
            result.putString(Keys.PRIVATE_RESULT_ERROR, "caller is not system")
            return result
        }
        val ctx = context
        if (ctx == null) {
            result.putBoolean(Keys.PRIVATE_RESULT_OK, false)
            result.putString(Keys.PRIVATE_RESULT_ERROR, "no context")
            return result
        }

        val ok = when (method) {
            Keys.PRIVATE_METHOD_STATS -> {
                val json = extras?.getString(Keys.PRIVATE_EXTRA_STATS)
                val heartbeat = extras?.getLong(Keys.PRIVATE_EXTRA_HEARTBEAT, 0L) ?: 0L
                if (json == null || json.length > MAX_JSON_CHARS) {
                    false
                } else {
                    PrivateStore.writeStats(ctx, json, heartbeat)
                }
            }

            Keys.PRIVATE_METHOD_INVENTORY -> {
                val apps = extras?.getString(Keys.PRIVATE_EXTRA_APPS)
                val perms = extras?.getString(Keys.PRIVATE_EXTRA_PERMS)
                if (apps == null || perms == null ||
                    apps.length > MAX_JSON_CHARS || perms.length > MAX_JSON_CHARS
                ) {
                    false
                } else {
                    PrivateStore.writeInventory(ctx, apps, perms)
                }
            }

            else -> false
        }

        result.putBoolean(Keys.PRIVATE_RESULT_OK, ok)
        if (!ok) result.putString(Keys.PRIVATE_RESULT_ERROR, "rejected $method")
        return result
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private companion object {
        const val MAX_JSON_CHARS = 64_000
    }
}
