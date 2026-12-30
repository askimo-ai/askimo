/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import io.askimo.core.util.PcmAudioEncoder
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException

private const val LOUD = 16_384
private const val QUIET = 100

/**
 * Drives [AudioRecorder] with a [FakeTargetDataLine] instead of a sound card: what the line is
 * fed must come back out of [AudioRecorder.stop], and the callbacks must see each chunk.
 */
class AudioRecorderCaptureTest {

    @TempDir
    lateinit var tempDir: Path

    private val lines = ArrayDeque<FakeTargetDataLine>()
    private var formatSupported = true
    private var tempFileFailure: Exception? = null
    private val tempFiles = mutableListOf<Path>()
    private val recorders = mutableListOf<AudioRecorder>()

    private val source = object : AudioLineSource {
        override fun isSupported(format: AudioFormat) = formatSupported

        override fun newLine(format: AudioFormat): FakeTargetDataLine = lines.removeFirst()
    }

    @AfterEach
    fun stopRecorders() {
        recorders.forEach { it.cancel() }
    }

    // ── recording and stopping ───────────────────────────────────────────────

    @Test
    fun `start opens and starts the line for 16 kHz mono 16-bit little-endian PCM`() {
        val line = queueLine()
        val recorder = newRecorder()

        recorder.start()

        val opened = line.openedFormat!!
        assertEquals(AudioFormat.Encoding.PCM_SIGNED, opened.encoding)
        assertEquals(16_000f, opened.sampleRate)
        assertEquals(16, opened.sampleSizeInBits)
        assertEquals(1, opened.channels)
        assertFalse(opened.isBigEndian)
        assertTrue(line.wasStarted)
        assertTrue(recorder.isRecording)
    }

    @Test
    fun `stop returns a WAV of everything that was captured`() {
        val line = queueLine()
        val recorder = newRecorder()
        recorder.start()
        val first = pcm(LOUD, 100)
        val second = pcm(QUIET, 50)
        val third = pcm(LOUD, 10)
        listOf(first, second, third).forEach(line::feed)
        line.awaitConsumed(3)

        val wav = recorder.stop()

        assertArrayEquals(first + second + third, pcmOf(wav))
        val format = AudioSystem.getAudioInputStream(ByteArrayInputStream(wav)).format
        assertEquals(16_000f, format.sampleRate)
        assertEquals(16, format.sampleSizeInBits)
        assertEquals(1, format.channels)
        assertFalse(format.isBigEndian)
    }

    @Test
    fun `stop stops and closes the line and ends the recording`() {
        val line = queueLine()
        val recorder = newRecorder()
        recorder.start()

        recorder.stop()

        assertFalse(recorder.isRecording)
        assertEquals(1, line.stopCalls)
        assertEquals(1, line.closeCalls)
    }

