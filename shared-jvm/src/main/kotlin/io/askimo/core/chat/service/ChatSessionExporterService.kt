/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.repository.ChatMessageRepository
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.db.PaginationDirection
import io.askimo.core.logging.logger
import java.io.BufferedWriter
import java.io.File
import java.io.StringWriter
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * Service for exporting chat session history to various file formats.
 *
 * This service handles exporting entire chat sessions including all messages
 * and metadata using cursor-based pagination to efficiently handle large sessions.
 *
 * Supported formats:
 * - Markdown: Human-readable format for documentation and sharing. [buildMarkdown] exposes
 *   the same content in memory so that callers can render it to PDF or Word.
 * - JSON: Machine-readable format for programmatic access and re-importing
 */
class ChatSessionExporterService(
    private val sessionRepository: ChatSessionRepository = DatabaseManager.getInstance().getChatSessionRepository(),
    private val messageRepository: ChatMessageRepository = DatabaseManager.getInstance().getChatMessageRepository(),
) {
    private val log = logger<ChatSessionExporterService>()
    private val timestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private var totalMessageCount = 0

    /**
     * Build the Markdown representation of a chat session in memory.
     *
     * Used by exporters that render the conversation to document formats (PDF, Word)
     * from markdown. Prefer [exportToMarkdown] for writing a Markdown file directly.
     *
     * @param sessionId The ID of the session to export
     * @return Result with the full markdown document, or a failure with an error message
     */
    fun buildMarkdown(sessionId: String): Result<String> {
        return try {
            val session = sessionRepository.getSession(sessionId)
                ?: return Result.failure(Exception("Session not found: $sessionId"))

            val out = StringWriter()
            BufferedWriter(out).use { writer -> writeMarkdown(writer, session) }

            Result.success(out.toString())
        } catch (e: Exception) {
            log.error("Failed to build session Markdown", e)
            Result.failure(Exception("Failed to export session: ${e.message ?: e.javaClass.simpleName}", e))
        }
    }

    /**
     * Write the full markdown document (header, messages, footer) for a session.
     *
     * @param writer The buffered writer to write to
     * @param session The chat session metadata
     */
    private fun writeMarkdown(writer: BufferedWriter, session: ChatSession) {
        writeMarkdownHeader(writer, session)
        streamMessagesToMarkdownFile(writer, session.id)
        writeMarkdownFooter(writer)
    }

    /**
     * Export a chat session to a Markdown file.
     *
     * Uses streaming approach to write messages to file as they are loaded from pagination,
     * avoiding loading all messages into memory at once.
     *
     * @param sessionId The ID of the session to export
     * @param filename The path to the output file
     * @return Result indicating success or failure with error message
     */
    fun exportToMarkdown(sessionId: String, filename: String): Result<Unit> {
        return try {
            val session = sessionRepository.getSession(sessionId)
                ?: return Result.failure(Exception("Session not found: $sessionId"))

            val file = File(filename)
            file.parentFile?.mkdirs()

            file.bufferedWriter().use { writer -> writeMarkdown(writer, session) }

            Result.success(Unit)
        } catch (e: Exception) {
            log.error("Failed to export session to Markdown", e)
            Result.failure(Exception("Failed to export session: ${e.message ?: e.javaClass.simpleName}", e))
        }
    }

    /**
     * Export a chat session to a JSON file.
     *
     * Uses streaming approach to write messages to file as they are loaded from pagination,
     * avoiding loading all messages into memory at once. Constructs JSON manually for efficiency.
     *
     * @param sessionId The ID of the session to export
     * @param filename The path to the output file
     * @return Result indicating success or failure with error message
     */
    fun exportToJson(sessionId: String, filename: String): Result<Unit> {
        return try {
            val session = sessionRepository.getSession(sessionId)
                ?: return Result.failure(Exception("Session not found: $sessionId"))

            val file = File(filename)
            file.parentFile?.mkdirs()

            file.bufferedWriter().use { writer ->
                writeJsonHeader(writer, session)
                streamMessagesToJsonFile(writer, sessionId)
                writeJsonFooter(writer)
            }

            Result.success(Unit)
        } catch (e: Exception) {
            log.error("Failed to export session to JSON", e)
            Result.failure(Exception("Failed to export session: ${e.message ?: e.javaClass.simpleName}", e))
        }
    }

    /**
     * Write the header section of the JSON file with session metadata.
     *
     * @param writer The buffered writer to write to
     * @param session The chat session metadata
     */
    private fun writeJsonHeader(writer: BufferedWriter, session: ChatSession) {
        writer.apply {
            appendLine("{")
            appendLine("  \"sessionId\": \"${escapeJson(session.id)}\",")
            appendLine("  \"title\": \"${escapeJson(session.title)}\",")
            appendLine("  \"createdAt\": \"${session.createdAt.toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)}\",")
            appendLine("  \"lastUpdated\": \"${session.updatedAt.toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)}\",")
            val directiveId = session.directiveId
            appendLine("  \"directiveId\": ${if (directiveId != null) "\"${escapeJson(directiveId)}\"" else "null"},")
            appendLine("  \"messages\": [")
        }
    }

    /**
     * Stream messages to JSON file using cursor-based pagination.
     * Writes each batch of messages immediately without storing all in memory.
     *
     * @param writer The buffered writer to write to
     * @param sessionId The ID of the session
     */
    private fun streamMessagesToJsonFile(writer: BufferedWriter, sessionId: String) {
        var cursor: Instant? = null
        val pageSize = 100
        var messageCounter = 0
        var isFirstMessage = true

        do {
            val (messages, nextCursor) = messageRepository.getMessagesPaginated(
                sessionId = sessionId,
                limit = pageSize,
                cursor = cursor,
                direction = PaginationDirection.FORWARD,
            )

            messages.forEach { message ->
                messageCounter++
                writeJsonMessage(writer, message, messageCounter, isFirstMessage)
                isFirstMessage = false
            }

            cursor = nextCursor
        } while (nextCursor != null)

        totalMessageCount = messageCounter
    }

    /**
     * Write a single message to the JSON file.
     *
     * @param writer The buffered writer to write to
     * @param message The message to write
     * @param index The message number (1-based)
     * @param isFirst Whether this is the first message (no leading comma)
     */
    private fun writeJsonMessage(writer: BufferedWriter, message: ChatMessage, index: Int, isFirst: Boolean) {
        writer.apply {
            if (!isFirst) {
                appendLine(",")
            }
            appendLine("    {")
            appendLine("      \"index\": $index,")
            appendLine("      \"role\": \"${message.role.value.uppercase()}\",")
            appendLine("      \"content\": \"${escapeJson(message.content)}\",")
            appendLine("      \"timestamp\": \"${message.createdAt.toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)}\"")
            append("    }")
        }
    }

    /**
     * Write the footer section of the JSON file.
     *
     * @param writer The buffered writer to write to
     */
    private fun writeJsonFooter(writer: BufferedWriter) {
        val exportTime = Clock.System.now().toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)
        writer.apply {
            appendLine()
            appendLine("  ],")
            appendLine("  \"exportedAt\": \"$exportTime\"")
            appendLine("}")
        }
    }

    /**
     * Escape JSON special characters to ensure valid JSON output.
     *
     * @param text The text to escape
     * @return The escaped text
     */
    private fun escapeJson(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")
        .replace("\b", "\\b")
        .replace("\u000C", "\\f")

    /**
     * Write the header section of the markdown file.
     *
     * @param writer The buffered writer to write to
     * @param session The chat session metadata
     */
    private fun writeMarkdownHeader(writer: BufferedWriter, session: ChatSession) {
        writer.appendLine("# Chat Session: ${session.title}")
        writer.appendLine()
        writer.appendLine("**Session ID**: ${session.id}")
        writer.appendLine("**Created**: ${session.createdAt.toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)}")
        writer.appendLine("**Last Updated**: ${session.updatedAt.toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)}")
        session.directiveId?.let { directiveId ->
            writer.appendLine("**Directive**: $directiveId")
        }
        writer.appendLine()
        writer.appendLine("---")
        writer.appendLine()
    }

    /**
     * Stream messages to markdown file using cursor-based pagination.
     * Writes each batch of messages immediately without storing all in memory.
     *
     * @param writer The buffered writer to write to
     * @param sessionId The ID of the session
     */
    private fun streamMessagesToMarkdownFile(writer: BufferedWriter, sessionId: String) {
        var cursor: Instant? = null
        val pageSize = 100
        var messageCounter = 0

        do {
            val (messages, nextCursor) = messageRepository.getMessagesPaginated(
                sessionId = sessionId,
                limit = pageSize,
                cursor = cursor,
                direction = PaginationDirection.FORWARD,
            )

            messages.forEach { message ->
                messageCounter++
                writeMarkdownMessage(writer, message, messageCounter)
            }

            cursor = nextCursor
        } while (nextCursor != null)

        totalMessageCount = messageCounter
    }

    /**
     * Write a single message to the markdown file.
     *
     * @param writer The buffered writer to write to
     * @param message The message to write
     * @param index The message number (1-based)
     */
    private fun writeMarkdownMessage(writer: BufferedWriter, message: ChatMessage, index: Int) {
        writer.appendLine("## Message $index")
        writer.appendLine("**Role**: ${message.role.value.uppercase()}")
        writer.appendLine("**Timestamp**: ${message.createdAt.toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)}")
        writer.appendLine()
        writer.appendLine(message.content)
        writer.appendLine()
        writer.appendLine("---")
        writer.appendLine()
    }

    /**
     * Write the footer section of the markdown file.
     *
     * @param writer The buffered writer to write to
     */
    private fun writeMarkdownFooter(writer: BufferedWriter) {
        val exportTime = Clock.System.now().toJavaInstant().atOffset(ZoneOffset.UTC).format(timestampFormatter)
        writer.appendLine("[End of chat session - Total messages: $totalMessageCount]")
        writer.appendLine()
        writer.appendLine("*Exported on: $exportTime*")
    }
}
