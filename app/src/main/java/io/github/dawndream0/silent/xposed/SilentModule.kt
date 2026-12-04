package io.github.dawndream0.silent.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * Silent entry point.
 *
 * Registered through META-INF/xposed/java_init.list. Only system_server is in scope, everything
 * happens from [onSystemServerStarting].
 */
class SilentModule : XposedModule() {

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        log(
            Log.INFO,
            TAG,
            "loaded in ${param.processName} (systemServer=${param.isSystemServer}) api=${apiVersion}",
        )
    }

    /**
     * Hot reload, phase 1: runs in the old generation. The framework will retire this classloader
     * as soon as we return true, so every module-owned thread and preference listener must be
     * stopped here. Old hooks remain installed until the new generation replaces them, but they
     * already see an empty policy and fall through to the system.
     */
    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        log(Log.INFO, TAG, "hot reload requested, stopping old generation")
        return try {
            SystemServerHooks.prepareForHotReload()
            true
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "failed to prepare for hot reload", t)
            false
        }
    }

    /**
     * Hot reload, phase 2: runs in the new generation. The framework passes the old hook handles;
     * unhook them first, then install a completely fresh set backed by the new PolicyRepository.
     */
    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        log(Log.INFO, TAG, "hot reloaded, installing new generation")
        if (!param.isSystemServer) return
        val oldHandles = param.oldHookHandles
        oldHandles.forEach { handle ->
            runCatching { handle.unhook() }
                .onFailure { log(Log.WARN, TAG, "unhook ${handle.id} failed", it) }
        }
        val loader = oldHandles.asSequence()
            .mapNotNull { it.executable.declaringClass.classLoader }
            .firstOrNull()
            ?: SystemServerHooks::class.java.classLoader
        try {
            SystemServerHooks.install(this, loader)
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "failed to install hooks after hot reload", t)
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        log(Log.INFO, TAG, "system_server starting, installing hooks")
        try {
            SystemServerHooks.install(this, param.classLoader)
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "failed to install system_server hooks", t)
        }
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        // Not used: the scope is system_server only.
    }

    companion object {
        private const val TAG = "Silent"
    }
}