    @Test
    fun `stop with nothing captured returns a valid empty WAV`() {
        queueLine()
        val recorder = newRecorder()
        recorder.start()

        val wav = recorder.stop()

        assertEquals(0, pcmOf(wav).size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
    }

    @Test
    fun `cancel closes the line and drops the capture`() {
        val line = queueLine()
        val recorder = newRecorder()
        recorder.start()
        line.feed(pcm(LOUD, 100))
        line.awaitConsumed(1)

        recorder.cancel()

        assertFalse(recorder.isRecording)
        assertEquals(1, line.stopCalls)
        assertEquals(1, line.closeCalls)
        assertEquals(0, pcmOf(recorder.stop()).size, "nothing is left to stop")
    }

    @Test
    fun `a second start while recording is rejected`() {
        queueLine()
        val recorder = newRecorder()
        recorder.start()

        val error = assertThrows(IllegalStateException::class.java) { recorder.start() }

        assertEquals("AudioRecorder is already recording", error.message)
        assertTrue(recorder.isRecording)
    }

    @Test
    fun `the recorder can record again after stop and after cancel`() {
        val firstLine = queueLine()
        val secondLine = queueLine()
        queueLine() // taken by the recording that is cancelled
        val thirdLine = queueLine()
        val recorder = newRecorder()

        recorder.start()
        firstLine.feed(pcm(LOUD, 10))
        firstLine.awaitConsumed(1)
        recorder.stop()
        recorder.start()
        secondLine.feed(pcm(QUIET, 20))
        secondLine.awaitConsumed(1)
        val secondWav = recorder.stop()
        recorder.start()
        recorder.cancel()
        recorder.start()
        thirdLine.feed(pcm(LOUD, 30))
        thirdLine.awaitConsumed(1)

        assertArrayEquals(pcm(QUIET, 20), pcmOf(secondWav), "the second recording does not include the first")
        assertArrayEquals(pcm(LOUD, 30), pcmOf(recorder.stop()), "the third does not include the cancelled one")
    }

    // ── temp file ────────────────────────────────────────────────────────────

    @Test
    fun `the capture goes to a temp file that stop deletes`() {
        queueLine()
        val recorder = newRecorder()

        recorder.start()
        val file = tempFiles.single()
        assertTrue(Files.exists(file), "the capture file exists while recording")

        recorder.stop()
        assertFalse(Files.exists(file), "stop deletes the capture file")
    }

    @Test
    fun `cancel deletes the temp file`() {
        queueLine()
        val recorder = newRecorder()
        recorder.start()
        val file = tempFiles.single()

        recorder.cancel()

        assertFalse(Files.exists(file))
    }

    // ── cannot open the microphone ───────────────────────────────────────────

    @Test
    fun `an unsupported format fails before any line or temp file is created`() {
        formatSupported = false
        val line = queueLine()
        val recorder = newRecorder()

        val error = assertThrows(MicrophoneUnavailableException::class.java) { recorder.start() }

        assertEquals("No microphone input line supports the required audio format", error.message)
        assertFalse(recorder.isRecording)
        assertEquals(0, line.closeCalls)
        assertTrue(tempFiles.isEmpty())
    }

    @Test
    fun `a line that cannot be opened explains how to grant microphone access`() {
        val cause = LineUnavailableException("line busy")
        queueLine(openFailure = cause)
        val recorder = newRecorder()

        val error = assertThrows(MicrophoneUnavailableException::class.java) { recorder.start() }

        assertEquals(
            "Could not open the microphone. Check system permissions for Askimo under " +
                "Privacy & Security > Microphone. (line busy)",
            error.message,
        )
        assertSame(cause, error.cause)
        assertFalse(recorder.isRecording)
        assertTrue(tempFiles.isEmpty())
    }

    @Test
    fun `a line failure without a message names the exception type`() {
        queueLine(openFailure = LineUnavailableException())
        val recorder = newRecorder()

        val error = assertThrows(MicrophoneUnavailableException::class.java) { recorder.start() }

        assertTrue(error.message!!.endsWith("(LineUnavailableException)"), error.message)
    }

    @Test
    fun `an operating system refusal is reported as denied access`() {
        val cause = SecurityException("no TCC grant")
        queueLine(openFailure = cause)
        val recorder = newRecorder()

        val error = assertThrows(MicrophoneUnavailableException::class.java) { recorder.start() }

        assertEquals("Microphone access was denied by the operating system.", error.message)
        assertSame(cause, error.cause)
        assertFalse(recorder.isRecording)
    }

    @Test
    fun `a temp file failure closes the opened line and reports the cause`() {
        val line = queueLine()
        val cause = IOException("disk full")
        tempFileFailure = cause
        val recorder = newRecorder()

        val error = assertThrows(MicrophoneUnavailableException::class.java) { recorder.start() }

        assertEquals("Could not allocate temporary storage for the recording. (disk full)", error.message)
        assertSame(cause, error.cause)
        assertEquals(1, line.closeCalls)
        assertFalse(recorder.isRecording)
    }

    @Test
    fun `a failed start leaves the recorder ready for the next one`() {
        queueLine(openFailure = LineUnavailableException("busy"))
        val retryLine = queueLine()
        val recorder = newRecorder()
        assertThrows(MicrophoneUnavailableException::class.java) { recorder.start() }

        recorder.start()
        retryLine.feed(pcm(LOUD, 10))
        retryLine.awaitConsumed(1)

        assertArrayEquals(pcm(LOUD, 10), pcmOf(recorder.stop()))
    }

    // ── callbacks ────────────────────────────────────────────────────────────

    @Test
    fun `onLevel gets the RMS level of each chunk`() {
        val line = queueLine()
        val recorder = newRecorder()
        val levels = CopyOnWriteArrayList<Float>()
        recorder.start(onLevel = { levels += it })

        val loud = pcm(LOUD, 400)
        line.feed(loud)
        line.feed(pcm(0, 400))
        line.awaitConsumed(2)

        assertEquals(listOf(PcmAudioEncoder.computeRmsLevel(loud, loud.size), 0f), levels.toList())
        assertEquals(0.5f, levels.first(), 0.001f)
    }

    @Test
    fun `onPcmChunk gets each chunk decoded to mono floats`() {
        val line = queueLine()
        val recorder = newRecorder()
        val chunks = CopyOnWriteArrayList<FloatArray>()
        recorder.start(onPcmChunk = { chunks += it })

        line.feed(pcm(LOUD, 4))
        line.feed(pcm(-LOUD, 2))
        line.awaitConsumed(2)

        assertEquals(2, chunks.size)
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f), chunks[0])
        assertArrayEquals(floatArrayOf(-0.5f, -0.5f), chunks[1])
    }

    @Test
    fun `callbacks run on a daemon capture thread named askimo-audio-recorder at top priority`() {
        val line = queueLine()
        val recorder = newRecorder()
        val seen = CopyOnWriteArrayList<Thread>()
        recorder.start(onLevel = { seen += Thread.currentThread() })

        line.feed(pcm(LOUD, 10))
        line.awaitConsumed(1)

        val thread = seen.single()
        assertEquals("askimo-audio-recorder", thread.name)
        assertTrue(thread.isDaemon)
        assertEquals(Thread.MAX_PRIORITY, thread.priority)
    }

    @Test
    fun `a failing callback ends the capture quietly but keeps the audio so far`() {
        val line = queueLine()
        val recorder = newRecorder()
        val captureThread = CopyOnWriteArrayList<Thread>()
        recorder.start(onLevel = {
            captureThread += Thread.currentThread()
            error("meter broke")
        })
        val first = pcm(LOUD, 10)

        line.feed(first)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (captureThread.isEmpty() && System.nanoTime() < deadline) Thread.sleep(5)
        captureThread.single().join(5_000)
        assertFalse(captureThread.single().isAlive, "the capture thread ends after the callback fails")
        line.feed(pcm(LOUD, 10))

        assertArrayEquals(first, pcmOf(recorder.stop()), "the chunk before the failure is kept, later ones are not read")
    }

    // ── silence timeout ──────────────────────────────────────────────────────

    @Test
    fun `silence after speech fires the timeout once`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceDurationMs = 100)

        line.feed(pcm(LOUD, 640))
        line.feed(pcm(0, 640))
        line.feed(pcm(0, 640))
        line.awaitConsumed(3)
        assertEquals(0, fired.get(), "80 ms of silence is short of 100 ms")

        line.feed(pcm(0, 640))
        line.feed(pcm(0, 640))
        line.awaitConsumed(5)

        assertEquals(1, fired.get(), "fires at 120 ms and not again for later silence")
    }

    @Test
    fun `silence without any speech never fires`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceDurationMs = 100)

        repeat(5) { line.feed(pcm(0, 640)) }
        line.awaitConsumed(5)

        assertEquals(0, fired.get())
    }

    @Test
    fun `speech restarts the silence count`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceDurationMs = 100)

        listOf(LOUD, 0, 0, LOUD, 0, 0).forEach { sample -> line.feed(pcm(sample, 640)) }
        line.awaitConsumed(6)

        assertEquals(0, fired.get(), "two 80 ms gaps never add up to 100 ms")
    }

    @Test
    fun `reaching exactly the duration fires`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceDurationMs = 100)

        line.feed(pcm(LOUD, 800))
        line.feed(pcm(0, 800))
        line.feed(pcm(0, 800))
        line.awaitConsumed(3)

        assertEquals(1, fired.get(), "two 50 ms chunks make exactly 100 ms")
    }

    @Test
    fun `a level equal to the threshold counts as speech`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        val speech = pcm(LOUD, 640)
        val threshold = PcmAudioEncoder.computeRmsLevel(speech, speech.size)
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceThreshold = threshold, silenceDurationMs = 100)

        line.feed(speech)
        line.feed(pcm(QUIET, 1600))
        line.awaitConsumed(2)

        assertEquals(1, fired.get())
    }

    @Test
    fun `quiet noise below the threshold counts as silence`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceThreshold = 0.02f, silenceDurationMs = 100)

        line.feed(pcm(LOUD, 640))
        line.feed(pcm(QUIET, 1600))
        line.awaitConsumed(2)

        assertEquals(1, fired.get())
    }

    @Test
    fun `a raised threshold turns moderate sound into silence`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceThreshold = 0.9f, silenceDurationMs = 100)

        line.feed(pcm(LOUD, 640))
        line.feed(pcm(LOUD, 1600))
        line.awaitConsumed(2)

        assertEquals(0, fired.get(), "no chunk reaches 0.9, so nobody ever spoke")
    }

    @Test
    fun `silence is counted in audio time, not wall-clock time`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceDurationMs = 100)

        line.feed(pcm(LOUD, 640))
        line.feed(pcm(0, 640))
        line.awaitConsumed(2)
        Thread.sleep(300)

        assertEquals(0, fired.get(), "300 ms of waiting adds nothing, only the 40 ms of captured silence counts")
    }

    @Test
    fun `an odd trailing byte does not count as a sample`() {
        val line = queueLine()
        val recorder = newRecorder()
        val fired = AtomicInteger()
        recorder.start(onSilenceTimeout = { fired.incrementAndGet() }, silenceDurationMs = 100)

        line.feed(pcm(LOUD, 640))
        line.feed(ByteArray(3201))
        line.awaitConsumed(2)

        assertEquals(1, fired.get(), "1600 whole samples are 100 ms")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun queueLine(openFailure: Exception? = null): FakeTargetDataLine = FakeTargetDataLine(openFailure).also { lines.addLast(it) }

    private fun newRecorder(): AudioRecorder = AudioRecorder(source) {
        tempFileFailure?.let { throw it }
        Files.createTempFile(tempDir, "capture-", ".pcm").also { tempFiles.add(it) }
    }.also { recorders += it }

    /** 16-bit little-endian PCM holding [samples] copies of [sample]. */
    private fun pcm(sample: Int, samples: Int): ByteArray {
        val bytes = ByteArray(samples * 2)
        repeat(samples) { index ->
            bytes[index * 2] = (sample and 0xFF).toByte()
            bytes[index * 2 + 1] = (sample shr 8).toByte()
        }
        return bytes
    }

    private fun pcmOf(wav: ByteArray): ByteArray = AudioSystem.getAudioInputStream(ByteArrayInputStream(wav)).use { it.readAllBytes() }
}
