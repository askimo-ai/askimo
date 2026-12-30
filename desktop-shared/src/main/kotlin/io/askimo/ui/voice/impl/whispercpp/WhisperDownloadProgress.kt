/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice.impl.whispercpp

internal const val BYTES_PER_MB = 1024L * 1024L

/**
 * What the Whisper model download row shows: the bar [fraction] (0..1), the whole [percent], and
 * the downloaded and total sizes in MB.
 */
internal data class WhisperDownloadProgress(
    val fraction: Float,
    val percent: Int,
    val downloadedMb: Long,
    val totalMb: Long,
)

/**
 * Progress of [tier]'s download. When the server reported no [totalBytes] (zero or negative) the bar
 * stays empty and the total falls back to the tier's approximate size.
 */
internal fun whisperDownloadProgressOf(
    tier: WhisperModelCatalog,
    downloadedBytes: Long,
    totalBytes: Long,
): WhisperDownloadProgress {
    val hasTotal = totalBytes > 0
    val fraction = if (hasTotal) downloadedBytes.toFloat() / totalBytes.toFloat() else 0f
    return WhisperDownloadProgress(
        fraction = fraction,
        percent = (fraction * 100).toInt(),
        downloadedMb = downloadedBytes / BYTES_PER_MB,
        totalMb = (if (hasTotal) totalBytes else tier.approxSizeBytes) / BYTES_PER_MB,
    )
}
