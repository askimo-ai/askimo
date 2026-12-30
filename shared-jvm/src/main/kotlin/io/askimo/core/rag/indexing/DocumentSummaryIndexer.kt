/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import dev.langchain4j.model.embedding.EmbeddingModel
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.logging.logger
import io.askimo.core.rag.DocumentSummaryStore
import io.askimo.core.rag.RagUtils
import io.askimo.core.rag.indexing.splitter.ChunkSourceTypeResolver
import kotlinx.coroutines.CancellationException
import java.nio.file.Path

/**
 * Ties [DocumentSummarizer] and [io.askimo.core.rag.DocumentSummaryStore] together for the
 * coordinators (`rag.md` Sections 1b + 2): one summarization call per (re-)indexed document,
 * reused both for Tier 1's own index and, when `contextualChunkSummaries` is enabled, as the
 * prefix baked into that document's chunk embeddings — never summarized twice.
 *
 * A no-op when both `documentSummaryIndexEnabled` and `contextualChunkSummaries` are off, so
 * disabling the feature costs nothing at indexing time. Also a no-op for any file whose extension
 * isn't in [DOCUMENT_EXT] (see companion object): Tier 1 is deliberately **allowlist-based**
 * rather than excluding just [io.askimo.core.rag.indexing.splitter.ChunkSourceType.CODE], because
 * the non-prose universe is bigger than "code" — config/data files (yaml, json, xml, properties,
 * toml, gradle) and scripts (sh, groovy) summarize just as poorly as source code (one whole-file
 * summary over a handful of unrelated key-value pairs or statements is vague and unhelpful for
 * Tier 1's boost/injection step), and chasing every such extension as a growing blocklist is
 * fragile. An allowlist of genuine prose/document types is simpler and self-documenting. Office
 * formats (docx/pptx/xlsx) ARE included: Tika (via `LocalFileContentExtractor`) already extracts
 * their text, so a whole-document summary is just as meaningful for them as for markdown/PDF.
 */
class DocumentSummaryIndexer(
    private val containerId: String,
    private val embeddingModel: EmbeddingModel,
    appContext: AppContext,
) {
    private val log = logger<DocumentSummaryIndexer>()
    private val ragConfig get() = AppConfig.rag
    private val summarizer by lazy { DocumentSummarizer(appContext.createUtilityClient()) }
    private val store by lazy { RagUtils.getDocumentSummaryStore(containerId, embeddingModel) }

    /**
     * Only called by coordinators for files that are actually being (re-)chunked — i.e. already
     * known-changed, so there's no unchanged-file case to special-case here (an unindexed/unseen
     * file is "changed" by definition). Returns the generated summary text (for the caller to
     * optionally thread into [ResourceContentProcessor.createSegmentsForFile]'s
     * `documentSummary` parameter), or null if the feature is disabled, the file's extension isn't
     * in [DOCUMENT_EXT] (see class doc), or summarization fails.
     */
    suspend fun indexIfEnabled(filePath: Path, fullText: String): String? {
        if (shouldSkip(filePath.fileName.toString(), ragConfig.isDocumentSummaryIndexEnabled, ragConfig.useContextualChunkSummaries)) return null

        return try {
            val fileName = filePath.fileName.toString()
            val summary = summarizer.summarize(fileName, fullText)
            if (ragConfig.isDocumentSummaryIndexEnabled) {
                store.upsert(
                    embeddingModel = embeddingModel,
                    filePath = filePath,
                    fileName = fileName,
                    summaryText = summary,
                    contentHash = DocumentSummaryStore.hashOf(fullText),
                )
            }
            summary
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Document summary indexing failed for {}: {}", filePath.fileName, e.message)
            null
        }
    }

    /** Removes the Tier-1 summary for a deleted/removed file. */
    fun removeFile(filePath: Path) {
        if (ragConfig.isDocumentSummaryIndexEnabled) store.remove(filePath)
    }

    /** Removes every Tier-1 summary under [dirPrefix] (a knowledge source being cleared/removed). */
    fun removeDirectory(dirPrefix: Path) {
        if (ragConfig.isDocumentSummaryIndexEnabled) store.removeDirectory(dirPrefix)
    }

    companion object {
        /** Extensions worth generating a whole-file LLM summary for — real prose/document
         * content where a 2-4 sentence overview is a meaningful routing signal. Deliberately an
         * allowlist (see class doc) rather than excluding [ChunkSourceType.CODE][io.askimo.core.rag.indexing.splitter.ChunkSourceType.CODE]:
         * config/data/script files (yaml, json, xml, properties, toml, gradle, sh) are just as
         * poor a fit for whole-file summarization as source code, so they're excluded too.
         */
        internal val DOCUMENT_EXT = setOf("md", "markdown", "mdx", "txt", "pdf", "docx", "xlsx", "pptx")

        /**
         * Pure decision logic for [indexIfEnabled], split out so it's testable without
         * constructing a [DocumentSummaryIndexer] (which needs a real [AppContext]/
         * [EmbeddingModel]/JVector store — all untouched by this check, since it's evaluated
         * before [summarizer]/[store] are ever accessed).
         */
        internal fun shouldSkip(fileName: String, documentSummaryIndexEnabled: Boolean, contextualChunkSummaries: Boolean): Boolean = (!documentSummaryIndexEnabled && !contextualChunkSummaries) ||
            ChunkSourceTypeResolver.extensionOf(fileName) !in DOCUMENT_EXT
    }
}
