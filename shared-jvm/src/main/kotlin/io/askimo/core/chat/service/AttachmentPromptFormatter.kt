/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.util.FileContentExtractor
import io.askimo.core.chat.util.FileSizeExceededException
import io.askimo.core.logging.logger
import io.askimo.core.util.formatFileSize
import java.io.File

/**
 * Builds the text sent to the AI for a user message: each readable attachment is
 * inlined as a delimited block, followed by the user's own text.
 */
internal object AttachmentPromptFormatter {
    private val log = logger<AttachmentPromptFormatter>()

    /**
     * Attachments whose content can't be read are skipped entirely (no metadata block).
     *
     * @throws FileSizeExceededException if an attachment file exceeds the maximum allowed size
     */
    fun format(userMessage: ChatMessageDTO): String = buildString {
        userMessage.attachments.forEach { attachment ->
            val content = attachment.content ?: extractAttachmentContent(attachment)
            if (content != null) {
                appendLine("---")
                appendLine("Attached file: ${attachment.fileName}")
                appendLine("File size: ${formatFileSize(attachment.size)}")
                appendLine()
                appendLine(content)
                appendLine("---")
                appendLine()
            }
        }
        appendLine(userMessage.content)
    }

    /**
     * Extract content from an attachment file, trying storagePath first (persisted),
     * then falling back to filePath (temporary).
     *
     * @return The extracted file content, or null if not available/readable
     * @throws FileSizeExceededException if the file exceeds the maximum allowed size
     */
    private fun extractAttachmentContent(attachment: FileAttachmentDTO): String? {
        val filePath = attachment.storagePath ?: attachment.filePath
        if (filePath == null) {
            log.error("Attachment has neither storagePath nor filePath: ${attachment.fileName}")
            return null
        }

        return try {
            val file = File(filePath)
            when {
                !file.exists() -> {
                    log.error("File not found: $filePath")
                    null
                }

                !FileContentExtractor.isSupported(file) -> {
                    log.warn("Unsupported file type: ${attachment.fileName}")
                    null
                }

                else -> FileContentExtractor.extractContent(file)
            }
        } catch (e: FileSizeExceededException) {
            log.error("File too large: ${attachment.fileName} (${e.fileSize} bytes, max: ${e.maxAllowedSize} bytes)")
            throw e // Re-throw to be handled by the UI
        } catch (e: Exception) {
            log.error("Failed to extract content from ${attachment.fileName}: ${e.message ?: e.javaClass.simpleName}", e)
            null
        }
    }
}
