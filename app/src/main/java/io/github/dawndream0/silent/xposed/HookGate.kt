package io.github.dawndream0.silent.xposed

/**
 * Breaks the feedback loop between our own bookkeeping and the hooks.
 *
 * When the reconciler asks the framework "is this permission granted for uid X", that call would
 * otherwise pass through our own `checkPermission` hooks and be answered with the policy value
 * instead of the real system state.
 */
internal object HookGate {
    @Volatile
    var bypass: Boolean = false

    inline fun <T> off(block: () -> T): T {
        val previous = bypass
        bypass = true
        try {
            return block()
        } finally {
            bypass = previous
        }
    }
}
