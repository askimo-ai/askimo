/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import io.askimo.core.config.AppConfig
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val SCOPE_THREAD = "playback-scope"

/**
 * Drives [VoicePlaybackSession] with a fake speaker and a fake TTS service. The default text
 * "One. Two. Three." is three chunks for the fake's per-sentence chunking; each chunk's audio
 * is `audio:<chunk>`.
 */
@AskimoTestHome
class VoicePlaybackSessionTest {
    private val device = FakePlaybackDevice()
    private val tts = FakeTextToSpeech()
    private val resolveCalls = AtomicInteger()
    private val resolveThreads = CopyOnWriteArrayList<String>()
    private var resolveFailure: Exception? = null
    private val errors = CopyOnWriteArrayList<String>()

    private val session = VoicePlaybackSession(device) {
        resolveCalls.incrementAndGet()
        resolveThreads += Thread.currentThread().name
        resolveFailure?.let { throw it }
        tts
    }

    private val executor = Executors.newSingleThreadExecutor { Thread(it, SCOPE_THREAD) }
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())

    @BeforeEach
    fun defaultCacheLimits() {
        AppConfig.updateField("voice.ttsCacheMaxMessages", 5)
        AppConfig.updateField("voice.ttsCacheMaxBytes", 4L * 1024 * 1024)
    }

    @AfterEach
    fun tearDown() {
        session.stopAll()
        scope.cancel()
        executor.shutdownNow()
    }

    // ── playing a message ────────────────────────────────────────────────────

    @Test
    fun `a message is loading while its first chunk is synthesized, then playing`() {
        val gate = CompletableDeferred<Unit>()
        tts.gate = gate

        toggle("m1")
        await { tts.synthesized.size == 1 }

        assertEquals("m1", session.loadingMessageId)
        assertNull(session.playingMessageId)
        assertEquals(0, device.plays.size)

        gate.complete(Unit)
        awaitPlays(1)

        assertNull(session.loadingMessageId)
        assertEquals("m1", session.playingMessageId)
    }

    @Test
    fun `each chunk is synthesized and played only after the previous one finished`() {
        toggle("m1")
        awaitPlays(1)
        assertEquals(listOf("One."), tts.synthesized)

        device.completeCurrent()
        awaitPlays(2)
        assertEquals(listOf("One.", "Two."), tts.synthesized)

        device.completeCurrent()
        awaitPlays(3)
        assertEquals(listOf("One.", "Two.", "Three."), tts.synthesized)
        assertEquals(listOf("audio:One.", "audio:Two.", "audio:Three."), device.plays.map { String(it.audio) })
        assertEquals("m1", session.playingMessageId)
    }

    @Test
    fun `playback ends with nothing loading or playing`() {
        device.autoComplete = true

        playThrough("m1")

        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
        assertEquals(3, device.plays.size)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `audio is played in the format the TTS service produces`() {
        val wavTts = FakeTextToSpeech(outputFormat = VoiceAudioFormat.WAV)
        val wavSession = VoicePlaybackSession(device) { wavTts }

        wavSession.toggle("m1", "Hello.", scope) { errors += it }
        awaitPlays(1)

        assertEquals(VoiceAudioFormat.WAV, device.plays.single().format)
        wavSession.stopAll()
    }

    @Test
    fun `a packed provider synthesizes the whole text as one chunk`() {
        tts.chunkMode = TtsChunkMode.Packed()

        toggle("m1", "One. Two. Three.")
        awaitPlays(1)

        assertEquals(listOf("One. Two. Three."), tts.synthesized)
    }

    @Test
    fun `toggling a message first stops whatever was playing`() {
        tts.gate = CompletableDeferred()

        toggle("m1")

        assertEquals(1, device.stopCalls)
    }

    @Test
    fun `the TTS service is resolved and synthesizes off the caller's thread, playback runs on it`() {
        toggle("m1")
        awaitPlays(1)

        assertTrue(resolveThreads.none { it.startsWith(SCOPE_THREAD) }, "resolved on $resolveThreads")
        assertTrue(tts.synthesisThreads.none { it.startsWith(SCOPE_THREAD) }, "synthesized on ${tts.synthesisThreads}")
        assertTrue(device.plays.single().thread.startsWith(SCOPE_THREAD), "played on ${device.plays.single().thread}")
    }

    // ── stopping and switching ───────────────────────────────────────────────

    @Test
    fun `toggling the loading message cancels it`() {
        val gate = CompletableDeferred<Unit>()
        tts.gate = gate
        toggle("m1")
        await { tts.synthesized.size == 1 }

        toggle("m1")

        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
        gate.complete(Unit)
        Thread.sleep(150)
        assertEquals(0, device.plays.size, "the cancelled request never plays")
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `toggling the playing message stops it`() {
        toggle("m1")
        awaitPlays(1)

        toggle("m1")

        assertNull(session.playingMessageId)
        assertNull(session.loadingMessageId)
        device.completeCurrent()
        Thread.sleep(150)
        assertEquals(1, device.plays.size, "the remaining chunks are not played")
        assertEquals(listOf("One."), tts.synthesized)
    }

    @Test
    fun `toggling another message replaces the current one`() {
        toggle("m1")
        awaitPlays(1)

        toggle("m2", "Beta.")
        awaitPlays(2)

        assertEquals("m2", session.playingMessageId)
        assertNull(session.loadingMessageId)
        device.completeCurrent()
        await { session.playingMessageId == null }
        assertEquals(listOf("One.", "Beta."), tts.synthesized, "m1's remaining chunks were abandoned")
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `stopAll clears a loading message and ignores the late synthesis`() {
        val gate = CompletableDeferred<Unit>()
        tts.gate = gate
        toggle("m1")
        await { tts.synthesized.size == 1 }

        session.stopAll()

        assertNull(session.loadingMessageId)
        gate.complete(Unit)
        Thread.sleep(150)
        assertEquals(0, device.plays.size)
        assertNull(session.playingMessageId)
    }

    @Test
    fun `stopAll clears a playing message and stops the device`() {
        toggle("m1")
        awaitPlays(1)
        val stopsBefore = device.stopCalls

        session.stopAll()

        assertNull(session.playingMessageId)
        assertEquals(stopsBefore + 1, device.stopCalls)
    }

    @Test
    fun `stopAll with nothing playing is harmless`() {
        session.stopAll()

        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
        assertEquals(1, device.stopCalls)
    }

    // ── errors ───────────────────────────────────────────────────────────────

    @Test
    fun `a TTS service that cannot be created reports the error and clears loading`() {
        resolveFailure = VoiceServiceException("No text-to-speech provider")

        toggle("m1")
        await { errors.isNotEmpty() }

        assertEquals(listOf("No text-to-speech provider"), errors)
        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
    }

    @Test
    fun `a synthesis failure on the first chunk reports the error and clears loading`() {
        tts.failure = { throw VoiceServiceException("quota exceeded") }

        toggle("m1")
        await { errors.isNotEmpty() }

        assertEquals(listOf("quota exceeded"), errors)
        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
        assertEquals(0, device.plays.size)
    }

    @Test
    fun `a synthesis failure on a later chunk reports the error and clears playing`() {
        tts.failure = { text -> if (text == "Two.") VoiceServiceException("connection lost") else null }
        toggle("m1")
        awaitPlays(1)

        device.completeCurrent()
        await { errors.isNotEmpty() }

        assertEquals(listOf("connection lost"), errors)
        assertNull(session.playingMessageId)
        assertNull(session.loadingMessageId)
        assertEquals(1, device.plays.size)
    }

    @Test
    fun `a speaker that cannot play the first chunk reports the error and clears playing`() {
        device.failure = { AudioPlaybackException("No audio output device available for playback.") }

        toggle("m1")
        await { errors.isNotEmpty() }

        assertEquals(listOf("No audio output device available for playback."), errors)
        assertNull(session.playingMessageId)
        assertNull(session.loadingMessageId)
    }

    @Test
    fun `a speaker failure on a later chunk reports the error and clears playing`() {
        device.failure = { attempt -> if (attempt == 1) AudioPlaybackException("device gone") else null }
        toggle("m1")
        awaitPlays(1)

        device.completeCurrent()
        await { errors.isNotEmpty() }

        assertEquals(listOf("device gone"), errors)
        assertNull(session.playingMessageId)
        assertEquals(1, device.plays.size)
    }

    @Test
    fun `a failed run caches nothing, so retrying synthesizes again`() {
        tts.failure = { text -> if (text == "Two.") VoiceServiceException("down") else null }
        toggle("m1", "One. Two.")
        awaitPlays(1)
        device.completeCurrent()
        await { errors.isNotEmpty() }

        tts.failure = { null }
        device.autoComplete = true
        toggle("m1", "One. Two.")
        await { device.plays.size == 3 && session.playingMessageId == null }

        assertEquals(listOf("One.", "Two.", "One.", "Two."), tts.synthesized)
    }

    // ── cache ────────────────────────────────────────────────────────────────

    @Test
    fun `a message that played to the end is replayed from the cache without synthesizing again`() {
        device.autoComplete = true
        playThrough("m1")
        device.autoComplete = false

        toggle("m1")

        assertEquals("m1", session.loadingMessageId, "loading until the TTS service is resolved")
        awaitPlays(4)
        assertEquals("m1", session.playingMessageId)
        assertNull(session.loadingMessageId)
        assertEquals(3, tts.synthesized.size, "no new synthesis")
        device.completeCurrent()
        awaitPlays(5)
        device.completeCurrent()
        awaitPlays(6)
        assertEquals(listOf("audio:One.", "audio:Two.", "audio:Three."), device.plays.drop(3).map { String(it.audio) })
        assertEquals(2, resolveCalls.get(), "the service is still resolved, for its output format")
        assertEquals(tts.outputFormat, device.plays.last().format)
    }

    @Test
    fun `a cached replay plays every chunk in order and then stops playing`() {
        device.autoComplete = true
        playThrough("m1")

        playThrough("m1")

        assertEquals(6, device.plays.size)
        assertEquals(device.plays.take(3).map { String(it.audio) }, device.plays.drop(3).map { String(it.audio) })
        assertEquals(3, tts.synthesized.size)
    }

    @Test
    fun `stopping a cached replay midway plays no more chunks`() {
        device.autoComplete = true
        playThrough("m1")
        device.autoComplete = false
        toggle("m1")
        awaitPlays(4)
        device.completeCurrent()
        awaitPlays(5)

        session.stopAll()
        device.completeCurrent()
        Thread.sleep(150)

        assertEquals(5, device.plays.size)
        assertNull(session.playingMessageId)
    }

    @Test
    fun `a cached replay whose TTS service cannot be created reports the error`() {
        device.autoComplete = true
        playThrough("m1")
        resolveFailure = VoiceServiceException("tts down")

        toggle("m1")
        await { errors.isNotEmpty() }

        assertEquals(listOf("tts down"), errors)
        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
        assertEquals(3, device.plays.size)
    }

    @Test
    fun `a cached replay the speaker cannot play reports the error`() {
        device.autoComplete = true
        playThrough("m1")
        device.failure = { AudioPlaybackException("no speaker") }

        toggle("m1")
        await { errors.isNotEmpty() }

        assertEquals(listOf("no speaker"), errors)
        assertNull(session.loadingMessageId)
        assertNull(session.playingMessageId)
    }

    @Test
    fun `invalidate drops a message's cached audio`() {
        device.autoComplete = true
        playThrough("m1")
        session.invalidate("m1")

        playThrough("m1")

        assertEquals(6, tts.synthesized.size, "synthesized again")
    }

    @Test
    fun `invalidate leaves other messages cached`() {
        device.autoComplete = true
        playThrough("m1", "Aaa.")
        playThrough("m2", "Bbb.")
        session.invalidate("m1")

        playThrough("m2", "Bbb.")

        assertEquals(listOf("Aaa.", "Bbb."), tts.synthesized)
    }

    @Test
    fun `a message stopped before the end is not cached`() {
        toggle("m1", "One. Two.")
        awaitPlays(1)
        session.stopAll()

        toggle("m1", "One. Two.")
        awaitPlays(2)

        assertEquals(listOf("One.", "One."), tts.synthesized, "the second attempt synthesizes again")
    }

    @Test
    fun `the oldest cached message is evicted once the message limit is exceeded`() {
        AppConfig.updateField("voice.ttsCacheMaxMessages", 2)
        device.autoComplete = true
        playThrough("a", "Aaa.")
        playThrough("b", "Bbb.")
        playThrough("c", "Ccc.")

        playThrough("c", "Ccc.")
        playThrough("b", "Bbb.")
        assertEquals(listOf("Aaa.", "Bbb.", "Ccc."), tts.synthesized, "b and c are still cached")
        playThrough("a", "Aaa.")

        assertEquals(listOf("Aaa.", "Bbb.", "Ccc.", "Aaa."), tts.synthesized, "a was evicted")
    }

    @Test
    fun `eviction follows when audio was synthesized, not when it was last replayed`() {
        AppConfig.updateField("voice.ttsCacheMaxMessages", 2)
        device.autoComplete = true
        playThrough("a", "Aaa.")
        playThrough("b", "Bbb.")
        playThrough("a", "Aaa.")
        playThrough("c", "Ccc.")

        playThrough("b", "Bbb.")
        assertEquals(listOf("Aaa.", "Bbb.", "Ccc."), tts.synthesized, "b survived")
        playThrough("a", "Aaa.")

        assertEquals(listOf("Aaa.", "Bbb.", "Ccc.", "Aaa."), tts.synthesized, "a was evicted although replayed")
    }

    @Test
    fun `the oldest cached message is evicted once the byte limit is exceeded`() {
        AppConfig.updateField("voice.ttsCacheMaxBytes", 25L)
        device.autoComplete = true
        playThrough("a", "Aaa.")
        playThrough("b", "Bbb.")
        playThrough("c", "Ccc.")

        playThrough("c", "Ccc.")
        playThrough("b", "Bbb.")
        assertEquals(listOf("Aaa.", "Bbb.", "Ccc."), tts.synthesized, "20 of 25 bytes are cached")
        playThrough("a", "Aaa.")

        assertEquals(listOf("Aaa.", "Bbb.", "Ccc.", "Aaa."), tts.synthesized, "a was evicted at 30 bytes")
    }

    @Test
    fun `a message larger than the byte limit is not kept`() {
        AppConfig.updateField("voice.ttsCacheMaxBytes", 5L)
        device.autoComplete = true
        playThrough("a", "Aaa.")

        playThrough("a", "Aaa.")

        assertEquals(listOf("Aaa.", "Aaa."), tts.synthesized)
    }

    @Test
    fun `the cache is per message`() {
        device.autoComplete = true
        playThrough("a", "Aaa.")

        playThrough("b", "Bbb.")

        assertEquals(listOf("Aaa.", "Bbb."), tts.synthesized)
        assertNotEquals(session.playingMessageId, "a")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun toggle(messageId: String, text: String = "One. Two. Three.") {
        session.toggle(messageId, text, scope) { errors += it }
    }

    /** Toggles [messageId] and waits until it has played to the end (the speaker must auto-complete). */
    private fun playThrough(messageId: String, text: String = "One. Two. Three.") {
        val playsBefore = device.plays.size
        toggle(messageId, text)
        await { device.plays.size > playsBefore && session.playingMessageId == null && session.loadingMessageId == null }
    }

    private fun awaitPlays(count: Int) = await { device.plays.size >= count }

    private fun await(timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "timed out waiting for a state change" }
            Thread.sleep(5)
        }
    }
}
