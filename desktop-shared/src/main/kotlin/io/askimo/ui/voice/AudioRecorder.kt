/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import io.askimo.core.logging.logger
import io.askimo.core.util.PcmAudioEncoder
import java.io.BufferedOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

/**
 * Thrown when the microphone cannot be opened — typically because the OS denied audio
 * permission (macOS TCC prompt declined/never granted) or no input device is available.
 * Callers should catch this and surface a user-facing message (e.g. via `AppErrorEvent`)
 * rather than a raw stack trace.
 */
class MicrophoneUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Captures microphone audio using [javax.sound.sampled] — no extra native dependencies needed.
 * Records 16kHz mono 16-bit PCM, which is natively accepted by Whisper-family STT APIs.
 *
 * Captured PCM is streamed to a temporary file as it arrives rather than buffered in memory,
 * so memory use stays flat (a few KB — just the read chunk) regardless of recording length.
 * [stop] streams that file straight into the WAV encoder (via [PcmAudioEncoder], which holds
 * the pure/hardware-free RMS + WAV-encoding logic so it can be unit-tested from `:cli` without
 * an audio device) — the recording is never fully materialized as a single in-memory byte
 * array — and deletes the temp file once done.
 *
 * Usage:
 * ```
 * val recorder = AudioRecorder()
 * recorder.start()          // begins capturing on a background thread
 * ...
 * val wavBytes = recorder.stop()   // returns a complete WAV file's bytes
 * // or recorder.cancel() to discard without producing output
 * ```
 *
 * Not thread-safe for concurrent start/stop calls from multiple threads — intended to be driven
 * from a single UI-owned coroutine/state machine (see the 🎤 button in `ChatInputField.kt`).
 */
class AudioRecorder {
    private val log = logger<AudioRecorder>()

    companion object {
        private const val SAMPLE_RATE = 16_000f
        private const val SAMPLE_SIZE_BITS = 16
        private const val CHANNELS = 1
        private const val SIGNED = true
        private const val BIG_ENDIAN = false
        private const val READ_BUFFER_SIZE = 4096

        /** RMS level (same scale as the onLevel callback) below which a chunk counts as "silence". */
        private const val DEFAULT_SILENCE_THRESHOLD = 0.02f
    }

    private val format = AudioFormat(SAMPLE_RATE, SAMPLE_SIZE_BITS, CHANNELS, SIGNED, BIG_ENDIAN)

    @Volatile private var line: TargetDataLine? = null
    private var captureThread: Thread? = null

    // Captured PCM is streamed straight to a temp file instead of an in-memory buffer, so
    // memory use stays flat (a few KB for the read chunk) no matter how long the user records
    // for. `writeLock` guards `pcmFile`/`fileOut` since they're written from the capture thread
    // and read/closed from whichever thread calls stop()/cancel().
    private val writeLock = Any()
    private var pcmFile: Path? = null
    private var fileOut: BufferedOutputStream? = null

    /** True while actively capturing audio. */
    val isRecording: Boolean get() = line?.isOpen == true

