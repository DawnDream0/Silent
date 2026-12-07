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
            // A failure can happen after stats/inventory/repository already started their threads.
            // Stop and clear them before allowing a retry, otherwise a second install would leave
            // a second set of workers and preference listeners behind.
            runCatching { prepareForHotReload() }
                .onFailure { cleanupError -> xp.log(Log.ERROR, TAG, "cleanup after failed install", cleanupError) }
            throw t
        }
    }

    private fun installInternal(xp: XposedInterface, loader: ClassLoader) {
        val context = SystemContext.get()
        Diagnostics.hook("SystemContext", context != null, if (context != null) "ok" else "null")
        // Remove the old public data as soon as the new module generation is installed. The app
        // still has a one-time read fallback for the case where an old module is writing them.
        if (context != null) PrivateBridge.clearLegacy(context)

        val stats = StatsReporter(
            xp,
            context,
            enabled = { PolicyHolder.repository?.current?.statsEnabled ?: true },
            blockStats = { PolicyHolder.repository?.current?.blockStatsEnabled ?: false },
            configured = { uid ->
                PolicyHolder.repository?.current?.apps?.get(uid)?.isConfigured == true
            },
            loader = loader,
        )
        this.stats = stats
        stats.start()

        // The inventory is request-driven; construct it before the repository so the preference
        // listener can hand it an explicit "refresh" request from the UI.
        val inventory = AppInventory(xp) { SystemContext.get() }
        this.inventory = inventory
        inventory.start()

        val repo = PolicyRepository(xp, context, stats, inventory)
        this.repository = repo
        PolicyHolder.repository = repo
        repo.start()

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
