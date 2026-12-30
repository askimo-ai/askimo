/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice.impl.whispercpp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.config.AppConfig
import io.askimo.core.config.VoiceConfig
import io.askimo.core.config.VoiceProvider
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.clickableCard

/**
 * Model-tier picker + explicit "Download" button for [VoiceProvider.LOCAL_WHISPER_FFM] — the
 * download runs only when the user clicks it, never lazily on first transcription.
 *
 * The download itself is delegated to [WhisperModelDownloadManager], which runs in an app-scoped
 * coroutine — so it keeps running, and its progress stays observable, even if this composable's
 * caller (Settings > Voice, or `io.askimo.ui.voice.voiceModelRequiredDialog`) leaves composition
 * and remounts later. Completion/failure is also posted to [io.askimo.core.event.EventBus] so
 * the notification bell reflects it regardless of which screen the user is on.
 *
 * Shared (not `private`) so both call sites reuse the same download UI/logic.
 *
 * [modelPath] is the currently persisted [VoiceConfig.localWhisperModelPath]; [onModelPathChange]
 * is called with the downloaded file's path once a download completes (or "" after a delete) so
 * the caller can keep its own cached copy in sync.
 */
@Composable
fun whisperModelDownloadSection(
    modelPath: String,
    onModelPathChange: (String) -> Unit,
) {
    // State lives in WhisperModelDownloadManager (app-scoped), not here — so the download keeps
    // running (and this screen picks its progress back up) even if the user navigates away.
    val downloadState by WhisperModelDownloadManager.state.collectAsState()

    // Prefer the manager's active tier over the persisted path — otherwise a recreated composable
    // mid-download would select the stale tier, breaking the progress/error gating below and
    // leaving a dead Download button.
    var selectedTier by remember { mutableStateOf(initialWhisperTier(downloadState, modelPath)) }
    val selectedTierState = downloadState?.takeIf { it.tier == selectedTier }
    val isDownloading = selectedTierState?.isActive == true

    var localModelPath by remember(modelPath) { mutableStateOf(modelPath) }
    val isDownloaded = isWhisperModelDownloaded(selectedTier, localModelPath)

    syncModelPathOnCompletion(downloadState) { freshPath ->
        localModelPath = freshPath
        onModelPathChange(freshPath)
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(text = stringResource("settings.voice.whisper_model.title"), style = AppTextStyles.fieldLabel)

        whisperTierPicker(selectedTier = selectedTier, enabled = !isDownloading) { tier ->
            selectedTier = tier
            WhisperModelDownloadManager.clearError()
        }

        when {
            selectedTierState?.isActive == true -> whisperDownloadingRow(
                progress = whisperDownloadProgressOf(selectedTier, selectedTierState.downloadedBytes, selectedTierState.totalBytes),
                onCancel = { WhisperModelDownloadManager.cancelDownload() },
            )

            isDownloaded -> whisperDownloadedRow(
                onDelete = {
                    WhisperModelDownloader.delete(selectedTier)
                    localModelPath = ""
                    onModelPathChange("")
                },
            )

            else -> whisperNotDownloadedColumn(
                error = selectedTierState?.error,
                onDownload = {
                    WhisperModelDownloadManager.startDownload(
                        tier = selectedTier,
                        baseUrl = AppConfig.rawVoice.whisperModelBaseUrl,
                    )
                },
            )
        }
    }
}

/** The tier to select when the section appears: the one downloading now, else the saved one, else Balanced. */
internal fun initialWhisperTier(
    downloadState: WhisperModelDownloadManager.DownloadState?,
    modelPath: String,
): WhisperModelCatalog = downloadState?.takeIf { it.isActive }?.tier
    ?: WhisperModelCatalog.entries.find { WhisperModelDownloader.modelPath(it).toString() == modelPath }
    ?: WhisperModelCatalog.BALANCED

