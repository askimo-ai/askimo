/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.TextContent
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import io.askimo.core.context.MessageRole
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Custom serializer for Instant to support Kotlinx Serialization.
 * Serializes as ISO-8601 UTC string (e.g. "2026-05-24T10:15:30.123456Z").
 */
object InstantSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Instant) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): Instant {
        val raw = decoder.decodeString()
        return runCatching { Instant.parse(raw) }
            .getOrElse {
                // Fallback: legacy values stored without 'Z' suffix (LocalDateTime format)
                LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC)
            }
    }
}

/**
 * Serializable snapshot of a single [ToolExecutionRequest] (the `tool_use` block LLM providers
 * such as Anthropic attach to an assistant message).
 *
 * @property id The provider-assigned tool-call id. Must be echoed back verbatim in the matching
 *               [ToolExecutionResultMessage]'s `id` — this is exactly what providers use to pair
 *               `tool_use` and `tool_result` blocks. Losing this id on persistence/reload is what
 *               causes errors like "tool_use ids were found without tool_result blocks".
 * @property name The tool name that was called.
 * @property arguments The raw (usually JSON) arguments string passed to the tool.
 */
@Serializable
data class ToolCallData(
    val id: String,
    val name: String,
    val arguments: String,
)

/**
 * Represents a chat message in memory with serialization support.
 * This is the persistent representation of a chat message that can be stored in the database.
 *
 * @property content The text content of the message
 * @property type The message type (USER, ASSISTANT, SYSTEM, TOOL_EXECUTION_RESULT_MESSAGE)
 * @property createdAt Timestamp when the message was created
 * @property toolExecutionRequests For ASSISTANT messages that included one or more `tool_use`
 *                                  calls, the full list of requests (id/name/arguments) so they
 *                                  can be faithfully reconstructed after a DB round-trip. Empty
 *                                  for plain text assistant messages.
 * @property toolCallId For TOOL_EXECUTION_RESULT_MESSAGE messages, the id of the `tool_use` this
 *                       result answers. Must match one of the ids in the preceding assistant
 *                       message's [toolExecutionRequests].
 * @property toolName For TOOL_EXECUTION_RESULT_MESSAGE messages, the name of the tool that was
 *                     executed.
 */
