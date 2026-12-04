/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DocumentSummaryIndexerTest {

    @Test
    fun `skips when both documentSummaryIndexEnabled and contextualChunkSummaries are off`() {
        assertTrue(DocumentSummaryIndexer.shouldSkip("README.md", documentSummaryIndexEnabled = false, contextualChunkSummaries = false))
    }

    @Test
    fun `does not skip an allowlisted document file when either flag is on`() {
        assertFalse(DocumentSummaryIndexer.shouldSkip("README.md", documentSummaryIndexEnabled = true, contextualChunkSummaries = false))
        assertFalse(DocumentSummaryIndexer.shouldSkip("README.md", documentSummaryIndexEnabled = false, contextualChunkSummaries = true))
        assertFalse(DocumentSummaryIndexer.shouldSkip("spec.pdf", documentSummaryIndexEnabled = true, contextualChunkSummaries = false))
        assertFalse(DocumentSummaryIndexer.shouldSkip("notes.txt", documentSummaryIndexEnabled = true, contextualChunkSummaries = false))
    }

    @Test
    fun `does not skip office document formats (Tika-extracted) when either flag is on`() {
        assertFalse(DocumentSummaryIndexer.shouldSkip("report.docx", documentSummaryIndexEnabled = true, contextualChunkSummaries = false))
        assertFalse(DocumentSummaryIndexer.shouldSkip("budget.xlsx", documentSummaryIndexEnabled = true, contextualChunkSummaries = false))
        assertFalse(DocumentSummaryIndexer.shouldSkip("deck.pptx", documentSummaryIndexEnabled = false, contextualChunkSummaries = true))
    }

    @Test
    fun `always skips a CODE file, regardless of config`() {
        assertTrue(DocumentSummaryIndexer.shouldSkip("Main.kt", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("app.py", documentSummaryIndexEnabled = true, contextualChunkSummaries = false))
        assertTrue(DocumentSummaryIndexer.shouldSkip("server.go", documentSummaryIndexEnabled = false, contextualChunkSummaries = true))
    }

    @Test
    fun `always skips config, data and script files not in the DOCUMENT_EXT allowlist`() {
        assertTrue(DocumentSummaryIndexer.shouldSkip("application.yaml", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("values.yml", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("package.json", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("pom.xml", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("app.properties", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("gradle.properties", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
        assertTrue(DocumentSummaryIndexer.shouldSkip("deploy.sh", documentSummaryIndexEnabled = true, contextualChunkSummaries = true))
    }
}
