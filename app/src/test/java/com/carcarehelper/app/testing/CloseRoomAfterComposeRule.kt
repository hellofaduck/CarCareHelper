package com.carcarehelper.app.testing

import androidx.room.RoomDatabase
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Closes the test's in-memory [RoomDatabase] in the OUTER rule position of a
 * [org.junit.rules.RuleChain], i.e. only after the compose rule (and every
 * other inner rule) has fully finished.
 *
 * Why not `database.close()` in `@After`: JUnit runs `@After` BEFORE the rule
 * teardown, so the Compose host activity, its ViewModels (`viewModelScope`
 * coroutines) and the screen state's flow collectors are all still alive when
 * the database goes away. A save/delete chain or an invalidation-driven
 * re-query that STARTS after `close()` has completed throws Room's
 * `IllegalStateException("Database is closed")` — room-runtime 2.8.x begins
 * every generated DAO call with `RoomDatabase.throwIfClosed()`, and its close
 * barrier only protects calls that already hold a connection, not a chain
 * paused between two calls. That is the teardown flake behind issue #25.
 *
 * Closing after the compose rule finished removes every producer of new DB
 * calls first: the host activity's teardown clears the ViewModelStore
 * (cancelling `viewModelScope`) and disposes the composition (stopping the
 * flow collectors). Pure lifecycle ordering — no sleeps, no busy-waits.
 *
 * Usage:
 * ```
 * private val composeRule = createComposeRule()
 *
 * @get:Rule
 * val rules: RuleChain =
 *     RuleChain
 *         .outerRule(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
 *         .around(composeRule)
 * ```
 *
 * The lookup runs at close time, so the `lateinit` guard belongs in the
 * lambda: a `setUp` failure must not be masked by an
 * `UninitializedPropertyAccessException` from the rule.
 */
class CloseRoomAfterComposeRule(
    private val database: () -> RoomDatabase?,
) : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } finally {
                    database()?.close()
                }
            }
        }
}