@Serializable
data class MemoryMessage(
    val content: String,
    val type: String,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant = Instant.now(),
    val toolExecutionRequests: List<ToolCallData> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
) {
    /**
     * Convert this MemoryMessage to a LangChain4j ChatMessage.
     *
     * Returns `null` for a TOOL_EXECUTION_RESULT_MESSAGE whose [toolCallId] or [toolName] is
     * missing/blank. This happens when loading sessions persisted *before* tool-call metadata
     * was added to [MemoryMessage] — such legacy rows have no id/name to pair with a `tool_use`
     * block (and the legacy assistant message that triggered them has no [toolExecutionRequests]
     * either, since that metadata didn't exist yet). Reconstructing a `ToolExecutionResultMessage`
     * with a blank/synthetic id or name would either throw or silently produce another invalid
     * `tool_result` — the exact class of bug this metadata was added to fix — so callers must
     * drop it instead via `mapNotNull`.
     */
    fun toChatMessage(): ChatMessage? = when (this.type) {
        MessageRole.USER.value -> UserMessage.from(this.content)

        MessageRole.ASSISTANT.value ->
            if (toolExecutionRequests.isNotEmpty()) {
                val requests = toolExecutionRequests.map { request ->
                    ToolExecutionRequest.builder()
                        .id(request.id)
                        .name(request.name)
                        .arguments(request.arguments)
                        .build()
                }
                if (this.content.isBlank()) {
                    AiMessage.from(requests)
                } else {
                    AiMessage.from(this.content, requests)
                }
            } else {
                AiMessage.from(this.content)
            }

        MessageRole.SYSTEM.value -> SystemMessage.from(this.content)

        MessageRole.TOOL_EXECUTION_RESULT_MESSAGE.value ->
            if (this.toolCallId.isNullOrBlank() || this.toolName.isNullOrBlank()) {
                null
            } else {
                ToolExecutionResultMessage.from(
                    this.toolCallId,
                    this.toolName,
                    this.content,
                )
            }

        else -> UserMessage.from(this.content) // fallback
    }

    companion object {
        /**
         * Regex that matches a Markdown image whose src is a base64 data URL.
         * Captures the alt text so we can replace the whole tag with a short placeholder.
         *
         * Pattern: ![alt](data:image/...;base64,<data>)
         */
        private val BASE64_IMAGE_REGEX =
            Regex("""!\[([^]]*?)]\(data:image/[^;]+;base64,[A-Za-z0-9+/=\r\n]+\)""")

        /**
         * Remove all inline base64 images from [text], replacing each with a short
         * human-readable placeholder.  Any surrounding blank lines are collapsed to
         * a single blank line so the rest of the message still reads naturally.
         */
        fun stripBase64Images(text: String): String {
            val stripped = BASE64_IMAGE_REGEX.replace(text) { match ->
                val alt = match.groupValues[1].trim()
                if (alt.isNotEmpty()) "[Image: $alt]" else "[Image]"
            }
            // Collapse runs of blank lines left behind by the removal
            return stripped.replace(Regex("\n{3,}"), "\n\n").trim()
        }

        /**
         * Create a MemoryMessage from a LangChain4j ChatMessage.
         * Base64 image data is stripped and replaced with a short placeholder so
         * images are never persisted to the database or re-sent on every API call.
         *
         * Tool-call metadata ([ToolCallData] for AiMessage's `tool_use` requests, and the
         * id/toolName for ToolExecutionResultMessage's `tool_result`) is preserved so the
         * `tool_use`/`tool_result` pairing survives a DB round-trip (session reload, app
         * restart). Without this, providers like Anthropic reject the next request with
         * "tool_use ids were found without tool_result blocks".
         */
        fun from(chatMessage: ChatMessage): MemoryMessage {
            val rawContent = chatMessage.getTextContent()
            val content = stripBase64Images(rawContent)
            val type = when (chatMessage) {
                is UserMessage -> MessageRole.USER.value
                is AiMessage -> MessageRole.ASSISTANT.value
                is SystemMessage -> MessageRole.SYSTEM.value
                is ToolExecutionResultMessage -> MessageRole.TOOL_EXECUTION_RESULT_MESSAGE.value
                else -> MessageRole.USER.value // fallback
            }
            val toolExecutionRequests = if (chatMessage is AiMessage && chatMessage.hasToolExecutionRequests()) {
                chatMessage.toolExecutionRequests().map {
                    ToolCallData(id = it.id(), name = it.name(), arguments = it.arguments())
                }
            } else {
                emptyList()
            }
            val toolCallId = (chatMessage as? ToolExecutionResultMessage)?.id()
            val toolName = (chatMessage as? ToolExecutionResultMessage)?.toolName()
            return MemoryMessage(
                content = content,
                type = type,
                createdAt = Instant.now(),
                toolExecutionRequests = toolExecutionRequests,
                toolCallId = toolCallId,
                toolName = toolName,
            )
        }
    }
}

/**
 * Extension function to extract text content from ChatMessage.
 * For UserMessage with multimodal content (text + images), extracts and concatenates only TextContent parts.
 * This preserves images in the message while allowing text-only processing for persistence/deduplication.
 */
fun ChatMessage.getTextContent(): String = when (this) {
    is UserMessage -> {
        this.contents()
            .filterIsInstance<TextContent>()
            .joinToString("\n") { it.text() }
            .takeIf { it.isNotBlank() }.orEmpty()
    }

    is AiMessage -> this.text() ?: ""

    is SystemMessage -> this.text() ?: ""

    is ToolExecutionResultMessage -> this.text() ?: ""

    else -> ""
}

/**
 * Returns a copy of this [ChatMessage] with all inline base64 images stripped.
 * The message type and all other attributes (tool calls, tool execution id, name, etc.)
 * are preserved — only base64 image data in text content is replaced with placeholders.
 */
