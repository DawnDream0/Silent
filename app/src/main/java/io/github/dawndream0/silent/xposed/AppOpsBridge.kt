package io.github.dawndream0.silent.xposed

import android.app.AppOpsManager
import android.content.Context
import java.lang.reflect.Method

/** Thin reflective wrapper around the hidden AppOpsManager#setMode / strOpToOp entry points. */
internal class AppOpsBridge(private val contextProvider: () -> Context?) {

    private fun manager(): AppOpsManager? = try {
        contextProvider()?.getSystemService(AppOpsManager::class.java)
    } catch (_: Throwable) {
        null
    }

    private val strOpToOp: Method? = try {
        AppOpsManager::class.java.getMethod("strOpToOp", String::class.java)
    } catch (_: Throwable) {
        null
    }

    private val setModeInt: Method? = try {
        AppOpsManager::class.java.getMethod(
            "setMode",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
            Int::class.javaPrimitiveType,
        )
    } catch (_: Throwable) {
        null
    }

    private val setModeString: Method? = try {
        AppOpsManager::class.java.getMethod(
            "setMode",
            String::class.java,
            Int::class.javaPrimitiveType,
            String::class.java,
            Int::class.javaPrimitiveType,
        )
    } catch (_: Throwable) {
        null
    }

    val available: Boolean
        get() = manager() != null && (setModeInt != null || setModeString != null)

    fun opToInt(op: String): Int? = try {
        strOpToOp?.invoke(null, op) as? Int
    } catch (_: Throwable) {
        null
    }

    fun currentMode(op: String, uid: Int, pkg: String): Int? = try {
        manager()?.unsafeCheckOpNoThrow(op, uid, pkg)
    } catch (_: Throwable) {
        null
    }

    fun set(op: String, uid: Int, pkg: String, mode: Int): Boolean {
        val instance = manager() ?: return false
        try {
            val opInt = opToInt(op)
            if (setModeInt != null && opInt != null) {
                setModeInt.invoke(instance, opInt, uid, pkg, mode)
                return true
            }
            if (setModeString != null) {
                setModeString.invoke(instance, op, uid, pkg, mode)
                return true
            }
        } catch (_: Throwable) {
            // fall through to failure
        }
        return false
    }
}
