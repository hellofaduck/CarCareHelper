package com.carcarehelper.app.core

import kotlinx.coroutines.CancellationException

/**
 * runCatching for SUSPEND blocks. A cancelled coroutine must stay cancelled,
 * so [CancellationException] is rethrown instead of being captured as a
 * failure result — plain runCatching treats it like any other Throwable and
 * turns "the user left / the scope died" into "the operation failed".
 */
suspend fun <T> suspendRunCatching(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    }