fun ChatMessage.stripImages(): ChatMessage = when (this) {
    is AiMessage -> {
        val strippedText = text()?.let { MemoryMessage.stripBase64Images(it) }
        toBuilder().text(strippedText).build()
    }

    is UserMessage -> {
        // Filter out ImageContent parts with base64 src; keep all other content parts
        val filteredContents = contents().filter { content ->
            content !is dev.langchain4j.data.message.ImageContent ||
                content.image().url() != null // keep URL-based images, drop base64-only
        }
        // Strip base64 image markdown from any TextContent parts
        val sanitisedContents = filteredContents.map { content ->
            if (content is TextContent) {
                TextContent.from(
                    MemoryMessage.stripBase64Images(content.text()),
                )
            } else {
                content
            }
        }
        toBuilder().contents(sanitisedContents).build()
    }

    is SystemMessage -> SystemMessage.from(MemoryMessage.stripBase64Images(text()))

    is ToolExecutionResultMessage ->
        ToolExecutionResultMessage.from(
            id(),
            toolName(),
            MemoryMessage.stripBase64Images(text() ?: ""),
        )

    else -> this
}

/**
 * Extension function to convert ChatMessage to MemoryMessage
 * This is the reverse operation of MemoryMessage.toChatMessage()
 */
fun ChatMessage.toMemoryMessage(): MemoryMessage = MemoryMessage.from(this)

/**
 * Attribute key langchain4j-anthropic uses on [AiMessage] to carry the cryptographic signature
 * of a `thinking` content block (see `dev.langchain4j.model.anthropic.internal.mapper.AnthropicMapper
 * .THINKING_SIGNATURE_KEY`). Hardcoded here (rather than depending on that `internal` package)
 * because the upstream constant is explicitly documented as a stable literal:
 * "do not change, will break backward compatibility!".
 */
private const val THINKING_SIGNATURE_KEY = "thinking_signature"

/**
 * Attribute key for `redacted_thinking` blocks — see [THINKING_SIGNATURE_KEY]'s doc for why this
 * is a hardcoded literal instead of an import.
 */
private const val REDACTED_THINKING_KEY = "redacted_thinking"

/**
 * Returns a copy of this [ChatMessage] with any thinking/reasoning content and its
 * provider-specific signature attributes removed. No-op for non-[AiMessage] types and for
 * [AiMessage]s that carry no thinking state (avoids an unnecessary rebuild).
 *
 * ## Why this exists
 * Anthropic's extended thinking cryptographically signs each `thinking` block, binding it to
 * the exact sequence of prior messages it was generated with. Replaying a signed block into a
 * *later, different* request — e.g. because it's still sitting unmodified in long-lived
 * [ChatMessage] history — makes Anthropic reject the request with:
 * "Invalid `signature` in `thinking` block. The block is bound to a different conversation."
 *
 * ## Why callers must NOT apply this to the most recent message
 * Anthropic's extended-thinking + tool-use flow *requires* the thinking block from the latest
 * `AiMessage` to be echoed back verbatim on the immediately following request when continuing a
 * multi-step tool-calling turn (tool_use -> tool_result -> next model call, all within one
 * logical turn). Stripping it there would break that legitimate continuation. Only messages that
 * have already been superseded by something newer in the conversation should be stripped — see
 * callers for how "superseded" is determined.
 */
fun ChatMessage.stripThinking(): ChatMessage = when (this) {
    is AiMessage -> {
        val hasThinkingState = thinking() != null ||
            attributes().containsKey(THINKING_SIGNATURE_KEY) ||
            attributes().containsKey(REDACTED_THINKING_KEY)
        if (!hasThinkingState) {
            this
        } else {
            val sanitizedAttributes = attributes().filterKeys {
                it != THINKING_SIGNATURE_KEY && it != REDACTED_THINKING_KEY
            }
            toBuilder()
                .thinking(null)
                .attributes(sanitizedAttributes)
                .build()
        }
    }

    else -> this
}
