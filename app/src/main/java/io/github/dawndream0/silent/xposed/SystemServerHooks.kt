package io.github.dawndream0.silent.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface

/** Installs every system_server hook once. */
internal object SystemServerHooks {

    @Volatile
    private var installed = false

    @Volatile
    private var stats: StatsReporter? = null
    @Volatile
    private var repository: PolicyRepository? = null
    @Volatile
    private var inventory: AppInventory? = null

    fun install(xp: XposedInterface, loader: ClassLoader) {
        if (installed) {
            xp.log(Log.INFO, TAG, "hooks already installed")
            return
        }
        installed = true
        try {
            installInternal(xp, loader)
        } catch (t: Throwable) {
            // Allow a later callback (e.g. after a soft reboot) to retry a partially failed setup.
            installed = false
            throw t
        }
    }

    private fun installInternal(xp: XposedInterface, loader: ClassLoader) {
        val context = SystemContext.get()
        Diagnostics.hook("SystemContext", context != null, if (context != null) "ok" else "null")

        val stats = StatsReporter(
            xp,
            context,
            enabled = { PolicyHolder.repository?.current?.statsEnabled ?: true },
            configured = { uid ->
                PolicyHolder.repository?.current?.apps?.get(uid)?.isConfigured == true
            },
        )
        this.stats = stats
        stats.start()

        val repo = PolicyRepository(xp, context, stats)
        this.repository = repo
        PolicyHolder.repository = repo
        repo.start()

        val inventory = AppInventory(xp) { SystemContext.get() }
        this.inventory = inventory
        inventory.start()

        WakeLockHook.install(xp, loader, repo, stats)
        AlarmHook.install(xp, loader, repo, stats)
        PermissionHook.install(xp, loader, repo, stats)

        xp.log(Log.INFO, TAG, "system_server hooks installed")
    }

    /**
     * Called from `onHotReloading` in the *old* module generation. Every module-owned thread and
     * listener must be stopped here before returning true; the framework then retires the old
     * classloader. Old hooks stay installed until the new generation unhooks them, but they now
     * observe an empty policy and pass through.
     */
    fun prepareForHotReload() {
        inventory?.shutdown()
        repository?.shutdown()
        stats?.shutdown()
        inventory = null
        repository = null
        stats = null
        PolicyHolder.repository = null
        installed = false
    }

    private const val TAG = "Silent"
}

internal object PolicyHolder {
    @Volatile
    var repository: PolicyRepository? = null
}
