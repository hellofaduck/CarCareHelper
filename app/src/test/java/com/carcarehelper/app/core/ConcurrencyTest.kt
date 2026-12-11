package com.carcarehelper.app.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * suspendRunCatching keeps the one contract plain runCatching breaks for
 * suspend blocks: cancellation escapes instead of masquerading as a failure.
 */
class ConcurrencyTest {
    @Test
    fun cancellationIsRethrown_notCapturedAsFailure() =
        runTest {
            val outcome = runCatching { suspendRunCatching<Unit> { throw CancellationException("stop") } }

            assertTrue(outcome.isFailure)
            assertTrue(outcome.exceptionOrNull() is CancellationException)
        }

    @Test
    fun ordinaryFailureIsCaptured() =
        runTest {
            val outcome = suspendRunCatching<Unit> { throw IllegalStateException("boom") }

            assertTrue(outcome.isFailure)
            assertEquals("boom", outcome.exceptionOrNull()?.message)
        }

    @Test
    fun successPassesThrough() =
        runTest {
            assertEquals(7, suspendRunCatching { 7 }.getOrNull())
        }
}
