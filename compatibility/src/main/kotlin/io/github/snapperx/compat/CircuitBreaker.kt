package io.github.snapperx.compat

import java.util.concurrent.atomic.AtomicInteger

/**
 * Per-process crash guard for the Hook layer.
 *
 * HOOK-001 scope: in-memory counting only. Once [threshold] failures are recorded within the life of the
 * hooked process, [isTripped] latches true and callers MUST stop attempting interception and let the
 * native Xiaomi screenshot path run untouched.
 * This state is deliberately not persisted. A new `com.miui.screenshot` process receives a new breaker
 * and attempts installation again.
 */
class CircuitBreaker(private val threshold: Int = DEFAULT_THRESHOLD) {

    private val failures = AtomicInteger(0)

    @Volatile
    private var tripped = false

    /** True once too many failures have accumulated. Latches; never auto-resets within this process. */
    val isTripped: Boolean get() = tripped

    /** Hook callbacks must no-op when this becomes false. */
    val callbacksAllowed: Boolean get() = !tripped

    /** Record one hook failure. Returns true if this failure is the one that tripped the breaker. */
    fun recordFailure(): Boolean {
        if (tripped) return false
        if (failures.incrementAndGet() >= threshold) {
            tripped = true
            return true
        }
        return false
    }

    /** Reset counters for deterministic tests; production recovery is a screenshot-process restart. */
    fun reset() {
        failures.set(0)
        tripped = false
    }

    companion object {
        const val DEFAULT_THRESHOLD = 3
    }
}
