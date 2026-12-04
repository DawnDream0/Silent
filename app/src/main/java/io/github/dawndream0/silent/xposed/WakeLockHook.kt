package io.github.dawndream0.silent.xposed

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * Blocks wake locks before they reach PowerManagerService's internal map.
 *
 * Everything is matched by uid, so a dual app (应用分身) can be blocked independently from its
 * main app. Matching is done per tag as well: the module listens to every acquire so the UI can
 * offer a per-tag switch, and only drops the ones the user disabled.
 *
 * Blocked tokens are remembered so the matching release call can be swallowed too; otherwise PMS
 * would only log "discarding released wake lock", which is harmless but noisy.
 */
internal object WakeLockHook {

    private data class Record(val uid: Int, val tag: String, val at: Long)

    private val blocked = ConcurrentHashMap<IBinder, Record>()

    fun install(
        xp: XposedInterface,
        loader: ClassLoader,
        repo: PolicyRepository,
        stats: StatsReporter,
    ): Boolean {
        val clazz = Reflect.findClass(loader, "com.android.server.power.PowerManagerService")
        if (clazz == null) {
            Diagnostics.hook("PowerManagerService", false, "class not found")
            return false
        }
        val acquires = Reflect.methods(clazz, "acquireWakeLockInternal").filter {
            it.parameterTypes.firstOrNull() == IBinder::class.java &&
                Reflect.stringParamIndexes(it).isNotEmpty()
        }
        if (acquires.isEmpty()) {
            Diagnostics.hook("PowerManagerService.acquire", false, "anchor not found")
            return false
        }

        var hooked = 0
        for (method in acquires) {
            val strings = Reflect.stringParamIndexes(method)
            val tagIndex = strings[0]
            val pkgIndex = strings.getOrNull(1) ?: -1
            val uidIndex = uidIndexOf(method)
            try {
                xp.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("silent.wl.acquire.${method.parameterCount}")
                    .intercept { chain ->
                        val args = chain.args
                        val token = args.getOrNull(0) as? IBinder
                        val tag = args.getOrNull(tagIndex) as? String ?: ""
                        val uid = if (uidIndex >= 0) args.getOrNull(uidIndex) as? Int else null
                        val pkgArg = if (pkgIndex >= 0) args.getOrNull(pkgIndex) as? String else null

                        val verdict = try {
                            decide(repo, stats, uid, pkgArg, tag, token)
                        } catch (_: Throwable) {
                            null
                        }

                        if (token != null && verdict != null) {
                            stats.forgetHold(token)
                            if (blocked.size > MAX_TRACKED) blocked.clear()
                            blocked[token] = Record(verdict, tag, SystemClock.elapsedRealtime())
                            null
                        } else {
                            chain.proceed()
                        }
                    }
                hooked++
                Diagnostics.hook(
                    "PowerManagerService.acquire",
                    true,
                    Reflect.signature(method) + " uid@$uidIndex",
                )
            } catch (t: Throwable) {
                xp.log(Log.ERROR, TAG, "hook acquire failed: ${Reflect.signature(method)}", t)
                Diagnostics.hook("PowerManagerService.acquire", false, t.toString())
            }
        }

        val releases = Reflect.methods(clazz, "releaseWakeLockInternal").filter {
            it.parameterTypes.firstOrNull() == IBinder::class.java
        }
        for (method in releases) {
            try {
                xp.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("silent.wl.release.${method.parameterCount}")
                    .intercept { chain ->
                        val token = chain.args.getOrNull(0) as? IBinder
                        // Count the real held time before the lock disappears from PMS.
                        stats.onWakeLockReleased(token)
                        if (token != null && blocked.remove(token) != null) {
                            null
                        } else {
                            chain.proceed()
                        }
                    }
                Diagnostics.hook(
                    "PowerManagerService.release",
                    true,
                    Reflect.signature(method),
                )
            } catch (t: Throwable) {
                xp.log(Log.ERROR, TAG, "hook release failed", t)
                Diagnostics.hook("PowerManagerService.release", false, t.toString())
            }
        }

        return hooked > 0
    }

    /**
     * `acquireWakeLockInternal(IBinder, int, int, String tag, String packageName, WorkSource,
     * String, int uid, int pid, IWakeLockCallback)`: uid is the third `int` in every known build.
     */
    private fun uidIndexOf(method: java.lang.reflect.Method): Int {
        val ints = method.parameterTypes.indices.filter {
            method.parameterTypes[it] == Integer.TYPE
        }
        return ints.getOrNull(2) ?: -1
    }

    /**
     * Records the observation and decides whether this acquire must be dropped.
     * Returns the uid the block is attributed to, or null to pass through.
     */
    private fun decide(
        repo: PolicyRepository,
        stats: StatsReporter,
        uid: Int?,
        pkg: String?,
        tag: String,
        token: IBinder?,
    ): Int? {
        if (tag.isEmpty()) return null

        // System owned locks are never touched: AlarmManager delivery locks are left alone, alarm
        // blocking happens in AlarmManagerService instead of swallowing a PowerManager acquire.
        if (uid == null || uid < FirstApp.Uid) return null

        stats.observeWakeLock(uid, tag, token)
        if (repo.shouldBlockWakeLock(uid, tag)) {
            // The caller records the dropped token but did not count the rejection; without this
            // every normal WakeLock block stayed invisible in the dashboard.
            stats.onWakeLockBlocked(uid, tag)
            return uid
        }
        return null
    }

    private const val TAG = "Silent"
    private const val MAX_TRACKED = 2048
}
