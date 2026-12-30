/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.Control
import javax.sound.sampled.DataLine
import javax.sound.sampled.Line
import javax.sound.sampled.LineListener
import javax.sound.sampled.TargetDataLine

/**
 * A microphone line fed by the test: [feed] queues the bytes the next [read] returns, and [read]
 * blocks until a chunk arrives or the line is closed — like a real line. [open] throws
 * [openFailure] when one is given.
 */
internal class FakeTargetDataLine(private val openFailure: Exception? = null) : TargetDataLine {
    private val chunks = LinkedBlockingQueue<ByteArray>()
    private val reads = AtomicInteger()
    private val stops = AtomicInteger()
    private val closes = AtomicInteger()

    @Volatile private var isOpenFlag = false

    @Volatile private var isStarted = false

    @Volatile var openedFormat: AudioFormat? = null
        private set

    val wasStarted: Boolean get() = isStarted
    val stopCalls: Int get() = stops.get()
    val closeCalls: Int get() = closes.get()

    fun feed(bytes: ByteArray) {
        chunks.put(bytes)
    }

    /** Waits until the capture loop has handled [count] chunks and is back to waiting for the next. */
    fun awaitConsumed(count: Int, timeoutMillis: Long = 5_000) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (reads.get() < count + 1) {
            check(System.nanoTime() < deadline) { "capture loop handled ${reads.get() - 1} of $count chunks" }
            Thread.sleep(5)
        }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        reads.incrementAndGet()
        while (isOpenFlag) {
            val chunk = chunks.poll(10, TimeUnit.MILLISECONDS) ?: continue
            val count = minOf(len, chunk.size)
            chunk.copyInto(b, off, 0, count)
            return count
        }
        return 0
    }

    override fun open(format: AudioFormat, bufferSize: Int) = open(format)

    override fun open(format: AudioFormat) {
        openFailure?.let { throw it }
        openedFormat = format
        isOpenFlag = true
    }

    override fun open() = open(AudioFormat(16_000f, 16, 1, true, false))

    override fun start() {
        isStarted = true
    }

    override fun stop() {
        stops.incrementAndGet()
        isStarted = false
    }

    override fun close() {
        closes.incrementAndGet()
        isOpenFlag = false
    }

    override fun isOpen(): Boolean = isOpenFlag

    override fun isRunning(): Boolean = isStarted

    override fun isActive(): Boolean = isStarted

    override fun getFormat(): AudioFormat? = openedFormat

    override fun getLineInfo(): Line.Info = DataLine.Info(TargetDataLine::class.java, openedFormat)

    override fun drain() = Unit

    override fun flush() = Unit

    override fun getBufferSize(): Int = 0

    override fun available(): Int = 0

    override fun getFramePosition(): Int = 0

    override fun getLongFramePosition(): Long = 0L

    override fun getMicrosecondPosition(): Long = 0L

    override fun getLevel(): Float = 0f

    override fun getControls(): Array<Control> = emptyArray()

    override fun isControlSupported(control: Control.Type): Boolean = false

    override fun getControl(control: Control.Type): Control = throw IllegalArgumentException("No controls")

    override fun addLineListener(listener: LineListener) = Unit

    override fun removeLineListener(listener: LineListener) = Unit
}
