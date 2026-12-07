package io.github.dawndream0.silent.xposed

import android.content.pm.PackageManager
import android.util.Log
import io.github.libxposed.api.XposedInterface

/**
 * Soft permission denial for permissions that cannot be really revoked (signature, privileged,
 * vendor) and a second layer for everything else.
 *
 * Verified against HyperOS 4 (OS4.0.6.0, Android 17) `services.jar`:
 *  - `com.android.server.permission.access.permission.PermissionService` is the real
 *    implementation (the AOSP `PermissionManagerServiceImpl` no longer exists).
 *  - `com.android.server.pm.permission.PermissionManagerService` is the IPermissionManager stub
 *    that forwards to it.
 *  - `android.app.ActivityManager.checkComponentPermission/checkUidPermission` are static funnels
 *    used by PermissionEnforcer, ActivityManagerService, UriGrantsManager and WindowManager;
 *    they finally call `IPermissionManager.checkUidPermission`.
 *
 * The matcher is value based rather than signature based, so it copes with all of those shapes:
 * `(perm, pid, uid)`, `(pkg, perm, deviceId, userId)`, `(uid, perm, deviceId)`,
 * `(perm, uid, owningUid, exported)`.
 */
internal object PermissionHook {

    private class Target(val className: String, vararg val methods: String)

    private val TARGETS = listOf(
        // HyperOS 4's real implementation. Prefer one funnel over hooking every forwarding
        // layer (PermissionManagerService, PackageManagerService, ComputerEngine, AMS, WMS ...).
        Target(
            "com.android.server.permission.access.permission.PermissionService",
            "checkPermission",
            "checkUidPermission",
        ),
        // Fallback for AOSP-like builds where the access-service layer is absent.
        Target(
            "com.android.server.pm.permission.PermissionManagerService",
            "checkPermission",
            "checkUidPermission",
        ),
        Target(
            "com.android.server.pm.permission.PermissionManagerService\$PermissionManagerServiceInternalImpl",
            "checkPermission",
            "checkUidPermission",
        ),
        // Last-resort static funnel used by ContextImpl/ActivityManager callers.
        Target(
            "android.app.ActivityManager",
            "checkComponentPermission",
            "checkUidPermission",
        ),
    )

    fun install(
        xp: XposedInterface,
        loader: ClassLoader,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Boolean {
        // Install exactly one layer: the first one that yields usable anchors. Hooking all
        // forwarding layers multiplied every permission check by 5-10 matcher calls.
        for (target in TARGETS) {
            val clazz = Reflect.findClass(loader, target.className)
            if (clazz == null) {
                continue
            }

            var classHooks = 0
            for (name in target.methods) {
                for (method in Reflect.methods(clazz, name)) {
                    if (method.returnType != Integer.TYPE) continue
                    if (method.parameterTypes.size < 2) continue
                    if (Reflect.stringParamIndexes(method).isEmpty()) continue
                    if (method.isSynthetic) continue
                    if (java.lang.reflect.Modifier.isAbstract(method.modifiers)) continue
                    if (hook(xp, method, shortName(target.className), repo, stats)) classHooks++
                }
            }
            if (classHooks > 0) {
                Diagnostics.hook(
                    shortName(target.className),
                    true,
                    "single-layer hooks=$classHooks",
                )
                return true
            }
            Diagnostics.hook(shortName(target.className), false, "anchor not found")
        }
        Diagnostics.hook("PermissionHook", false, "no usable permission funnel")
        return false
    }

    private fun hook(
        xp: XposedInterface,
        method: java.lang.reflect.Method,
        label: String,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Boolean = try {
        xp.hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("silent.perm.$label.${method.name}.${method.parameterCount}")
            .intercept { chain ->
                // Our own reconciliation calls the framework for the real grant state; let it through.
                if (HookGate.bypass) return@intercept chain.proceed()
                // Never let a matcher failure disturb a permission check: fall back to the system.
                val hit = try {
                    repo.matchPermission(chain.args)
                } catch (_: Throwable) {
                    null
                }
                if (hit == null) {
                    chain.proceed()
                } else {
                    when (hit.state) {
                        io.github.dawndream0.silent.core.State.ALLOW -> PackageManager.PERMISSION_GRANTED
                        // IGNORE previously returned GRANTED and relied on AppOps. On HyperOS the
                        // app-op does not reliably gate every consumer, so "忽略" looked identical
                        // to "允许". Keep the AppOps ignore as an extra layer, but deny the
                        // permission check so the capability cannot be used at all.
                        io.github.dawndream0.silent.core.State.IGNORE,
                        io.github.dawndream0.silent.core.State.DENY -> {
                            stats.onPermissionBlocked(
                                hit.uid,
                                hit.permission,
                                repo.packageNameOf(hit.uid),
                            )
                            PackageManager.PERMISSION_DENIED
                        }
                        else -> PackageManager.PERMISSION_GRANTED
                    }
                }
            }
        true
    } catch (t: Throwable) {
        xp.log(Log.ERROR, TAG, "hook $label#${method.name} failed", t)
        false
    }

    private fun shortName(className: String): String = className.substringAfterLast('.')

    private const val TAG = "Silent"
}
