/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import dev.langchain4j.model.chat.response.StreamingHandle
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class StreamingCancellation(private val isCancelled: () -> Boolean) {
    private val stopped = AtomicBoolean(false)
    private val handle = AtomicReference<StreamingHandle?>()

    fun register(streamingHandle: StreamingHandle): Boolean {
        handle.set(streamingHandle)
        if (stopped.get() || isCancelled()) {
            cancel()
            return false
        }
        return true
    }

    fun check() {
        if (stopped.get() || isCancelled()) {
            cancel()
            throw CancellationException("Stopped by user")
        }
    }

    fun await(done: CountDownLatch) {
        try {
            do {
                check()
            } while (!done.await(100, TimeUnit.MILLISECONDS))
            check()
        } catch (e: InterruptedException) {
            cancel()
            Thread.currentThread().interrupt()
            throw CancellationException("Streaming interrupted").apply { initCause(e) }
        }
    }

    private fun cancel() {
        stopped.set(true)
        handle.getAndSet(null)?.cancel()
    }
}
