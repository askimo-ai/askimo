/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.askimo.core.config.AppConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The speaker [VoicePlaybackSession] plays synthesized audio through — [AudioPlayer] in the app. */
internal interface PlaybackDevice {
    /** Starts playing [audio]; [onComplete] runs on natural completion (not on [stop]). */
    fun play(audio: ByteArray, format: VoiceAudioFormat, onComplete: () -> Unit)

    fun stop()
}

/**
 * Ensures only one AI message's 🔊 playback is active at a time. Backed by a [PlaybackDevice]
 * and Compose state so every `aiMessageBubble` reflects whichever message is currently
 * synthesizing/playing. The app uses one shared instance, [VoicePlaybackController].
 *
 * [resolveTextToSpeech] picks the TTS service for the current settings; it runs on
 * [Dispatchers.IO] since building a service may touch disk or the network.
 */
internal class VoicePlaybackSession(
    private val device: PlaybackDevice,
    private val resolveTextToSpeech: () -> TextToSpeechService,
) {
    /** Coroutine currently synthesizing/playing, if any — cancelled by [stopAll]. */
    private var playbackJob: Job? = null

    /** ID of the message awaiting TTS synthesis, or null. */
    var loadingMessageId by mutableStateOf<String?>(null)
        private set

    /** ID of the message currently playing audio, or null. */
    var playingMessageId by mutableStateOf<String?>(null)
        private set

    /**
     * In-memory cache of synthesized audio chunks by message id, so replaying a recent response
     * skips a fresh TTS call. App-lifetime only (never persisted). Capped by entry count
     * ([io.askimo.core.config.VoiceConfig.ttsCacheMaxMessages]) and total bytes
     * ([io.askimo.core.config.VoiceConfig.ttsCacheMaxBytes]); oldest entry evicted first once
     * either cap is exceeded.
     */
    private val ttsCache = LinkedHashMap<String, List<ByteArray>>()

    private fun cacheTotalBytes(): Long = ttsCache.values.sumOf { chunks -> chunks.sumOf { chunk -> chunk.size.toLong() } }

    /** Removes [messageId]'s cached audio — call when its content changes (edit). */
    @Synchronized
    fun invalidate(messageId: String) {
        ttsCache.remove(messageId)
    }

    @Synchronized
    private fun cacheChunks(messageId: String, chunks: List<ByteArray>) {
        ttsCache.remove(messageId) // re-insert at the end (most-recent) if already present
        ttsCache[messageId] = chunks
        val maxMessages = AppConfig.voice.ttsCacheMaxMessages
        val maxBytes = AppConfig.voice.ttsCacheMaxBytes

        // Track running total incrementally rather than re-summing on every loop iteration.
        var totalBytes = cacheTotalBytes()
        val iterator = ttsCache.entries.iterator()
        while (iterator.hasNext() && (ttsCache.size > maxMessages || totalBytes > maxBytes)) {
            val evicted = iterator.next()
            totalBytes -= evicted.value.sumOf { chunk -> chunk.size.toLong() }
            iterator.remove()
        }
    }

    /** Stops whatever is currently playing/loading, regardless of message. */
    fun stopAll() {
        device.stop()
        playbackJob?.cancel()
        playbackJob = null
        loadingMessageId = null
        playingMessageId = null
    }

    /**
     * Toggles playback for [messageId]: stops it if already playing/loading, otherwise stops
     * any other message's playback first and starts synthesizing+playing [text] via the
     * configured [io.askimo.core.config.VoiceConfig.ttsProvider].
     *
     * [text] is split via [io.askimo.ui.voice.chunkText] into pieces per the resolved TTS
     * provider's own [io.askimo.ui.voice.TextToSpeechService.chunkMode] (packed-by-chars for
     * network providers, one-sentence-per-chunk for local-subprocess ones); each chunk is
     * synthesized and played back-to-back.
     *
     * If [messageId]'s audio is already cached (see [ttsCache]), playback starts immediately
     * from the cached bytes — no TTS API call is made.
     */
    fun toggle(messageId: String, text: String, scope: CoroutineScope, onError: (String) -> Unit) {
        val wasActive = playingMessageId == messageId || loadingMessageId == messageId
        stopAll()
        if (wasActive) return

        val cached = synchronized(this) { ttsCache[messageId] }
        loadingMessageId = messageId
        playbackJob = scope.launch {
            val thisJob = coroutineContext[Job]
            try {
                val ttsService = withContext(Dispatchers.IO) { resolveTextToSpeech() }
                if (cached != null) {
                    playCachedChunks(messageId, cached, ttsService.outputFormat)
                } else {
                    synthesizeAndCache(messageId, text, ttsService)
                }
            } catch (e: VoiceServiceException) {
                failPlayback(messageId, e, includeLoading = true, onError)
            } catch (e: AudioPlaybackException) {
                failPlayback(messageId, e, includeLoading = false, onError)
            } finally {
                // Clear once this run ends so `playbackJob` doesn't linger. Guarded by identity
                // since a cancelled job's `finally` can run after a newer toggle() replaced it.
                if (playbackJob === thisJob) playbackJob = null
            }
        }
    }

    /**
     * Clears the playing/loading state and reports [error] — but only while [messageId] is still
     * the active message, so a run that a newer toggle already replaced stays silent.
     * [includeLoading] counts a message still awaiting synthesis as active.
     */
    private fun failPlayback(messageId: String, error: Exception, includeLoading: Boolean, onError: (String) -> Unit) {
        val isActive = playingMessageId == messageId || (includeLoading && loadingMessageId == messageId)
        if (!isActive) return
        loadingMessageId = null
        playingMessageId = null
        onError(error.message ?: "Voice playback failed")
    }

    /** Synthesizes and plays [text] for [messageId], then caches the audio once it played to the end. */
    private suspend fun synthesizeAndCache(messageId: String, text: String, ttsService: TextToSpeechService) {
        val synthesizedChunks = synthesizeAndPlayChunks(messageId, ttsService.chunkText(text), ttsService) ?: return
        cacheChunks(messageId, synthesizedChunks)
        finishPlayback(messageId)
    }

    /**
     * Synthesizes and plays [chunks] back-to-back for [messageId]. Returns the synthesized audio,
     * or null if a newer toggle superseded this request before playback finished.
     */
    private suspend fun synthesizeAndPlayChunks(
        messageId: String,
        chunks: List<String>,
        ttsService: TextToSpeechService,
    ): List<ByteArray>? {
        val synthesizedChunks = mutableListOf<ByteArray>()

        for ((index, chunk) in chunks.withIndex()) {
            val audioBytes = withContext(Dispatchers.IO) { ttsService.synthesize(chunk) }
            synthesizedChunks += audioBytes

            if (!claimPlayback(messageId, index)) return null
            playChunk(audioBytes, ttsService.outputFormat)
        }
        return synthesizedChunks
    }

    /** Plays previously-cached [chunks] back-to-back for [messageId], skipping TTS synthesis. */
    private suspend fun playCachedChunks(messageId: String, chunks: List<ByteArray>, format: VoiceAudioFormat) {
        for ((index, audioBytes) in chunks.withIndex()) {
            if (!claimPlayback(messageId, index)) return
            playChunk(audioBytes, format)
        }
        finishPlayback(messageId)
    }

    /**
     * Whether [messageId] may play its chunk number [index]: the first chunk moves it from
     * loading to playing, and a later toggle that superseded it in the meantime makes this false.
     */
    private fun claimPlayback(messageId: String, index: Int): Boolean {
        if (index > 0) return playingMessageId == messageId
        if (loadingMessageId != messageId) return false
        loadingMessageId = null
        playingMessageId = messageId
        return true
    }

    /** Plays one chunk and suspends until it has finished. */
    private suspend fun playChunk(audioBytes: ByteArray, format: VoiceAudioFormat) {
        val chunkDone = CompletableDeferred<Unit>()
        device.play(audioBytes, format) { chunkDone.complete(Unit) }
        chunkDone.await()
    }

    private fun finishPlayback(messageId: String) {
        Snapshot.withMutableSnapshot {
            if (playingMessageId == messageId) playingMessageId = null
        }
    }
}
