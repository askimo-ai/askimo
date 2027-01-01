/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.runtime.snapshotFlow
import io.askimo.core.backup.BackupManager
import io.askimo.core.config.NotificationsConfig
import io.askimo.core.event.internal.ChatCompletedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.telemetry.TelemetryCollector
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.service.TelemetryExportService
import io.askimo.ui.session.SessionManager
import io.askimo.ui.shell.ErrorDialogState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.net.URI
import java.nio.file.Path
import java.nio.file.Paths
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val log = currentFileLogger()

private const val DEFAULT_REFRESH_RATE_HZ = 60
private const val ASKIMO_REPOSITORY_URL = "https://github.com/askimo-ai/askimo"

/**
 * Body of the OS notification for a completed chat response, or null when none should be shown
 * (notifications off, or the window is focused and the user only wants them while away).
 */
internal fun chatCompletionNotificationMessage(event: ChatCompletedEvent, notifications: NotificationsConfig, isWindowFocused: Boolean): String? {
    val shouldNotify = notifications.isEnabled &&
        !(notifications.shouldNotifyOnlyWhenUnfocused && isWindowFocused)
    if (!shouldNotify) return null
    val preview = event.preview
    return when {
        event.hasFailed -> "Response failed"
        notifications.isDetailsVisible && !preview.isNullOrBlank() -> preview
        else -> "Response ready"
    }
}

/** Parses a `language` or `language_REGION` setting; null lets the AI auto-detect the language. */
internal fun parseResponseLocale(localeString: String?): Locale? {
    if (localeString.isNullOrBlank()) return null
    val parts = localeString.split("_")
    return if (parts.size == 2) {
        Locale.Builder().setLanguage(parts[0]).setRegion(parts[1]).build()
    } else {
        Locale.Builder().setLanguage(parts[0]).build()
    }
}

/**
 * Whether to show the one-time VRR/G-Sync hint: Windows with hardware acceleration on, the hint
 * not yet dismissed, and a display above 60 Hz. The refresh rate is only read when needed.
 */
internal suspend fun shouldShowVrrHint(
    isWindows: Boolean,
    isHardwareAccelerationEnabled: () -> Boolean,
    isHintDismissed: () -> Boolean,
    readRefreshRate: suspend () -> Int = ::readDisplayRefreshRate,
): Boolean = isWindows &&
    isHardwareAccelerationEnabled() &&
    !isHintDismissed() &&
    readRefreshRate() > DEFAULT_REFRESH_RATE_HZ

private suspend fun readDisplayRefreshRate(): Int = withContext(Dispatchers.IO) {
    runCatching {
        GraphicsEnvironment
            .getLocalGraphicsEnvironment()
            .defaultScreenDevice
            .displayMode
            .refreshRate
    }.getOrDefault(DEFAULT_REFRESH_RATE_HZ)
}

/** Neutral or unhappy feedback without a comment is reported as "no_comment". */
internal fun effectiveFeedbackSentiment(sentiment: String, comment: String): String = if (sentiment in listOf("unhappy", "neutral") && comment.isBlank()) {
    "no_comment"
} else {
    sentiment
}

internal fun openAskimoRepository() {
    runCatching {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().browse(URI(ASKIMO_REPOSITORY_URL))
        }
    }.onFailure { log.error("Can not open the browser", it) }
}

private fun timestampForFileName(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))

