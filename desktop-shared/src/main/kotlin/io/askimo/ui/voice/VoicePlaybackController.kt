/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import io.askimo.core.config.AppConfig
import kotlinx.coroutines.CoroutineScope

/**
 * The app-wide 🔊 playback controller: one shared [AudioPlayer] and Compose state so every
 * `aiMessageBubble` reflects whichever message is currently synthesizing/playing, and only one
 * message plays at a time. The behavior lives in [VoicePlaybackSession].
 */
object VoicePlaybackController {
    private val session = VoicePlaybackSession(
        device = AudioPlayerDevice(AudioPlayer()),
        resolveTextToSpeech = { VoiceServiceRegistry.textToSpeech(AppConfig.voice) },
    )

    /** ID of the message awaiting TTS synthesis, or null. */
    val loadingMessageId: String? get() = session.loadingMessageId

    /** ID of the message currently playing audio, or null. */
    val playingMessageId: String? get() = session.playingMessageId

    /** Removes [messageId]'s cached audio — call when its content changes (edit). */
    fun invalidate(messageId: String) {
        session.invalidate(messageId)
    }

    /** Stops whatever is currently playing/loading, regardless of message. */
    fun stopAll() {
        session.stopAll()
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
     * If [messageId]'s audio is already cached, playback starts immediately from the cached
     * bytes — no TTS API call is made.
     */
    fun toggle(messageId: String, text: String, scope: CoroutineScope, onError: (String) -> Unit) {
        session.toggle(messageId, text, scope, onError)
    }
}

private class AudioPlayerDevice(private val player: AudioPlayer) : PlaybackDevice {
    override fun play(audio: ByteArray, format: VoiceAudioFormat, onComplete: () -> Unit) = player.play(audio, format, onComplete)

    override fun stop() = player.stop()
}
