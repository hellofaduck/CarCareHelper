package com.carcarehelper.app.testing

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies that wrapping [createComposeRule] inside [RobolectricSqliteRetryRule]
 * via [RuleChain] tears down and re-initializes the Compose host cleanly on
 * retry — both when the simulated SQLiteConnectionPool flake hits in `@Before`
 * and when it hits after `setContent`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RobolectricSqliteRetryRuleComposeTest {
    private val logs = mutableListOf<String>()
    private val testName = TestName()
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(testName)
            .around(RobolectricSqliteRetryRule(logger = logs::add))
            .around(composeRule)

    private var setUpCount = 0

    @Before
    fun setUp() {
        setUpCount++
        if (testName.methodName == "retryAfterSetUpFailure_reinitializesComposeRuleCleanly" && setUpCount == 1) {
            throw sqlitePoolFlake("simulated setup pool error")
        }
    }

    @Test
    fun retryAfterSetContent_reinitializesComposeRuleCleanly() {
        composeRule.setContent {
            Text("Retry succeeded on attempt $setUpCount")
        }
        if (setUpCount == 1) {
            throw sqlitePoolFlake("simulated post-setContent pool error")
        }
        composeRule.onNodeWithText("Retry succeeded on attempt 2").assertIsDisplayed()
        assertEquals(2, setUpCount)
        // Log 1 is emitted before attempt 2 starts; the recovery line logs after evaluate() returns.
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("[FLAKE-RETRY]"))
    }

    @Test
    fun retryAfterSetUpFailure_reinitializesComposeRuleCleanly() {
        composeRule.setContent {
            Text("Recovered after setup flake")
        }
        composeRule.onNodeWithText("Recovered after setup flake").assertIsDisplayed()
        assertEquals(2, setUpCount)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("[FLAKE-RETRY]"))
    }

    private fun sqlitePoolFlake(message: String): IllegalStateException =
        IllegalStateException(message).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        "android.database.sqlite.SQLiteConnectionPool",
                        "throwIfClosedLocked",
                        "SQLiteConnectionPool.java",
                        1012,
                    ),
                )
        }
}