/** Asks where to save a backup, writes it, and reports success or failure through [onResult]. */
internal fun exportAppBackup(scope: CoroutineScope, onResult: (ErrorDialogState) -> Unit) {
    scope.launch {
        try {
            val timestamp = withContext(Dispatchers.IO) { timestampForFileName() }
            val defaultFileName = "askimo_backup_$timestamp.zip"

            val backupFile = FileDialogUtils.pickSavePath(
                suggestedName = defaultFileName.substringBeforeLast('.'),
                extension = "zip",
                title = LocalizationManager.getString("backup.export.title"),
            )

            if (backupFile != null) {
                val savedFile = withContext(Dispatchers.IO) {
                    BackupManager.exportBackup(Paths.get(backupFile.absolutePath))
                }

                onResult(
                    ErrorDialogState(
                        isVisible = true,
                        title = LocalizationManager.getString("backup.export.success.title"),
                        message = LocalizationManager.getString("backup.export.success.message", savedFile.toString()),
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onResult(
                ErrorDialogState(
                    isVisible = true,
                    title = LocalizationManager.getString("backup.export.error.title"),
                    message = LocalizationManager.getString("backup.export.error.message", e.message ?: "Unknown error"),
                ),
            )
            log.error("Error exporting backup", e)
        }
    }
}

/** Asks for a backup file; [onPicked] receives it so the user can confirm before importing. */
internal fun pickAppBackupToImport(scope: CoroutineScope, onPicked: (Path) -> Unit, onError: (ErrorDialogState) -> Unit) {
    scope.launch {
        try {
            val selectedPath = FileDialogUtils.pickFilePath(
                title = LocalizationManager.getString("backup.import.title"),
                extensions = listOf("zip"),
            )
            selectedPath?.let { onPicked(Paths.get(it)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(
                ErrorDialogState(
                    isVisible = true,
                    title = LocalizationManager.getString("backup.import.error.title"),
                    message = LocalizationManager.getString("backup.import.error.message", e.message ?: "Unknown error"),
                ),
            )
            log.error("Error importing backup", e)
        }
    }
}

/** Restores [path], reports the outcome through [onResult], then always calls [onFinished]. */
internal suspend fun importAppBackup(path: Path, onResult: (ErrorDialogState) -> Unit, onFinished: () -> Unit) {
    try {
        withContext(Dispatchers.IO) {
            BackupManager.importBackup(path)
        }

        onResult(
            ErrorDialogState(
                isVisible = true,
                title = LocalizationManager.getString("backup.import.success.title"),
                message = LocalizationManager.getString("backup.import.success.message"),
            ),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onResult(
            ErrorDialogState(
                isVisible = true,
                title = LocalizationManager.getString("backup.import.error.title"),
                message = LocalizationManager.getString("backup.import.error.message", e.message ?: "Unknown error"),
            ),
        )
        log.error("Error importing backup.", e)
    } finally {
        onFinished()
    }
}

/** Asks where to save the telemetry archive and reports export failures through [onError]. */
internal fun exportTelemetry(scope: CoroutineScope, telemetry: TelemetryCollector, onError: (ErrorDialogState) -> Unit) {
    scope.launch {
        val timestamp = withContext(Dispatchers.IO) { timestampForFileName() }
        val targetFile = FileDialogUtils.pickSavePath(
            suggestedName = "telemetry_$timestamp",
            extension = "zip",
            title = LocalizationManager.getString("telemetry.export.dialog.title"),
        )

        val result = targetFile?.let { TelemetryExportService.export(telemetry, it) }
        if (result?.isFailure == true) {
            onError(
                ErrorDialogState(
                    isVisible = true,
                    title = LocalizationManager.getString("telemetry.export.error.title"),
                    message = LocalizationManager.getString(
                        "telemetry.export.error.message",
                        result.exceptionOrNull()?.message ?: "Unknown error",
                    ),
                ),
            )
        }
    }
}

/** Waits until [messageId] is loaded in [sessionId]'s chat, then scrolls to it. */
internal suspend fun jumpToMessageWhenLoaded(sessionManager: SessionManager, sessionId: String, messageId: String) {
    val chatViewModel = sessionManager.getOrCreateChatViewModel(sessionId)

    snapshotFlow { chatViewModel.messages }
        .first { messages ->
            messages.isNotEmpty() && messages.any { it.id == messageId }
        }

    val messageTimestamp = chatViewModel.messages.find { it.id == messageId }?.timestamp

    if (messageTimestamp != null) {
        log.debug(
            "Messages loaded, jumping to message with timestamp: {}",
            messageTimestamp,
        )
        chatViewModel.jumpToMessage(messageId, messageTimestamp)
    } else {
        log.warn("Message not found or has no timestamp after loading: messageId='$messageId'")
    }
}
