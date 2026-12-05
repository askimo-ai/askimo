/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import dev.langchain4j.data.segment.TextSegment
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.rag.extraction.FileResourceIdentifier
import io.askimo.core.rag.extraction.LocalFileContentExtractor
import io.askimo.core.rag.indexing.splitter.ChunkSourceType
import io.askimo.core.rag.indexing.splitter.ChunkSourceTypeResolver
import java.nio.file.Path
import kotlin.io.path.extension

/**
 * Handles file processing by coordinating content extraction and text processing.
 * Delegates to:
 * - ContentExtractor: for extracting text from files
 * - TextProcessor: for chunking and creating text segments
 *
 * This class acts as a facade that maintains backward compatibility with existing code.
 */
class ResourceContentProcessor(
    private val appContext: AppContext,
) {

    /**
     * Content extractor for extracting text from local files.
     */
    private val localFileContentExtractor = LocalFileContentExtractor()

    /**
     * Text processor for chunking and creating segments.
     */
    private val textProcessor = TextProcessor(appContext)

    /**
     * Extract text from a file using ContentExtractor.
     * Supports text files, PDF, DOCX, and other formats via Apache Tika.
     */
    fun extractTextFromFile(filePath: Path): String? {
        val resourceIdentifier = FileResourceIdentifier(filePath)
        return localFileContentExtractor.extractContent(resourceIdentifier)
    }

    /**
     * Check if a file is a text-based file where line numbers are meaningful.
     * Returns false for binary files like PDF, DOCX, etc.
     */
    fun isTextFile(filePath: Path): Boolean {
        val resourceIdentifier = FileResourceIdentifier(filePath)
        return localFileContentExtractor.isTextFile(resourceIdentifier)
    }

    /**
     * Chunk text into segments using dynamically calculated chunk size and overlap.
     * Delegates to TextProcessor.
     */
    fun chunkText(text: String): List<String> = textProcessor.chunkText(text)

    /**
     * Chunk text with line number tracking for text files.
     * Delegates to TextProcessor, resolving the structure-aware [ChunkSourceType] from
     * [fileName]'s extension (see [ChunkSourceTypeResolver]).
     */
    fun chunkTextWithLineNumbers(text: String, fileName: String): List<TextProcessor.ChunkWithLineNumbers> {
        val extension = ChunkSourceTypeResolver.extensionOf(fileName)
        val sourceType = ChunkSourceTypeResolver.resolve(fileName)
        return textProcessor.chunkTextWithLineNumbers(text, sourceType, extension)
    }

    /**
     * Create a TextSegment with file-specific metadata including line numbers.
     * This should be used for text files where line numbers are meaningful.
     * Note: Caller must ensure chunk is not blank.
     */
    fun createTextSegmentWithMetadata(
        chunk: String,
        filePath: Path,
        chunkIndex: Int,
        totalChunks: Int,
        startLine: Int? = null,
        endLine: Int? = null,
        sectionPath: String? = null,
    ): TextSegment {
        val absolutePath = filePath.toAbsolutePath()

        // Build file-specific metadata
        val metadata = mutableMapOf(
            "file_path" to absolutePath.toString().replace('\\', '/'),
            "file_name" to filePath.fileName.toString(),
            "extension" to filePath.extension,
            "chunk_index" to chunkIndex.toString(),
            "chunk_total" to totalChunks.toString(),
        )

        // Add line number metadata if provided
        if (startLine != null && endLine != null) {
            metadata["start_line"] = startLine.toString()
            metadata["end_line"] = endLine.toString()
        }

        // Markdown heading breadcrumb or code declaration name (see TextProcessor.ChunkWithLineNumbers).
        if (!sectionPath.isNullOrBlank()) {
            metadata["section_path"] = sectionPath
        }

        return textProcessor.createTextSegment(chunk, metadata)
    }

    /**
     * Create all TextSegments for a file, choosing line-aware or plain chunking automatically.
     * Returns null if the file has no extractable content or produces no valid chunks.
     *
     * Each result pairs the clean, stored/cited [TextSegment] with a second [TextSegment] whose
     * text is what actually gets embedded (`rag.md` Section 2) — the heuristic file/section
     * prefix is always applied; [documentSummary], when non-null and
     * `AppConfig.rag.contextualChunkSummaries` is enabled, is also prepended so the whole
     * document's gist is baked into every one of its chunk embeddings at no extra LLM cost
     * (the summary is generated once per document, not per chunk — see [DocumentSummarizer]).
     *
     * Extracts the file's text itself. Callers who already have the extracted text on hand
     * (e.g. because they just generated a [DocumentSummarizer] summary from it) should use the
     * [createSegmentsForFile] overload that accepts [text] directly, to avoid a second
     * extraction/Tika parse of the same file.
     */
    fun createSegmentsForFile(filePath: Path, documentSummary: String? = null): List<IndexableSegment>? {
        val text = extractTextFromFile(filePath) ?: return null
        return createSegmentsForFile(filePath, text, documentSummary)
    }

    /**
     * Same as [createSegmentsForFile], but reuses an already-extracted [text] instead of
     * re-extracting it from [filePath]. Returns null if [text] is blank or produces no valid chunks.
     */
    fun createSegmentsForFile(filePath: Path, text: String, documentSummary: String? = null): List<IndexableSegment>? {
        if (text.isBlank()) return null

        val fileName = filePath.fileName.toString()
        val sourceType = ChunkSourceTypeResolver.resolve(fileName)
        val useSummaryPrefix = documentSummary != null && AppConfig.rag.contextualChunkSummaries

        fun embedInputFor(clean: TextSegment, sectionPath: String?): TextSegment {
            val heuristicPrefix = textProcessor.buildEmbeddingPrefix(fileName, sourceType, sectionPath)
            val prefix = if (useSummaryPrefix) "Document summary: $documentSummary\n$heuristicPrefix" else heuristicPrefix
            return TextSegment.from(textProcessor.buildEmbedInputText(clean.text(), prefix), clean.metadata())
        }

        return if (isTextFile(filePath)) {
            val chunks = chunkTextWithLineNumbers(text, fileName)
            if (chunks.isEmpty()) return null
            chunks.mapIndexed { idx, chunkData ->
                val clean = createTextSegmentWithMetadata(
                    chunk = chunkData.text,
                    filePath = filePath,
                    chunkIndex = idx,
                    totalChunks = chunks.size,
                    startLine = chunkData.startLine,
                    endLine = chunkData.endLine,
                    sectionPath = chunkData.sectionPath,
                )
                IndexableSegment(clean, embedInputFor(clean, chunkData.sectionPath))
            }
        } else {
            val chunks = chunkText(text)
            if (chunks.isEmpty()) return null
            chunks.mapIndexed { idx, chunk ->
                val clean = createTextSegmentWithMetadata(
                    chunk = chunk,
                    filePath = filePath,
                    chunkIndex = idx,
                    totalChunks = chunks.size,
                )
                IndexableSegment(clean, embedInputFor(clean, sectionPath = null))
            }
        }
    }

    /**
     * Process web content and create text segments with metadata.
     * Chunks the HTML/text content and creates segments with URL metadata.
     *
     * Deliberately uses plain [chunkText] rather than the structure-aware
     * [chunkTextWithLineNumbers] path — web pages have no file extension to resolve a
     * [io.askimo.core.rag.indexing.splitter.ChunkSourceType] from, and no line numbers to
     * preserve. Out of scope for Phase 1; revisit if HTML-structure-aware chunking is wanted.
     */
    fun processWebContent(
        url: String,
        content: String,
        metadata: Map<String, String>,
    ): List<TextSegment> {
        // Extract text from HTML if needed (basic implementation)
        val textContent = extractTextFromHtml(content)

        if (textContent.isBlank()) {
            return emptyList()
        }

        // Chunk the text
        val chunks = chunkText(textContent)

        // Create text segments with metadata
        return chunks.mapIndexed { index, chunk ->
            val segmentMetadata = metadata.toMutableMap()
            segmentMetadata["chunk_index"] = index.toString()
            segmentMetadata["chunk_total"] = chunks.size.toString()
            segmentMetadata["url"] = url

            textProcessor.createTextSegment(chunk, segmentMetadata)
        }
    }

    /**
     * Basic HTML text extraction.
     * Removes HTML tags and extracts text content.
     */
    private fun extractTextFromHtml(html: String): String {
        // Simple regex-based HTML tag removal
        // For production, consider using a proper HTML parser like JSoup
        return html
            .replace(Regex("<script[^>]*>.*?</script>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<style[^>]*>.*?</style>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("&nbsp;"), " ")
            .replace(Regex("&[a-z]+;"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

/**
 * Pairs a clean, stored/cited [TextSegment] with the (possibly prefixed) text that should
 * actually be embedded for it — see [ResourceContentProcessor.createSegmentsForFile] and
 * `rag.md` Section 2 for why these two must never be the same object when contextual
 * prefixing is active.
 */
data class IndexableSegment(val clean: TextSegment, val embedInput: TextSegment)
