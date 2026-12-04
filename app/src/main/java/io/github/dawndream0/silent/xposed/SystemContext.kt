package io.github.dawndream0.silent.xposed

import android.content.Context

/** Resolves the system context inside system_server without linking against hidden APIs. */
internal object SystemContext {

    private val SYSTEM_SERVER_OWNERS = listOf(
        "com.android.server.SystemServer",
        "com.android.server.SystemServiceManager",
    )
    private val SYSTEM_CONTEXT_FIELDS = listOf("mSystemContext", "sSystemContext", "mContext")

    fun get(): Context? {
        try {
            val activityThread = Class.forName("android.app.ActivityThread")
            val current = activityThread.getMethod("currentActivityThread").invoke(null)
            if (current != null) {
                (activityThread.getMethod("getSystemContext").invoke(current) as? Context)
                    ?.let { return it }
            }
            // Do NOT call ActivityThread.systemMain() here: before SystemServer creates its
            // context that would spawn a second system ActivityThread. Callers retry later.
        } catch (_: Throwable) {
            // fall through
        }
        try {
            val globals = Class.forName("android.app.AppGlobals")
            (globals.getMethod("getInitialApplication").invoke(null) as? Context)?.let { return it }
        } catch (_: Throwable) {
            // fall through
        }
        // Last resort: SystemServer keeps the context in a static field on some builds.
        for (owner in SYSTEM_SERVER_OWNERS) {
            try {
                val clazz = Class.forName(owner)
                for (name in SYSTEM_CONTEXT_FIELDS) {
                    val field = try {
                        clazz.getDeclaredField(name)
                    } catch (_: Throwable) {
                        continue
                    }
                    field.isAccessible = true
                    (field.get(null) as? Context)?.let { return it }
                }
            } catch (_: Throwable) {
                // try the next owner
            }
        }
        return null
    }
}
