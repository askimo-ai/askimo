/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.service.ChatSessionExporterService
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.service.MarkdownExportService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The export-session dialog for [SessionsViewModel]: format and filename, overwrite
 * confirmation, the export itself and the success message. Errors go to `onError`; each
 * export uses a fresh exporter from `createExporter`.
 */
class SessionExportState internal constructor(
    private val scope: CoroutineScope,
    private val sessionService: ChatSessionService,
    private val ioDispatcher: CoroutineDispatcher,
    private val onError: (String) -> Unit,
    private val createExporter: () -> ChatSessionExporterService = { ChatSessionExporterService() },
) {
    var isExportDialogVisible by mutableStateOf(false)
        private set

    var exportSessionId by mutableStateOf<String?>(null)
        private set

    var exportSessionTitle by mutableStateOf("")
        private set

    var exportDefaultFilename by mutableStateOf("")
        private set

    var exportFormat by mutableStateOf(ExportFormat.MARKDOWN)
        private set

    var successMessage by mutableStateOf<String?>(null)
        private set

    var isOverwriteConfirmationVisible by mutableStateOf(false)
        private set

    var pendingExportPath by mutableStateOf<String?>(null)
        private set

    private fun exportFailed(e: Throwable) = onError(
        ExceptionHandler.handle(
            e,
            "exporting session",
            "Failed to export session: ${e.message ?: e.javaClass.simpleName}",
        ),
    )

    /** Shows the export dialog for [sessionId] with a timestamped default filename. */
    fun exportSession(sessionId: String) {
        scope.launch {
            try {
                val session = withContext(ioDispatcher) {
                    sessionService.getSessionById(sessionId)
                }
                if (session == null) {
                    onError(LocalizationManager.getString("sessions.error.not.found"))
                } else {
                    // Use simple default filename pattern instead of session title
                    // to avoid long filenames that cause errors
                    val timestamp = LocalDateTime.now().format(
                        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"),
                    )
                    val defaultFilename = "chat_export_$timestamp"

                    exportSessionId = sessionId
                    exportSessionTitle = session.title
                    exportFormat = ExportFormat.MARKDOWN
                    exportDefaultFilename = "$defaultFilename.${exportFormat.extension}"
                    isExportDialogVisible = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(
                    ExceptionHandler.handle(
                        e,
                        "preparing export",
                        "Failed to prepare export: ${e.message ?: e.javaClass.simpleName}",
                    ),
                )
            }
        }
    }

    /** Updates the export format and swaps the default filename's extension to match. */
    fun updateExportFormat(format: ExportFormat) {
        exportFormat = format
        val baseFilename = exportDefaultFilename.substringBeforeLast('.')
        exportDefaultFilename = "$baseFilename.${format.extension}"
    }

    fun dismissExportDialog() {
        isExportDialogVisible = false
        exportSessionId = null
        exportSessionTitle = ""
        exportDefaultFilename = ""
        exportFormat = ExportFormat.MARKDOWN
    }

    /** Exports to [fullPath], asking for confirmation first when the file already exists. */
    fun executeExport(fullPath: String) {
        scope.launch {
            try {
                val file = File(fullPath)
                // Most filesystems limit a filename to 255 characters.
                if (file.name.length > SessionsViewModel.MAX_FILENAME_LENGTH) {
                    onError(LocalizationManager.getString("file.name.too.long"))
                } else if (withContext(ioDispatcher) { file.exists() }) {
                    pendingExportPath = fullPath
                    isOverwriteConfirmationVisible = true
                } else {
                    performExport(fullPath)
                }
            } catch (e: FileNotFoundException) {
                if (e.message?.contains("File name too long") == true) {
                    onError(LocalizationManager.getString("file.name.too.long"))
                } else {
                    exportFailed(e)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exportFailed(e)
            }
        }
    }

    fun confirmOverwrite() {
        val path = pendingExportPath
        isOverwriteConfirmationVisible = false
        pendingExportPath = null

        if (path != null) {
            scope.launch {
                performExport(path)
            }
        }
    }

    fun cancelOverwrite() {
        isOverwriteConfirmationVisible = false
        pendingExportPath = null
    }

    fun dismissSuccessMessage() {
        successMessage = null
    }

    private suspend fun performExport(fullPath: String) {
        try {
            val sessionId = exportSessionId
            if (sessionId == null) {
                onError(LocalizationManager.getString("sessions.error.not.found"))
                return
            }
            val format = exportFormat
            val result = withContext(ioDispatcher) {
                val exporterService = createExporter()
                when (format) {
                    ExportFormat.MARKDOWN -> exporterService.exportToMarkdown(sessionId, fullPath)

                    ExportFormat.JSON -> exporterService.exportToJson(sessionId, fullPath)

                    ExportFormat.PDF, ExportFormat.WORD -> exporterService.buildMarkdown(sessionId).mapCatching { markdown ->
                        MarkdownExportService.export(markdown, format, File(fullPath))
                    }
                }
            }

            result.onSuccess {
                successMessage = "${LocalizationManager.getString("session.export.success.message")} $fullPath"
                dismissExportDialog()
            }

            result.onFailure { error -> exportFailed(error) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            exportFailed(e)
        }
    }
}
