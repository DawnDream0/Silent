package io.github.dawndream0.silent.xposed

import io.github.dawndream0.silent.core.BlockEvent
import io.github.dawndream0.silent.core.HookStatus
import java.util.ArrayDeque

/** In-memory diagnostics for the settings screen: hook anchors plus a small event ring. */
internal object Diagnostics {

    private val hooks = ArrayList<HookStatus>()
    private val events = ArrayDeque<BlockEvent>()
    private const val MAX_EVENTS = 60

    @Synchronized
    fun hook(name: String, ok: Boolean, detail: String = "") {
        hooks.removeAll { it.name == name }
        hooks.add(HookStatus(name, ok, detail))
    }

    @Synchronized
    fun hooks(): List<HookStatus> = hooks.toList()

    @Synchronized
    fun event(
        uid: Int,
        kind: String,
        detail: String,
        at: Long = System.currentTimeMillis(),
        pkg: String = "",
    ) {
        if (events.size >= MAX_EVENTS) events.removeFirst()
        events.addLast(BlockEvent(at, uid, pkg, kind, detail))
    }

    @Synchronized
    fun clearEvents() {
        events.clear()
    }

    @Synchronized
    fun events(): List<BlockEvent> = events.toList()
}