    /**
     * Opens the microphone and begins capturing on a background thread, streaming raw PCM
     * bytes to a temporary file as they arrive (see [pcmFile]) rather than an in-memory buffer.
     *
     * @param onLevel Optional callback invoked on the capture thread after each chunk is read,
     *   with the chunk's normalized RMS amplitude in `0f..1f` (0 = silence, 1 = full-scale).
     *   Intended to drive a live "recording" UI indicator (e.g. a waveform/level meter) — this
     *   is a lightweight, high-frequency signal, not audio data, so callers can safely mutate
     *   Compose state directly from it (see the 🎤 button in `ChatInputField.kt`).
     * @param onSilenceTimeout Optional callback invoked **once**, from the capture thread, the
     *   first time the mic has been continuously below [silenceThreshold] for
     *   [silenceDurationMs] *after* at least one chunk of actual speech was detected. Intended
     *   to drive an auto-stop (see [io.askimo.ui.voice.VoiceRecordingController]) so the user
     *   doesn't have to manually click/shortcut to stop — mirrors Siri/Alexa-style "speak, then
     *   it just knows you're done." Callers must hop to their own dispatcher/scope before
     *   touching UI state, since this fires on the capture thread, not the caller's thread.
     * @param onPcmChunk Optional callback invoked on the capture thread after each chunk is
     *   read, with that chunk decoded to normalized `[-1f, 1f]` mono float32 PCM (16kHz, same
     *   decode as [PcmAudioEncoder.decodeToFloatMono]). Intended to feed a live transcription
     *   stream (see [io.askimo.ui.voice.StreamingSpeechToTextService]) as audio arrives, rather
     *   than waiting for [stop] to produce the full WAV — unlike [onLevel], this does allocate
     *   (one `FloatArray` per chunk), so it's only decoded/invoked when a non-null callback is
     *   actually provided.
     * @param silenceThreshold RMS level (same units as [onLevel]'s `0f..1f`) below which a chunk
     *   counts as silence. Tune against [onLevel]'s real-world values — typical room noise floor
     *   vs. speech varies a lot by mic/gain.
     * @param silenceDurationMs How long the signal must stay below [silenceThreshold],
     *   continuously, before [onSilenceTimeout] fires. Ignored when [onSilenceTimeout] is null.
     * @throws MicrophoneUnavailableException if no input device is available, the OS denies
     *   access, or a temporary file for the capture buffer cannot be created.
     */
    fun start(
        onLevel: ((Float) -> Unit)? = null,
        onSilenceTimeout: (() -> Unit)? = null,
        onPcmChunk: ((FloatArray) -> Unit)? = null,
        silenceThreshold: Float = DEFAULT_SILENCE_THRESHOLD,
        silenceDurationMs: Long = 1_500L,
    ) {
        check(!isRecording) { "AudioRecorder is already recording" }

        val info = DataLine.Info(TargetDataLine::class.java, format)
        if (!AudioSystem.isLineSupported(info)) {
            throw MicrophoneUnavailableException("No microphone input line supports the required audio format")
        }

        val targetLine = try {
            (AudioSystem.getLine(info) as TargetDataLine).also { dataLine ->
                dataLine.open(format)
                dataLine.start()
            }
        } catch (e: LineUnavailableException) {
            throw MicrophoneUnavailableException(
                "Could not open the microphone. Check system permissions for Askimo under " +
                    "Privacy & Security > Microphone. (${e.message ?: e.javaClass.simpleName})",
                e,
            )
        } catch (e: SecurityException) {
            throw MicrophoneUnavailableException("Microphone access was denied by the operating system.", e)
        }

        val tempFile = try {
            Files.createTempFile("askimo-audio-", ".pcm").also { it.toFile().deleteOnExit() }
        } catch (e: Exception) {
            targetLine.close()
            throw MicrophoneUnavailableException(
                "Could not allocate temporary storage for the recording. (${e.message ?: e.javaClass.simpleName})",
                e,
            )
        }

        synchronized(writeLock) {
            pcmFile = tempFile
            fileOut = BufferedOutputStream(Files.newOutputStream(tempFile))
        }

        line = targetLine
        captureThread = Thread({
            val readBuffer = ByteArray(READ_BUFFER_SIZE)
            // Local to the capture thread only — no synchronization needed.
            var wasSpeechDetected = false
            // Accumulated *audio* duration (ms) continuously below silenceThreshold, derived
            // purely from sample counts at the known SAMPLE_RATE — deliberately NOT wall-clock
            // time (System.currentTimeMillis()). A wall-clock timer is vulnerable to this
            // thread's own scheduling jitter: e.g. when live transcription (see onPcmChunk /
            // StreamingSpeechToTextService) is busy re-running whisper_full on a background
            // thread, CPU contention can delay this capture thread between reads, which would
            // inflate a wall-clock timer even though the user never actually stopped talking —
            // firing onSilenceTimeout mid-sentence. Tracking elapsed audio instead of elapsed
            // wall-clock time makes the threshold immune to that class of scheduling jitter.
            var accumulatedSilenceMs = 0.0
            var hasSilenceTimeoutFired = false
            val msPerSample = 1000.0 / SAMPLE_RATE
            try {
                while (targetLine.isOpen) {
                    val bytesRead = targetLine.read(readBuffer, 0, readBuffer.size)
                    if (bytesRead > 0) {
                        synchronized(writeLock) {
                            try {
                                fileOut?.write(readBuffer, 0, bytesRead)
                            } catch (e: Exception) {
                                log.warn("Failed writing captured audio to temp file", e)
                            }
                        }
                        val level = PcmAudioEncoder.computeRmsLevel(readBuffer, bytesRead)
                        onLevel?.invoke(level)
                        onPcmChunk?.invoke(PcmAudioEncoder.decodeToFloatMono(readBuffer, bytesRead))

                        if (onSilenceTimeout != null && !hasSilenceTimeoutFired) {
                            if (level >= silenceThreshold) {
                                wasSpeechDetected = true
                                accumulatedSilenceMs = 0.0
                            } else if (wasSpeechDetected) {
                                // 16-bit samples -> 2 bytes/sample; this chunk's audio duration.
                                val chunkSampleCount = bytesRead / 2
                                accumulatedSilenceMs += chunkSampleCount * msPerSample
                                if (accumulatedSilenceMs >= silenceDurationMs) {
                                    hasSilenceTimeoutFired = true
                                    onSilenceTimeout()
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                log.debug("Audio capture thread stopped", e)
            }
        }, "askimo-audio-recorder").apply {
            isDaemon = true
            // Highest priority — this thread must never be starved of CPU by background work
            // (e.g. live-transcription's periodic whisper_full inference passes), since any
            // delay here risks dropping/batching audio input at the OS level.
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    /**
     * Stops recording and returns the captured audio encoded as a complete WAV file.
     * Safe to call even if [start] was never called (returns an empty WAV).
     *
     * The temp file written during capture is streamed directly into the WAV encoder (never
     * fully loaded into a byte array) and deleted once encoding completes.
     */
    fun stop(): ByteArray {
        val targetLine = line
        if (targetLine == null) {
            synchronized(writeLock) { pcmFile }?.let(::cleanupTempFile)
            return PcmAudioEncoder.encodeFileAsWav(format, null, 0L)
        }
        targetLine.stop()
        targetLine.close()
        line = null
        captureThread?.join(2_000)
        captureThread = null

        val file = closeAndTakeTempFile()
        return try {
            val frameCount = file?.let { runCatching { Files.size(it) }.getOrDefault(0L) / format.frameSize } ?: 0L
            PcmAudioEncoder.encodeFileAsWav(format, file, frameCount)
        } finally {
            file?.let(::cleanupTempFile)
        }
    }

    /** Stops recording and discards the captured audio without producing output. */
    fun cancel() {
        line?.let { dataLine ->
            dataLine.stop()
            dataLine.close()
        }
        line = null
        captureThread?.join(2_000)
        captureThread = null

        val file = closeAndTakeTempFile()
        file?.let(::cleanupTempFile)
    }

    /** Flushes/closes the current temp-file output stream (if any) and returns its path. */
    private fun closeAndTakeTempFile(): Path? = synchronized(writeLock) {
        try {
            fileOut?.flush()
            fileOut?.close()
        } catch (e: Exception) {
            log.debug("Failed closing temp audio file stream", e)
        }
        fileOut = null
        val file = pcmFile
        pcmFile = null
        file
    }

    /** Deletes [file] if present, ignoring failures. */
    private fun cleanupTempFile(file: Path) {
        try {
            Files.deleteIfExists(file)
        } catch (e: Exception) {
            log.debug("Failed to delete temp audio file {}", file, e)
        }
    }
}
