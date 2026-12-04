package io.github.dawndream0.silent.xposed

import java.lang.reflect.Field
import java.lang.reflect.Method

/** Small reflection helpers. The framework classes we touch are not part of the public SDK. */
internal object Reflect {

    fun findClass(loader: ClassLoader, name: String): Class<*>? = try {
        Class.forName(name, false, loader)
    } catch (_: Throwable) {
        null
    }

    fun methods(clazz: Class<*>, name: String): List<Method> = try {
        clazz.declaredMethods.filter { it.name == name }
    } catch (_: Throwable) {
        emptyList()
    }

    fun field(clazz: Class<*>?, name: String): Field? {
        if (clazz == null) return null
        try {
            return clazz.getDeclaredField(name).apply { isAccessible = true }
        } catch (_: Throwable) {
            // fall through
        }
        return try {
            clazz.getField(name).apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
    }

    fun signature(method: Method): String =
        method.name + "(" + method.parameterTypes.joinToString(",") { it.simpleName } + ")"

    fun stringParamIndexes(method: Method): List<Int> =
        method.parameterTypes.indices.filter { method.parameterTypes[it] == String::class.java }

    fun firstParamOf(method: Method, type: Class<*>): Int =
        method.parameterTypes.indexOfFirst { it == type }
}
