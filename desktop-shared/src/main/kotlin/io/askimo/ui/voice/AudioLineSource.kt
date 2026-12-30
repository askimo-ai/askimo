/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

/** Where [AudioRecorder] gets its microphone line from, so a test can stand in for the sound card. */
internal interface AudioLineSource {
    /** Whether a [TargetDataLine] can capture audio in [format]. */
    fun isSupported(format: AudioFormat): Boolean

    /** A line for [format] that is not yet open. */
    @Throws(LineUnavailableException::class)
    fun newLine(format: AudioFormat): TargetDataLine
}

/** The system's default microphone, through [AudioSystem]. */
internal object SystemAudioLineSource : AudioLineSource {
    override fun isSupported(format: AudioFormat): Boolean = AudioSystem.isLineSupported(infoFor(format))

    override fun newLine(format: AudioFormat): TargetDataLine = AudioSystem.getLine(infoFor(format)) as TargetDataLine

    private fun infoFor(format: AudioFormat) = DataLine.Info(TargetDataLine::class.java, format)
}
