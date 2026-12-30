/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.state

import io.askimo.core.db.AbstractRepository
import io.askimo.core.db.DatabaseManager
import kotlin.time.Clock

/**
 * Tracks the single Tier-1 [io.askimo.core.rag.DocumentSummaryStore] embedding ID generated for
 * each (containerId, filePath), so a stale summary can be removed before a new one is written
 * when a file is re-indexed (JVector has no filter-based `removeAll`, so a tracked ID is the
 * only reliable way to clean up on re-index — see `rag.md` Section 1b).
 */
class DocumentSummaryRepository internal constructor(
    databaseManager: DatabaseManager = DatabaseManager.getInstance(),
) : AbstractRepository(databaseManager) {

    private val queries get() = db.documentSummariesQueries

    /** Existing summary-embedding ID + content hash for [filePath], if one was ever indexed. */
    fun getSummary(containerId: String, filePath: String): DocumentSummaryRecord? = queries.selectByFile(containerId, filePath).executeAsOneOrNull()
        ?.let { DocumentSummaryRecord(it.summary_embedding_id, it.content_hash) }

    /** Upserts the summary-embedding ID tracked for [filePath] (replaces any previous row). */
    fun saveSummary(
        containerId: String,
        filePath: String,
        summaryEmbeddingId: String,
        contentHash: String,
    ) {
        queries.upsertSummary(
            containerId = containerId,
            filePath = filePath,
            summaryEmbeddingId = summaryEmbeddingId,
            contentHash = contentHash,
            createdAt = Clock.System.now(),
        )
    }

    fun removeSummary(containerId: String, filePath: String) {
        queries.deleteByFile(containerId, filePath)
    }

    /** All (filePath, summaryEmbeddingId) pairs under [dirPrefix], for directory-scoped removal. */
    fun getSummariesUnderPrefix(containerId: String, dirPrefix: String): List<DocumentSummaryPathRecord> = queries.selectByPrefix(containerId, "$dirPrefix%").executeAsList()
        .map { DocumentSummaryPathRecord(it.file_path, it.summary_embedding_id) }

    fun removeByPrefix(containerId: String, dirPrefix: String) {
        queries.deleteByPrefix(containerId, "$dirPrefix%")
    }

    fun removeAllForContainer(containerId: String) {
        queries.deleteAllByContainer(containerId)
    }
}

data class DocumentSummaryRecord(
    val summaryEmbeddingId: String,
    val contentHash: String,
)

data class DocumentSummaryPathRecord(
    val filePath: String,
    val summaryEmbeddingId: String,
)
