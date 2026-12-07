package io.github.dawndream0.silent.xposed

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import io.github.libxposed.api.XposedInterface
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/**
 * Publishes the installed instances of *other* users (应用分身 / dual apps) so the UI can list and
 * configure them. The main user is enumerated by the app itself, this only covers the rest.
 *
 * Runs in system_server, which is allowed to query packages per user; a normal app is not.
 * The scan is request-driven: the app writes [Keys.APPS_REQUEST] when the user taps refresh or
 * opens the list, so there is no 60-second full package scan in the background.
 */
internal class AppInventory(
    private val xp: XposedInterface,
    private val contextProvider: () -> Context?,
) {
    private var publishes = 0

    @Volatile
    private var refreshing = false

    private val worker: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "SilentInventory").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }

    fun shutdown() {
        worker.shutdownNow()
    }

    /** No periodic task is started; kept for the common component lifecycle. */
    fun start() = Unit

    /** Queues one full scan. Multiple requests while a scan is running collapse into one. */
    fun refresh() {
        if (refreshing) return
        refreshing = true
        worker.execute {
            try {
                publish()
            } catch (t: Throwable) {
                Diagnostics.hook("AppInventory", false, "scan: ${t.message}")
            } finally {
                refreshing = false
            }
        }
    }

    private fun publish() {
        val ctx = contextProvider() ?: return
        val pm = ctx.packageManager
        val users = userIds(ctx)
        if (users.isEmpty()) {
            Diagnostics.hook("AppInventory", false, "no user list")
            return
        }

        val flags = packageInfoFlags()
        val mainPackages = runCatching {
            packagesOfUser(pm, flags, 0)
        }.getOrNull() ?: runCatching {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(GET_PERMISSIONS.toInt())
        }.getOrNull().orEmpty()
        val mainByPkg = mainPackages
            .mapNotNull { info -> info.packageName?.let { it to info } }
            .toMap()
        val mainAdded = HashSet<String>()
        val array = JSONArray()
        val perms = JSONObject()
        var count = 0
        var queried = 0
        var permApps = 0
        val seenUids = HashSet<Int>()
        for (userId in users) {
            if (userId == 0) continue
            val packages = packagesOfUser(pm, flags, userId) ?: continue
            queried++
            for (info in packages) {
                val uid = info.applicationInfo?.uid ?: continue
                if (uid < FirstApp.Uid || !seenUids.add(uid)) continue
                val pkg = info.packageName ?: continue
                val main = mainByPkg[pkg]
                if (main != null && mainAdded.add(pkg)) {
                    val mainUid = main.applicationInfo?.uid ?: 0
                    array.put(appJson(pm, main, mainUid, pkg))
                    count++
                }
                array.put(appJson(pm, info, uid, pkg))
                count++
                if (permApps < MAX_PERM_APPS) {
                    val granted = grantedDangerous(pm, info)
                    if (granted.isNotEmpty()) {
                        perms.put(uid.toString(), JSONArray(granted))
                        permApps++
                    }
                }
                if (count >= MAX_INSTANCES) break
            }
            if (count >= MAX_INSTANCES) break
        }

        publishes++
        if (count == 0 && (publishes <= 3 || publishes % 10 == 0)) {
            // Some HyperOS builds hide the dual user from both UserManager and
            // getInstalledPackagesAsUser; probe each main package inside user 999 instead.
            count = probeClones(pm, flags, array, perms, seenUids)
        }

        try {
            val appsJson = jsonWithin(array, MAX_GLOBAL_JSON_CHARS)
            val permsJson = jsonWithin(perms, MAX_GLOBAL_JSON_CHARS)
            if (!PrivateBridge.publishInventory(ctx, appsJson, permsJson)) {
                Diagnostics.hook("AppInventory", false, "private publish rejected")
                return
            }
        } catch (t: Throwable) {
            Diagnostics.hook("AppInventory", false, "private publish: ${t.message}")
            return
        }
        Diagnostics.hook(
            "AppInventory",
            true,
            "users=${users.filter { it != 0 }} queried=$queried instances=$count perms=$permApps",
        )
    }

    private fun userIds(ctx: Context): List<Int> {
        val um = try {
            ctx.getSystemService("user")
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val fromUsers = try {
            @Suppress("UNCHECKED_CAST")
            val list = um.javaClass.getMethod("getUsers").invoke(um) as? List<Any>
            list?.mapNotNull { userInfoId(it) }
        } catch (_: Throwable) {
            null
        }
        if (!fromUsers.isNullOrEmpty()) {
            return (fromUsers + 999).distinct()
        }

        val fromProfiles = try {
            @Suppress("UNCHECKED_CAST")
            val list = um.javaClass.getMethod("getUserProfiles").invoke(um) as? List<*>
            list?.mapNotNull { handle ->
                try {
                    handle?.javaClass?.getMethod("getIdentifier")?.invoke(handle) as? Int
                } catch (_: Throwable) {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
        // MIUI/HyperOS keeps dual apps in user 999; probe it when the platform hides the user list.
        return ((fromProfiles ?: emptyList()) + 999).distinct()
    }

    private fun userInfoId(info: Any): Int? = try {
        info.javaClass.getField("id").getInt(info)
    } catch (_: Throwable) {
        try {
            info.javaClass.getMethod("getIdentifier").invoke(info) as? Int
        } catch (_: Throwable) {
            null
        }
    }

    private fun packageInfoFlags(): Any? = try {
        Class.forName("android.content.pm.PackageManager\$PackageInfoFlags")
            .getMethod("of", Long::class.javaPrimitiveType)
            .invoke(null, GET_PERMISSIONS)
    } catch (_: Throwable) {
        null
    }

    /** Granted runtime permissions of this instance, as the system sees them right now. */
    private fun grantedDangerous(pm: android.content.pm.PackageManager, info: PackageInfo): List<String> {
        val requested = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: return emptyList()
        val out = ArrayList<String>(8)
        for (i in requested.indices) {
            if (i >= flags.size) break
            if ((flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) == 0) continue
            val name = requested[i] ?: continue
            if (isDangerous(pm, name)) out.add(name)
            if (out.size >= MAX_PERMS_PER_APP) break
        }
        return out
    }

    private fun isDangerous(pm: android.content.pm.PackageManager, permission: String): Boolean {
        dangerous[permission]?.let { return it }
        val value = try {
            (pm.getPermissionInfo(permission, 0).protectionLevel and 0xF) == 1
        } catch (_: Throwable) {
            false
        }
        dangerous[permission] = value
        return value
    }

    private val dangerous = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Keeps a Binder-backed private-provider value below its per-call budget. */
    private fun jsonWithin(array: JSONArray, maxChars: Int): String {
        var current = array
        while (true) {
            val text = current.toString()
            if (text.length <= maxChars) return text
            if (current.length() == 0) return text
            val next = JSONArray()
            val keep = current.length() / 2
            for (i in 0 until keep) next.put(current.get(i))
            current = next
        }
    }

    private fun jsonWithin(obj: JSONObject, maxChars: Int): String {
        var keys = obj.keys().asSequence().toList()
        while (true) {
            val current = JSONObject()
            for (key in keys) current.put(key, obj.get(key))
            val text = current.toString()
            if (text.length <= maxChars) return text
            if (keys.isEmpty()) return text
            keys = keys.take(keys.size / 2)
        }
    }

    private fun appJson(
        pm: android.content.pm.PackageManager,
        info: PackageInfo,
        uid: Int,
        pkg: String,
    ): JSONObject = JSONObject()
        .put("u", uid)
        .put("p", pkg)
        .put("l", appLabel(pm, info))
        .put("s", isSystemApp(info))
        .put("v", info.versionName.orEmpty())

    private fun appLabel(
        pm: android.content.pm.PackageManager,
        info: PackageInfo,
    ): String = runCatching {
        info.applicationInfo?.loadLabel(pm)?.toString().orEmpty()
    }.getOrDefault("")

    private fun isSystemApp(info: PackageInfo): Boolean =
        ((info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0

    private fun packagesOfUser(
        pm: android.content.pm.PackageManager,
        flags: Any?,
        userId: Int,
    ): List<PackageInfo>? {
        val clazz = pm.javaClass
        val candidates = ArrayList<Pair<Method, Any>>(3)
        if (flags != null) {
            methodOrNull(clazz, "getInstalledPackagesAsUser", flags.javaClass, Integer.TYPE)
                ?.let { candidates.add(it to flags) }
        }
        methodOrNull(clazz, "getInstalledPackagesAsUser", java.lang.Long.TYPE, Integer.TYPE)
            ?.let { candidates.add(it to GET_PERMISSIONS) }
        methodOrNull(clazz, "getInstalledPackagesAsUser", Integer.TYPE, Integer.TYPE)
            ?.let { candidates.add(it to GET_PERMISSIONS.toInt()) }

        for ((method, arg) in candidates) {
            try {
                @Suppress("UNCHECKED_CAST")
                val list = method.invoke(pm, arg, userId) as? List<PackageInfo>
                if (!list.isNullOrEmpty()) return list
            } catch (_: Throwable) {
                // try the next signature
            }
        }
        return null
    }

    /** Probes user 999 one package at a time when enumeration is unavailable. */
    private fun probeClones(
        pm: android.content.pm.PackageManager,
        flags: Any?,
        array: JSONArray,
        perms: JSONObject,
        seenUids: HashSet<Int>,
    ): Int {
        val base = try {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(GET_PERMISSIONS.toInt())
        } catch (_: Throwable) {
            return 0
        }
        val baseByPkg = base.mapNotNull { info ->
            info.packageName?.let { it to info }
        }.toMap()
        val mainAdded = HashSet<String>()
        var count = 0
        var permApps = 0
        for (info in base) {
            if (count >= MAX_PROBES) break
            val pkg = info.packageName ?: continue
            val clone = packageInfoAsUser(pm, pkg, flags, 999) ?: continue
            val uid = clone.applicationInfo?.uid ?: continue
            if (uid < FirstApp.Uid || !seenUids.add(uid)) continue
            val main = baseByPkg[pkg]
            if (main != null && mainAdded.add(pkg)) {
                val mainUid = main.applicationInfo?.uid ?: 0
                array.put(appJson(pm, main, mainUid, pkg))
                count++
            }
            val json = appJson(pm, clone, uid, pkg)
            if (json.optString("l").isBlank() || json.optString("l") == pkg) {
                json.put("l", appLabel(pm, info).ifBlank { pkg })
            }
            if (!json.optBoolean("s") && isSystemApp(info)) json.put("s", true)
            array.put(json)
            count++
            if (permApps < MAX_PERM_APPS) {
                val granted = grantedDangerous(pm, clone)
                if (granted.isNotEmpty()) {
                    perms.put(uid.toString(), JSONArray(granted))
                    permApps++
                }
            }
        }
        return count
    }

    private fun packageInfoAsUser(
        pm: android.content.pm.PackageManager,
        pkg: String,
        flags: Any?,
        userId: Int,
    ): PackageInfo? {
        val clazz = pm.javaClass
        val candidates = ArrayList<Pair<Method, Any>>(3)
        if (flags != null) {
            methodOrNull(clazz, "getPackageInfoAsUser", String::class.java, flags.javaClass, Integer.TYPE)
                ?.let { candidates.add(it to flags) }
        }
        methodOrNull(clazz, "getPackageInfoAsUser", String::class.java, java.lang.Long.TYPE, Integer.TYPE)
            ?.let { candidates.add(it to GET_PERMISSIONS) }
        methodOrNull(clazz, "getPackageInfoAsUser", String::class.java, Integer.TYPE, Integer.TYPE)
            ?.let { candidates.add(it to GET_PERMISSIONS.toInt()) }
        for ((method, arg) in candidates) {
            try {
                return method.invoke(pm, pkg, arg, userId) as? PackageInfo
            } catch (_: Throwable) {
                // try the next signature
            }
        }
        return null
    }

    private fun methodOrNull(clazz: Class<*>, name: String, vararg params: Class<*>): Method? = try {
        clazz.getMethod(name, *params).apply { isAccessible = true }
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val TAG = "Silent"
        private const val MAX_INSTANCES = 800
        private const val MAX_PERM_APPS = 120
        private const val MAX_PERMS_PER_APP = 16
        private const val MAX_PROBES = 400
        private const val MAX_GLOBAL_JSON_CHARS = 48_000
        private const val GET_PERMISSIONS = 0x1000L
    }
}
