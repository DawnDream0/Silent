package io.github.dawndream0.silent

import android.app.Application
import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Last-resort crash recorder. A debug build cannot rely on the user having adb available, so the
 * uncaught exception is copied into the app's private files before the process dies. The settings
 * screen shows the first lines and the user can copy/share the full text.
 */
object AppCrash {

    private const val FILE = "last_crash.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val writer = StringWriter()
                error.printStackTrace(PrintWriter(writer))
                app.openFileOutput(FILE, Context.MODE_PRIVATE).use { out ->
                    out.write(
                        buildString {
                            append("thread=").append(thread.name).append('\n')
                            append("time=").append(System.currentTimeMillis()).append('\n')
                            append(writer.toString())
                        }.toByteArray(),
                    )
                }
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    fun read(app: Application): String? = runCatching {
        app.openFileInput(FILE).use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun clear(app: Application) {
        runCatching { app.deleteFile(FILE) }
    }
}
