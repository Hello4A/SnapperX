package io.github.snapperx.compat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitBreakerTest {

    @Test
    fun tripsAtThresholdAndLatches() {
        val breaker = CircuitBreaker(threshold = 3)

        assertFalse(breaker.recordFailure())
        assertFalse(breaker.recordFailure())
        assertTrue(breaker.recordFailure())
        assertTrue(breaker.isTripped)
        assertFalse(breaker.recordFailure())
        assertTrue(breaker.isTripped)
    }

    @Test
    fun resetAllowsCallbacksAgain() {
        val breaker = CircuitBreaker(threshold = 1)
        assertTrue(breaker.recordFailure())

        breaker.reset()

        assertFalse(breaker.isTripped)
        assertTrue(breaker.recordFailure())
    }

    @Test
    fun newProcessGetsANewInMemoryBreaker() {
        val oldProcess = CircuitBreaker(threshold = 1)
        assertTrue(oldProcess.recordFailure())

        val newProcess = CircuitBreaker(threshold = 1)

        assertFalse(newProcess.isTripped)
    }

    @Test
    fun installAndCallbackFailuresShareTheSameThreshold() {
        val breaker = CircuitBreaker(threshold = 3)

        breaker.recordFailure() // install failure
        breaker.recordFailure() // callback failure
        assertTrue(breaker.callbacksAllowed)

        breaker.recordFailure() // reflection/dismiss callback failure
        assertFalse(breaker.callbacksAllowed)
    }

    @Test
    fun trippedCallbackGateIsANoOp() {
        val breaker = CircuitBreaker(threshold = 1)
        var callbackRuns = 0
        breaker.recordFailure()

        if (breaker.callbacksAllowed) callbackRuns += 1

        assertTrue(breaker.isTripped)
        assertTrue(callbackRuns == 0)
    }
}