/** Whether [tier]'s model is on disk and is the file that [localModelPath] points to. */
internal fun isWhisperModelDownloaded(tier: WhisperModelCatalog, localModelPath: String): Boolean = localModelPath.isNotBlank() &&
    WhisperModelDownloader.isDownloaded(tier) &&
    WhisperModelDownloader.modelPath(tier).toString() == localModelPath

/**
 * Calls [onCompleted] with the freshly saved model path once a download ends.
 *
 * Syncs off [downloadState] (a StateFlow, always latest) rather than the one-shot
 * WhisperModelDownloadFileReadyEvent, whose replay=0 could miss a completion emitted while this
 * screen wasn't mounted. Detects success as an active→null transition (failure instead leaves
 * state non-null with .error set) and re-reads the fresh path from AppConfig.
 */
@Composable
private fun syncModelPathOnCompletion(
    downloadState: WhisperModelDownloadManager.DownloadState?,
    onCompleted: (freshPath: String) -> Unit,
) {
    var lastActiveTier by remember { mutableStateOf<WhisperModelCatalog?>(null) }
    LaunchedEffect(downloadState) {
        val state = downloadState
        when {
            state?.isActive == true -> lastActiveTier = state.tier

            state == null && lastActiveTier != null -> {
                onCompleted(AppConfig.rawVoice.localWhisperModelPath)
                lastActiveTier = null
            }

            else -> lastActiveTier = null
        }
    }
}

/** One card per model tier; taps are ignored while [enabled] is false. */
@Composable
internal fun whisperTierPicker(
    selectedTier: WhisperModelCatalog,
    enabled: Boolean,
    onSelect: (WhisperModelCatalog) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        WhisperModelCatalog.entries.forEach { tier ->
            whisperTierCard(
                tier = tier,
                isSelected = tier == selectedTier,
                modifier = Modifier.weight(1f),
                onClick = { if (enabled) onSelect(tier) },
            )
        }
    }
}

@Composable
private fun whisperTierCard(
    tier: WhisperModelCatalog,
    isSelected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.clickableCard(onClick = onClick),
        colors = AppColors.cardColors(
            if (isSelected) AppColors.Elevation.SELECTED else AppColors.Elevation.RAISED,
        ),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.small),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = stringResource(tier.labelKey), style = AppTextStyles.body)
            Text(
                text = "${tier.approxSizeBytes / BYTES_PER_MB} MB",
                style = AppTextStyles.caption,
                color = AppTextStyles.secondaryContent,
            )
        }
    }
}

@Composable
internal fun whisperDownloadingRow(progress: WhisperDownloadProgress, onCancel: () -> Unit) {
    LinearProgressIndicator(
        progress = { progress.fraction },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = LocalizationManager.getString(
                "settings.voice.whisper_model.downloading",
                progress.percent,
                progress.downloadedMb,
                progress.totalMb,
            ),
            style = AppTextStyles.caption,
        )
        // Lets the user abort an in-progress download — the downloader already
        // deletes the partial `.part` file on cancellation.
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Text(stringResource("action.cancel"), style = AppTextStyles.caption)
        }
    }
}

@Composable
internal fun whisperDownloadedRow(onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource("settings.voice.whisper_model.downloaded"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.primary,
        )
        OutlinedButton(
            onClick = onDelete,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(
                text = stringResource("settings.voice.whisper_model.delete"),
                modifier = Modifier.padding(start = Spacing.extraSmall),
            )
        }
    }
}

/** The hint, Download button and the last download [error], if any. */
@Composable
internal fun whisperNotDownloadedColumn(error: String?, onDownload: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Text(
            text = stringResource("settings.voice.whisper_model.not_downloaded"),
            style = AppTextStyles.caption,
            color = AppTextStyles.secondaryContent,
        )
        Button(
            onClick = onDownload,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Text(stringResource("settings.voice.whisper_model.download"))
        }
        error?.let { message ->
            Text(
                text = LocalizationManager.getString("settings.voice.whisper_model.download_failed", message),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
