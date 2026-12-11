package com.carcarehelper.app.testing

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement

/**
 * Narrowly-scoped JUnit4 retry rule for the Robolectric native SQLite
 * `SQLiteConnectionPool` `IllegalStateException` flake family.
 *
 * Apply as the OUTER rule in a [org.junit.rules.RuleChain] around
 * `createComposeRule()` so a retry gets a fresh Compose host activity,
 * `@Before`, `@Test`, and `@After` lifecycle:
 *
 * ```kotlin
 * private val composeRule = createComposeRule()
 *
 * @get:Rule
 * val rules: RuleChain =
 *     RuleChain
 *         .outerRule(RobolectricSqliteRetryRule())
 *         .around(composeRule)
 * ```
 *
 * Only failures whose exception or cause chain is an [IllegalStateException]
 * coming from `SQLiteConnectionPool` are retried (at most [maxRetries] time,
 * default 1). Assertion failures, Compose timeouts, and unrelated exceptions
 * fail immediately without retry. Every retry logs loudly via [logger] (stderr
 * by default) so flakes remain visible in Docker/CI output.
 */
class RobolectricSqliteRetryRule(
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val logger: (String) -> Unit = System.err::println,
) : TestRule {
    init {
        require(maxRetries >= 0) { "maxRetries must be >= 0, was $maxRetries" }
    }

    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        object : Statement() {
            override fun evaluate() {
                evaluateWithRetry(base, description)
            }
        }

    private fun evaluateWithRetry(
        base: Statement,
        description: Description,
    ) {
        val totalAttempts = maxRetries + 1
        var attempt = 1
        while (true) {
            val failure = runAttempt(base)
            if (failure == null) {
                logRetryRecovery(description, attempt, totalAttempts)
                return
            }
            if (attempt > maxRetries || !isSqliteConnectionPoolFlake(failure)) {
                throw failure
            }
            logger(formatRetryLog(description, attempt, totalAttempts, failure))
            attempt++
        }
    }

    private fun logRetryRecovery(
        description: Description,
        attempt: Int,
        totalAttempts: Int,
    ) {
        if (attempt > 1) {
            logger(
                "[FLAKE-RETRY] ${formatTestName(description)}: " +
                    "passed on retry (attempt $attempt/$totalAttempts)",
            )
        }
    }

    private fun runAttempt(base: Statement): Throwable? =
        try {
            base.evaluate()
            null
        } catch (failure: Throwable) {
            failure
        }

    internal companion object {
        private const val DEFAULT_MAX_RETRIES = 1
        private const val MAX_CAUSE_DEPTH = 16
        private const val SQLITE_POOL_CLASS_TOKEN = "SQLiteConnectionPool"
        private const val CONNECTION_POOL_MESSAGE_TOKEN = "connection pool"

        /**
         * Matches only the Robolectric/Android SQLite connection pool
         * [IllegalStateException] flake family. For [MultipleFailureException]
         * (e.g. a failure in `@Test` plus a secondary failure in `@After`),
         * EVERY recorded failure must match so a real assertion or logic error
         * paired with a teardown pool error is never retried.
         */
        internal fun isSqliteConnectionPoolFlake(throwable: Throwable): Boolean =
            when (throwable) {
                is MultipleFailureException -> {
                    val failures = throwable.failures
                    failures.isNotEmpty() && failures.all { isSingleSqlitePoolFlake(it) }
                }

                else -> {
                    isSingleSqlitePoolFlake(throwable)
                }
            }

        private fun isSingleSqlitePoolFlake(throwable: Throwable): Boolean {
            val chain = causeChain(throwable)
            val hasAssertionError = chain.any { it is AssertionError }
            return !hasAssertionError && chain.any { isPoolIllegalState(it) }
        }

        private fun isPoolIllegalState(throwable: Throwable): Boolean {
            if (throwable !is IllegalStateException) return false
            val matchesStack =
                throwable.stackTrace.any { frame ->
                    frame.className.contains(SQLITE_POOL_CLASS_TOKEN)
                }
            val message = throwable.message.orEmpty()
            val matchesMessage =
                message.contains(SQLITE_POOL_CLASS_TOKEN, ignoreCase = true) ||
                    message.contains(CONNECTION_POOL_MESSAGE_TOKEN, ignoreCase = true)
            return matchesStack || matchesMessage
        }

        private fun causeChain(root: Throwable): List<Throwable> {
            val chain = mutableListOf<Throwable>()
            var current: Throwable? = root
            var depth = 0
            while (current != null && depth < MAX_CAUSE_DEPTH && chain.none { it === current }) {
                chain += current
                current = current.cause
                depth++
            }
            return chain
        }

        private fun formatTestName(description: Description): String =
            "${description.className}#${description.methodName}"

        private fun formatRetryLog(
            description: Description,
            attempt: Int,
            totalAttempts: Int,
            failure: Throwable,
        ): String {
            val summary = "${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
            return "[FLAKE-RETRY] ${formatTestName(description)}: " +
                "attempt $attempt/$totalAttempts failed with Robolectric SQLiteConnectionPool flake ($summary); " +
                "retrying (attempt ${attempt + 1}/$totalAttempts)"
        }
    }
}
