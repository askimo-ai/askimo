/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * A speaker the test controls: each [play] is recorded and its completion callback is held until
 * [completeCurrent] (or runs at once when [autoComplete] is set), like a real clip finishing.
 * [stop] drops the pending callback, as the real player does.
 */
internal class FakePlaybackDevice : PlaybackDevice {
    class Played(val audio: ByteArray, val format: VoiceAudioFormat, val thread: String)

    val plays = CopyOnWriteArrayList<Played>()
    private val stops = AtomicInteger()

    @Volatile private var pending: (() -> Unit)? = null

    @Volatile var autoComplete = false

    /** Returns the exception [play] throws for the zero-based play attempt, or null to play it. */
    @Volatile var failure: (Int) -> Exception? = { null }

    private val attempts = AtomicInteger()

    val stopCalls: Int get() = stops.get()

    override fun play(audio: ByteArray, format: VoiceAudioFormat, onComplete: () -> Unit) {
        failure(attempts.getAndIncrement())?.let { throw it }
        plays += Played(audio, format, Thread.currentThread().name)
        if (autoComplete) onComplete() else pending = onComplete
    }

    override fun stop() {
        stops.incrementAndGet()
        pending = null
    }

    /** Finishes the clip that is playing, as if it reached its end. */
    fun completeCurrent() {
        val callback = pending
        pending = null
        callback?.invoke()
    }
}

/** A TTS service whose output is `audio:<text>` and whose calls the test can hold or fail. */
internal class FakeTextToSpeech(
    override val outputFormat: VoiceAudioFormat = VoiceAudioFormat.MP3,
    override var chunkMode: TtsChunkMode = TtsChunkMode.PerSentence(),
) : TextToSpeechService {
    val synthesized = CopyOnWriteArrayList<String>()
    val synthesisThreads = CopyOnWriteArrayList<String>()

    /** While set and incomplete, [synthesize] waits after recording the call. */
    @Volatile var gate: CompletableDeferred<Unit>? = null

    /** Returns the exception [synthesize] throws for [text], or null to succeed. */
    @Volatile var failure: (String) -> Exception? = { null }

    override suspend fun synthesize(text: String): ByteArray {
        synthesized += text
        synthesisThreads += Thread.currentThread().name
        gate?.await()
        failure(text)?.let { throw it }
        return audioFor(text)
    }

    companion object {
        fun audioFor(text: String): ByteArray = "audio:$text".toByteArray()
    }
}
