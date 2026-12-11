package com.carcarehelper.app.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement
import java.util.concurrent.ExecutionException

class RobolectricSqliteRetryRuleTest {
    private val description =
        Description.createTestDescription(
            "com.carcarehelper.app.ui.profile.ProfileScreenTest",
            "statsScreen_doesNotShowDeleteAction",
        )

    @Test
    fun retriesOnceOnSqliteConnectionPoolStackTrace_andLogsLoudly() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        var attempts = 0

        rule.evaluate {
            attempts++
            if (attempts == 1) {
                throw sqlitePoolStackException("Unexpected pool state")
            }
        }

        assertEquals(2, attempts)
        assertEquals(2, logs.size)
        assertTrue(logs[0].contains("[FLAKE-RETRY]"))
        assertTrue(logs[0].contains("ProfileScreenTest#statsScreen_doesNotShowDeleteAction"))
        assertTrue(logs[0].contains("attempt 1/2"))
        assertTrue(logs[1].contains("passed on retry (attempt 2/2)"))
    }

    @Test
    fun retriesOnceOnWrappedConnectionPoolClosedException() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        var attempts = 0

        rule.evaluate {
            attempts++
            if (attempts == 1) {
                val root =
                    IllegalStateException(
                        "Cannot perform this operation because the connection pool has been closed.",
                    )
                throw ExecutionException("Robolectric setup failed", root)
            }
        }

        assertEquals(2, attempts)
        assertEquals(2, logs.size)
    }

    @Test
    fun stopsAfterMaxOneRetry_andRethrowsSecondFailure() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        val firstFailure = sqlitePoolStackException("first strike")
        val secondFailure = sqlitePoolStackException("second strike")
        var attempts = 0

        try {
            rule.evaluate {
                attempts++
                throw if (attempts == 1) firstFailure else secondFailure
            }
            fail("Expected secondFailure to be thrown")
        } catch (thrown: IllegalStateException) {
            assertSame(secondFailure, thrown)
        }

        assertEquals(2, attempts)
        assertEquals(1, logs.size)
    }

    @Test
    fun doesNotRetryAssertionError() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        val assertionError = AssertionError("expected <100> but was <95>")
        var attempts = 0

        try {
            rule.evaluate {
                attempts++
                throw assertionError
            }
            fail("Expected AssertionError to be thrown")
        } catch (thrown: AssertionError) {
            assertSame(assertionError, thrown)
        }

        assertEquals(1, attempts)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun doesNotRetryUnrelatedIllegalStateException() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        val unrelated = IllegalStateException("Cannot call setContent twice per TestCase")
        var attempts = 0

        try {
            rule.evaluate {
                attempts++
                throw unrelated
            }
            fail("Expected unrelated IllegalStateException to be thrown")
        } catch (thrown: IllegalStateException) {
            assertSame(unrelated, thrown)
        }

        assertEquals(1, attempts)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun doesNotRetryMultipleFailureWhenAssertionPairedWithPoolFlake() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        val multiple =
            MultipleFailureException(
                listOf(
                    AssertionError("real regression"),
                    sqlitePoolStackException("pool closed in tearDown"),
                ),
            )
        var attempts = 0

        try {
            rule.evaluate {
                attempts++
                throw multiple
            }
            fail("Expected MultipleFailureException to be thrown")
        } catch (thrown: MultipleFailureException) {
            assertSame(multiple, thrown)
        }

        assertEquals(1, attempts)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun retriesMultipleFailureWhenAllFailuresMatchPoolFlake() {
        val logs = mutableListOf<String>()
        val rule = RobolectricSqliteRetryRule(logger = logs::add)
        var attempts = 0

        rule.evaluate {
            attempts++
            if (attempts == 1) {
                throw MultipleFailureException(
                    listOf(
                        sqlitePoolStackException("setup pool error"),
                        sqlitePoolStackException("teardown pool error"),
                    ),
                )
            }
        }

        assertEquals(2, attempts)
        assertEquals(2, logs.size)
    }

    private fun RobolectricSqliteRetryRule.evaluate(block: () -> Unit) {
        val stmt =
            object : Statement() {
                override fun evaluate() {
                    block()
                }
            }
        apply(stmt, description).evaluate()
    }

    private fun sqlitePoolStackException(message: String): IllegalStateException =
        IllegalStateException(message).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        "android.database.sqlite.SQLiteConnectionPool",
                        "throwIfClosedLocked",
                        "SQLiteConnectionPool.java",
                        1012,
                    ),
                    StackTraceElement(
                        "android.database.sqlite.SQLiteConnectionPool",
                        "acquireConnection",
                        "SQLiteConnectionPool.java",
                        350,
                    ),
                )
        }
}
