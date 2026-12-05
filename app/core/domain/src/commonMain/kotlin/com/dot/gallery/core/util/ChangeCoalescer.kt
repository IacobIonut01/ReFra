/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.min
import kotlin.time.TimeSource

private val monotonicStart = TimeSource.Monotonic.markNow()

/**
 * Collapses bursts of change signals into a single [action] run: a request
 * waits until either no new signal arrived for [quietMillis] or
 * [maxWaitMillis] elapsed since the first pending signal — whichever comes
 * first. [requestNow] skips the wait entirely. Signals that arrive while
 * [action] runs queue up and produce exactly one more run.
 *
 * Backed by a single loop coroutine launched in [scope] on [context].
 */
class ChangeCoalescer(
    scope: CoroutineScope,
    private val quietMillis: Long,
    private val maxWaitMillis: Long,
    context: CoroutineContext = EmptyCoroutineContext,
    private val nowMillis: () -> Long = { monotonicStart.elapsedNow().inWholeMilliseconds },
    private val action: suspend () -> Unit
) {

    // true = run immediately
    private val signals = Channel<Boolean>(Channel.UNLIMITED)

    init {
        scope.launch(context) {
            while (true) {
                var immediate = signals.receive()
                val firstPendingAt = nowMillis()
                // Collapse everything already queued; an immediate signal
                // skips the wait entirely.
                while (true) {
                    val s = signals.tryReceive().getOrNull() ?: break
                    if (s) immediate = true
                }
                while (!immediate) {
                    val remaining = maxWaitMillis - (nowMillis() - firstPendingAt)
                    if (remaining <= 0) break
                    val signal = withTimeoutOrNull(min(quietMillis, remaining)) {
                        signals.receive()
                    }
                    if (signal == null) break // quiet window passed
                    if (signal) {
                        // Immediate run: drop anything else already queued.
                        while (signals.tryReceive().getOrNull() != null) {
                        }
                        immediate = true
                    }
                }
                action()
            }
        }
    }

    fun request() {
        signals.trySend(false)
    }

    fun requestNow() {
        signals.trySend(true)
    }
}
