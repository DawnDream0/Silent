package io.github.dawndream0.silent.xposed

import android.content.Context
import android.os.UserHandle
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

/**
 * Applies real permission changes on HyperOS 4 / Android 17.
 *
 * Android 17 moved `revokeRuntimePermission` and `updatePermissionFlags` off IPackageManager and
 * onto `android.permission.IPermissionManager`, exposed through the hidden client
 * `android.permission.PermissionManager`. That client takes a [UserHandle] and hides the deviceId
 * parameter, which is simpler and safer than driving the AIDL proxy by hand.
 */
internal class PermissionBridge(
    private val xp: XposedInterface,
    private val contextProvider: () -> Context?,
) {
    private var client: Any? = null
    private var clientClass: Class<*>? = null

    private var mGrant: Method? = null
    private var mRevoke: Method? = null
    private var mFlags: Method? = null

    @Volatile
    private var resolved = false

    @Volatile
    private var lastError: String? = null

    val available: Boolean
        get() = ensure() && (mGrant != null || mRevoke != null || mFlags != null)

    fun grant(pkg: String, permission: String, uid: Int): Boolean {
        if (!ensure()) return false
        val target = client ?: return false
        val user = userFor(uid) ?: return false
        val method = mGrant ?: return false
        return try {
            method.invoke(target, pkg, permission, user)
            true
        } catch (t: Throwable) {
            val message = describe("grantRuntimePermission", t)
            lastError = message
            xp.log(Log.WARN, TAG, message)
            false
        }
    }

    fun revoke(pkg: String, permission: String, uid: Int): Boolean {
        if (!ensure()) return false
        val target = client ?: return false
        val user = userFor(uid) ?: return false
        val method = mRevoke ?: return false
        return try {
            method.invoke(target, pkg, permission, user, REASON)
            true
        } catch (t: Throwable) {
            val message = describe("revokeRuntimePermission", t)
            lastError = message
            xp.log(Log.WARN, TAG, message)
            false
        }
    }

    fun updateFlags(pkg: String, permission: String, mask: Int, value: Int, uid: Int): Boolean {
        if (!ensure()) return false
        val target = client ?: return false
        val user = userFor(uid) ?: return false
        val method = mFlags ?: return false
        return try {
            method.invoke(target, pkg, permission, mask, value, user)
            true
        } catch (t: Throwable) {
            val message = describe("updatePermissionFlags", t)
            lastError = message
            xp.log(Log.WARN, TAG, message)
            false
        }
    }

    fun status(): String = if (available) PERMISSION_MANAGER else (lastError ?: "unavailable")

    /**
     * Real grant state for any uid (including dual apps). Returns null when the platform gives us
     * no way to ask, in which case the caller must not make state dependent decisions.
     *
     * `ActivityManager.checkComponentPermission` is the same helper the framework uses internally;
     * it is called with our own pid and the target uid, and our own permission hooks are bypassed
     * so the answer reflects the system, not the policy.
     */
    fun granted(pkg: String, permission: String, uid: Int): Boolean? {
        val method = checkMethod ?: return null
        return try {
            HookGate.off {
                val result = method.invoke(
                    null,
                    permission,
                    android.os.Process.myPid(),
                    uid,
                ) as? Int
                result != null && result == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        } catch (t: Throwable) {
            lastError = describe("checkComponentPermission", t)
            null
        }
    }

    private var checkMethod: Method? = null

    private fun ensure(): Boolean {
        if (resolved) return client != null
        resolved = true

        val ctx = contextProvider() ?: run {
            // Context is not ready during a very early boot; retry on the next call.
            resolved = false
            return false
        }

        clientClass = try {
            Class.forName(PERMISSION_MANAGER)
        } catch (t: Throwable) {
            lastError = "class $PERMISSION_MANAGER missing"
            return false
        }

        // Primary route: PackageManager#getPermissionManager(), the same instance the framework
        // hands to apps, so there is no Binder hop and no deviceId bookkeeping.
        if (client == null) {
            client = try {
                val pm = ctx.packageManager
                pm.javaClass.getMethod("getPermissionManager").invoke(pm)
            } catch (t: Throwable) {
                lastError = describe("PackageManager.getPermissionManager", t)
                null
            }
        }

        // Fallback: the service is also registered under Context.PERMISSION_SERVICE.
        if (client == null) {
            client = try {
                Context::class.java
                    .getMethod("getSystemService", String::class.java)
                    .invoke(ctx, PERMISSION_SERVICE)
            } catch (t: Throwable) {
                lastError = describe("getSystemService($PERMISSION_SERVICE)", t)
                null
            }
        }

        val type = clientClass
        if (client == null || type == null) return false

        mGrant = methodOrNull(
            type,
            "grantRuntimePermission",
            String::class.java,
            String::class.java,
            UserHandle::class.java,
        )
        mRevoke = methodOrNull(
            type,
            "revokeRuntimePermission",
            String::class.java,
            String::class.java,
            UserHandle::class.java,
            String::class.java,
        )
        mFlags = methodOrNull(
            type,
            "updatePermissionFlags",
            String::class.java,
            String::class.java,
            Integer.TYPE,
            Integer.TYPE,
            UserHandle::class.java,
        )

        if (mGrant == null && mRevoke == null && mFlags == null) {
            lastError = "no usable method on $PERMISSION_MANAGER"
        } else {
            xp.log(Log.INFO, TAG, "permission client ready: $PERMISSION_MANAGER")
        }

        checkMethod = try {
            Class.forName("android.app.ActivityManager")
                .getMethod("checkComponentPermission", String::class.java, Integer.TYPE, Integer.TYPE)
        } catch (_: Throwable) {
            null
        }
        return true
    }

    private fun userFor(uid: Int): UserHandle? {
        try {
            return UserHandle::class.java
                .getMethod("getUserHandleForUid", Integer.TYPE)
                .invoke(null, uid) as? UserHandle
        } catch (_: Throwable) {
            // fall through
        }
        return try {
            UserHandle::class.java
                .getMethod("of", Integer.TYPE)
                .invoke(null, uid / PER_USER_RANGE) as? UserHandle
        } catch (t: Throwable) {
            lastError = describe("UserHandle.of", t)
            null
        }
    }

    private fun methodOrNull(type: Class<*>, name: String, vararg params: Class<*>): Method? = try {
        type.getMethod(name, *params)
    } catch (_: Throwable) {
        null
    }

    private fun describe(what: String, t: Throwable): String {
        val cause = (t as? java.lang.reflect.InvocationTargetException)?.cause ?: t
        return "$what: ${cause.javaClass.simpleName}: ${cause.message}"
    }

    companion object {
        private const val TAG = "Silent"
        private const val PERMISSION_MANAGER = "android.permission.PermissionManager"
        private const val PERMISSION_SERVICE = "permission"
        private const val PER_USER_RANGE = 100_000
        private const val REASON = "silent"
    }
}
