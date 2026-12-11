// The file is FlowBridge.kt (it holds both the subscription handle and the
// subscribe() bridge entry point), while detekt's file-level
// MatchingDeclarationName sees only the single class and wants
// FlowSubscription.kt — keeping the bridge name.
@file:Suppress("MatchingDeclarationName")

package com.carcarehelper.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Handle for one [Flow.subscribe] bridge subscription. Keeps the collection
 * alive until [cancel] stops it; the SwiftUI side stores this alongside the
 * view/observer lifetime (onAppear → subscribe, onDisappear → cancel).
 */
class FlowSubscription private constructor(
    private val scope: CoroutineScope,
) {
    /**
     * Stops the collection. No further callbacks are delivered after this
     * returns; calling it twice is harmless. The subscription must not be
     * reused after [cancel].
     */
    fun cancel() {
        scope.cancel()
    }

    companion object {
        // Factory instead of a public constructor: the Swift-visible surface
        // stays exactly { cancel() } — subscriptions are only ever created by
        // [Flow.subscribe].
        internal fun of(scope: CoroutineScope) = FlowSubscription(scope)
    }
}

/**
 * Flow → Swift callbacks bridge (phase 4 of docs/ios-port.md). SKIE is
 * deliberately NOT used for this (deferred in docs §4 — phase 3 needed no
 * Flow yet; revisit when sealed-class mapping or AsyncSequence conversion
 * actually pays off): Swift receives plain lambdas through this extension.
 *
 * Collects [this] flow on a dedicated coroutine scoped to
 * `Dispatchers.Main.immediate`, so ALL callbacks run on the iOS main thread
 * and can touch SwiftUI state directly (subscription itself may be called
 * from any thread). A [SupervisorJob] per subscription isolates failures:
 * one broken stream never cancels another.
 *
 * Error semantics:
 * - [onEach] fires per element;
 * - [onError] fires once on upstream failure (an exception thrown BY a
 *   callback also lands here — except cancellation, see below);
 * - [onDone] fires only after NORMAL completion — the Room observation flows
 *   this bridges never complete, so expect neither [onError] nor [onDone]
 *   for them until [FlowSubscription.cancel];
 * - [CancellationException] is rethrown, never routed to [onError]: it is
 *   [FlowSubscription.cancel] completing the job, not a failure.
 */
fun <T : Any> Flow<T>.subscribe(
    onEach: (T) -> Unit,
    onError: (Throwable) -> Unit = {},
    onDone: () -> Unit = {},
): FlowSubscription {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    scope.launch {
        try {
            this@subscribe.collect { onEach(it) }
            onDone()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Deliberately broad: this is the outermost boundary of a shared
            // callback bridge — any upstream failure must reach Swift's
            // onError instead of crashing the collector coroutine (detekt's
            // TooGenericExceptionCaught is off repo-wide).
            onError(e)
        }
    }
    return FlowSubscription.of(scope)
}
