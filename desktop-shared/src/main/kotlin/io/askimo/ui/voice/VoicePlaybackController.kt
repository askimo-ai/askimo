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
import io.askimo.ui.voice.AudioPlaybackException
import io.askimo.ui.voice.AudioPlayer
import io.askimo.ui.voice.TextToSpeechService
import io.askimo.ui.voice.VoiceAudioFormat
import io.askimo.ui.voice.VoiceServiceException
import io.askimo.ui.voice.VoiceServiceRegistry
import io.askimo.ui.voice.chunkText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ensures only one AI message's 🔊 playback is active at a time. Backed by a shared
 * [AudioPlayer] and Compose state so every `aiMessageBubble` reflects whichever message is
 * currently synthesizing/playing.
 */
object VoicePlaybackController {
    private val player = AudioPlayer()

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
     * ([VoiceConfig.ttsCacheMaxMessages]) and total bytes ([VoiceConfig.ttsCacheMaxBytes]);
     * oldest entry evicted first once either cap is exceeded.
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
        player.stop()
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
        if (playingMessageId == messageId || loadingMessageId == messageId) {
            stopAll()
            return
        }
        stopAll()
        val cached = synchronized(this) { ttsCache[messageId] }
        if (cached != null) {
            loadingMessageId = messageId
            playbackJob = scope.launch {
                val thisJob = coroutineContext[Job]
                try {
                    val ttsService = withContext(Dispatchers.IO) { VoiceServiceRegistry.textToSpeech(AppConfig.voice) }
                    playCachedChunks(messageId, cached, ttsService.outputFormat)
                } catch (e: VoiceServiceException) {
                    if (loadingMessageId == messageId || playingMessageId == messageId) {
                        loadingMessageId = null
                        playingMessageId = null
                        onError(e.message ?: "Voice playback failed")
                    }
                } catch (e: AudioPlaybackException) {
                    if (playingMessageId == messageId) {
                        loadingMessageId = null
                        playingMessageId = null
                        onError(e.message ?: "Voice playback failed")
                    }
                } finally {
                    if (playbackJob === thisJob) playbackJob = null
                }
            }
            return
        }
        loadingMessageId = messageId
        playbackJob = scope.launch {
            val thisJob = coroutineContext[Job]
            try {
                val ttsService = withContext(Dispatchers.IO) { VoiceServiceRegistry.textToSpeech(AppConfig.voice) }
                val chunks = ttsService.chunkText(text)
                val synthesizedChunks = synthesizeAndPlayChunks(messageId, chunks, ttsService)

                if (synthesizedChunks != null) {
                    cacheChunks(messageId, synthesizedChunks)

                    Snapshot.withMutableSnapshot {
                        if (playingMessageId == messageId) playingMessageId = null
                    }
                }
            } catch (e: VoiceServiceException) {
                if (loadingMessageId == messageId || playingMessageId == messageId) {
                    loadingMessageId = null
                    playingMessageId = null
                    onError(e.message ?: "Voice playback failed")
                }
            } catch (e: AudioPlaybackException) {
                if (playingMessageId == messageId) {
                    loadingMessageId = null
                    playingMessageId = null
                    onError(e.message ?: "Voice playback failed")
                }
            } finally {
                // Clear once this run ends so `playbackJob` doesn't linger. Guarded by identity
                // since a cancelled job's `finally` can run after a newer toggle() replaced it.
                if (playbackJob === thisJob) playbackJob = null
            }
        }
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

            if (index == 0) {
                // A newer toggle may have superseded this request while we were synthesizing.
                if (loadingMessageId != messageId) return null
                loadingMessageId = null
                playingMessageId = messageId
            } else if (playingMessageId != messageId) {
                return null
            }

            val chunkDone = CompletableDeferred<Unit>()
            player.play(audioBytes, ttsService.outputFormat) { chunkDone.complete(Unit) }
            chunkDone.await()
        }
        return synthesizedChunks
    }

    /** Plays previously-cached [chunks] back-to-back for [messageId], skipping TTS synthesis. */
    private suspend fun playCachedChunks(messageId: String, chunks: List<ByteArray>, format: VoiceAudioFormat) {
        chunks.forEachIndexed { index, audioBytes ->
            if (index == 0) {
                if (loadingMessageId != messageId) return
                loadingMessageId = null
                playingMessageId = messageId
            } else if (playingMessageId != messageId) {
                return
            }
            val chunkDone = CompletableDeferred<Unit>()
            player.play(audioBytes, format) { chunkDone.complete(Unit) }
            chunkDone.await()
        }
        Snapshot.withMutableSnapshot {
            if (playingMessageId == messageId) playingMessageId = null
        }
    }
}
