/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.segment.TextSegment
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.logging.logger
import io.askimo.core.providers.EmbeddingTokenLimits
import io.askimo.core.rag.indexing.splitter.ChunkSourceType
import io.askimo.core.rag.indexing.splitter.ChunkSourceTypeResolver
import io.askimo.core.rag.indexing.splitter.CodeAwareSplitter
import io.askimo.core.rag.indexing.splitter.MarkdownAwareSplitter

/**
 * Handles generic text processing operations: chunking and segment creation.
 * This class is resource-agnostic - it doesn't care where the text came from
 * (file, web page, SEC filing, etc.). It only processes text.
 *
 * Dynamically calculates optimal chunk size based on the embedding model's token limit.
 */
class TextProcessor(
    private val appContext: AppContext,
) {
    private val log = logger<TextProcessor>()

    /**
     * Dynamically calculated maximum characters per chunk based on the embedding model's token limit.
     * Uses 70% of the model's token limit as a safety buffer, with ~4 chars/token as the conversion ratio.
     */
    private val maxCharsPerChunk: Int by lazy {
        calculateSafeMaxChars()
    }

    /**
     * Dynamically calculated chunk overlap (5% of chunk size, between 50 and configured max).
     */
    private val chunkOverlap: Int by lazy {
        val calculatedOverlap = (maxCharsPerChunk * 0.05).toInt()
        val configuredMax = AppConfig.embedding.chunkOverlap
        val minOverlap = 50

        calculatedOverlap.coerceIn(minOverlap, configuredMax).also {
            log.trace("Calculated chunk overlap: $it chars (${(it.toFloat() / maxCharsPerChunk * 100).toInt()}% of chunk size)")
        }
    }

    /**
     * Calculates the maximum characters per chunk from the configured embedding model name.
     *
     * Resolves the model's token limit via [EmbeddingTokenLimits] — no factory
     * indirection needed. Applies a 70 % safety factor and a 4 chars/token ratio
     * (realistic for English; conservative enough for CJK and code).
     */
    private fun calculateSafeMaxChars(): Int {
        val modelName = appContext.getActiveInstance()
            ?.run {
                settings
                    .embeddingModel
                    .takeIf { it.isNotBlank() }
            }
            ?: run {
                log.debug("No embedding model configured — using AppConfig default chunk size")
                return AppConfig.embedding.maxCharsPerChunk
            }

        val tokenLimit = EmbeddingTokenLimits.resolve(modelName)

        // 70 % safety factor leaves headroom for tokenisation overhead and non-Latin scripts.
        // 4 chars/token is a reasonable average across English prose, code, and CJK.
        val safeChars = (tokenLimit * 0.7 * 4).toInt()
        val configuredMax = AppConfig.embedding.maxCharsPerChunk
        val calculated = safeChars.coerceIn(500, configuredMax)

        log.trace(
            "Chunk size for '{}': {} chars (limit: {} tokens, safe: {}%, ratio: 4:1, max: {})",
            modelName,
            calculated,
            tokenLimit,
            70,
            configuredMax,
        )

        return calculated
    }

    /**
     * Chunk text into segments using dynamically calculated chunk size and overlap.
     * Filters out blank chunks to avoid validation errors.
     *
     * This method is resource-agnostic - it works with any text regardless of source.
     */
    fun chunkText(text: String): List<String> {
        if (text.isBlank()) {
            return emptyList()
        }

        val maxChars = maxCharsPerChunk
        val overlap = chunkOverlap

        if (text.length <= maxChars) {
            return listOf(text)
        }

        val chunks = mutableListOf<String>()
        var start = 0

        while (start < text.length) {
            val end = minOf(start + maxChars, text.length)
            val chunk = text.substring(start, end)

            if (chunk.isNotBlank()) {
                chunks.add(chunk)
            }

            start += maxChars - overlap

            if (maxChars <= overlap) {
                log.warn("Invalid chunk configuration: maxChars=$maxChars, overlap=$overlap")
                break
            }
        }

        return chunks
    }

    /**
     * Data class to hold chunk text with line number metadata.
     *
     * @property text The chunk's text content.
     * @property startLine 1-based line number where the chunk starts in the source text.
     * @property endLine 1-based line number (inclusive) where the chunk ends in the source text.
     * @property sectionPath Markdown heading breadcrumb (e.g. `"Installation > Prerequisites"`) or
     *   code declaration name (e.g. `"OrderService.processPayment"`) this chunk was extracted
     *   from. `null` for the [ChunkSourceType.PLAIN] path, where no such structure exists.
     */
    data class ChunkWithLineNumbers(
        val text: String,
        val startLine: Int,
        val endLine: Int,
        val sectionPath: String? = null,
    )

    /**
     * Chunk text with line number tracking for text files, dispatching to a structure-aware
     * splitter based on [sourceType] so a chunk never slices a Markdown section or code
     * declaration in half. [ChunkSourceType.PLAIN] preserves the original sliding-window
     * behavior byte-for-byte (zero behavior change for unrecognized file types).
     *
     * @param text The text to chunk; blank text yields no chunks.
     * @param sourceType Structure of [text], selecting the Markdown-, code- or plain-text splitter.
     * @param fileExtension Lowercase file extension (no dot), used only by the
     *   [ChunkSourceType.CODE] path to pick brace-matching vs. indentation-based declaration
     *   detection (see [ChunkSourceTypeResolver.INDENTATION_BASED_EXT]).
     */
    fun chunkTextWithLineNumbers(
        text: String,
        sourceType: ChunkSourceType = ChunkSourceType.PLAIN,
        fileExtension: String = "",
    ): List<ChunkWithLineNumbers> {
        if (text.isBlank()) return emptyList()

        return when (sourceType) {
            ChunkSourceType.MARKDOWN -> MarkdownAwareSplitter(maxCharsPerChunk, chunkOverlap).split(text)

            ChunkSourceType.CODE -> CodeAwareSplitter(maxCharsPerChunk, chunkOverlap)
                .split(text, isIndentationBased = fileExtension in ChunkSourceTypeResolver.INDENTATION_BASED_EXT)

            ChunkSourceType.PLAIN -> chunkTextWithLineNumbersLegacy(text)
        }
    }

    /**
     * The original pure character-count sliding-window chunker (5%-of-chunk-size overlap, no
     * structural awareness). Kept as the [ChunkSourceType.PLAIN] fallback so unrecognized file
     * types behave exactly as before structure-aware chunking was introduced.
     */
    private fun chunkTextWithLineNumbersLegacy(text: String): List<ChunkWithLineNumbers> {
        if (text.isBlank()) {
            return emptyList()
        }

        val maxChars = maxCharsPerChunk
        val overlap = chunkOverlap

        val lines = text.lines()
        val chunks = mutableListOf<ChunkWithLineNumbers>()

        var currentChunk = StringBuilder()
        var currentStartLine = 1
        var currentLine = 1

        for (line in lines) {
            val lineWithNewline = line + "\n"

            // Handle long lines that exceed maxChars by splitting them
            if (lineWithNewline.length > maxChars) {
                // Save current chunk if it has content
                if (currentChunk.isNotEmpty()) {
                    val chunkText = currentChunk.toString()
                    if (chunkText.isNotBlank()) {
                        chunks.add(ChunkWithLineNumbers(chunkText, currentStartLine, currentLine - 1))
                    }
                    currentChunk.clear()
                }

                // Split the long line into multiple chunks
                var lineStart = 0
                while (lineStart < lineWithNewline.length) {
                    val lineEnd = minOf(lineStart + maxChars, lineWithNewline.length)
                    val linePart = lineWithNewline.substring(lineStart, lineEnd)

                    if (linePart.isNotBlank()) {
                        chunks.add(ChunkWithLineNumbers(linePart, currentLine, currentLine))
                        log.trace(
                            "Split long line {} into chunk of {} chars (line length: {})",
                            currentLine,
                            linePart.length,
                            lineWithNewline.length,
                        )
                    }

                    lineStart += maxChars
                }

                // Move to next line and reset for a fresh chunk
                currentLine++
                currentStartLine = currentLine
                continue
            }

            // If adding this line would exceed max chars, save current chunk and start new one
            if (currentChunk.isNotEmpty() && currentChunk.length + lineWithNewline.length > maxChars) {
                val chunkText = currentChunk.toString()
                if (chunkText.isNotBlank()) {
                    chunks.add(ChunkWithLineNumbers(chunkText, currentStartLine, currentLine - 1))
                }

                // Start new chunk with overlap
                // Calculate how many chars of overlap we need
                val overlapText = if (overlap > 0) {
                    // Take last few lines that fit in overlap size
                    val chunkLines = chunkText.lines()
                    val overlapLines = mutableListOf<String>()
                    var overlapSize = 0

                    for (i in chunkLines.indices.reversed()) {
                        val testLine = chunkLines[i] + "\n"
                        if (overlapSize + testLine.length <= overlap) {
                            overlapLines.add(0, chunkLines[i])
                            overlapSize += testLine.length
                        } else {
                            break
                        }
                    }

                    if (overlapLines.isNotEmpty()) {
                        currentStartLine = currentLine - overlapLines.size
                        overlapLines.joinToString("\n") + "\n"
                    } else {
                        currentStartLine = currentLine
                        ""
                    }
                } else {
                    currentStartLine = currentLine
                    ""
                }

                currentChunk = StringBuilder(overlapText)
            }

            currentChunk.append(lineWithNewline)
            currentLine++
        }

        // Add final chunk
        if (currentChunk.isNotEmpty()) {
            val chunkText = currentChunk.toString()
            if (chunkText.isNotBlank()) {
                chunks.add(ChunkWithLineNumbers(chunkText, currentStartLine, currentLine - 1))
            }
        }

        return chunks
    }

    /**
     * Create a TextSegment with metadata.
     *
     * This is a generic method that creates segments with arbitrary metadata.
     * Note: Caller must ensure chunk is not blank.
     *
     * @param chunk The text chunk
     * @param metadata Map of metadata key-value pairs
     * @return TextSegment with the provided metadata
     */
    fun createTextSegment(
        chunk: String,
        metadata: Map<String, String>,
    ): TextSegment = TextSegment.from(
        chunk,
        Metadata(metadata),
    )

    /**
     * Heuristic, zero-cost contextual prefix prepended only to the text
     * that gets embedded — never to the stored/cited chunk — so a vector for a short, generic
     * snippet still carries its file/section identity. E.g. `"File: UserService.kt — Function:
     * createUser"` for CODE, `"Doc: setup.md — Section: Installation > Requirements"` for
     * MARKDOWN, `"File: notes.txt"` for PLAIN.
     */
    fun buildEmbeddingPrefix(
        fileName: String,
        sourceType: ChunkSourceType,
        sectionPath: String?,
    ): String {
        val fileLabel = if (sourceType == ChunkSourceType.MARKDOWN) "Doc" else "File"
        val sectionLabel = when (sourceType) {
            ChunkSourceType.MARKDOWN -> "Section"
            ChunkSourceType.CODE -> "Function/Class"
            ChunkSourceType.PLAIN -> null
        }
        return buildString {
            append("$fileLabel: $fileName")
            if (sectionLabel != null && !sectionPath.isNullOrBlank()) {
                append(" — $sectionLabel: $sectionPath")
            }
        }
    }

    /**
     * Prepends [prefix] (from [buildEmbeddingPrefix], and optionally an LLM document summary —
     * see [io.askimo.core.rag.indexing.DocumentSummarizer]) to [chunkText] for embedding
     * purposes only. Kept separate from [createTextSegment]/[chunk] so callers never
     * accidentally persist the prefixed text.
     */
    fun buildEmbedInputText(chunkText: String, prefix: String): String = "$prefix\n\n$chunkText"
}
