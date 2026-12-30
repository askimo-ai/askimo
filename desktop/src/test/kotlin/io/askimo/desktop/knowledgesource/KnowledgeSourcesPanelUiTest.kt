/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pins the shared "Knowledge Sources" panel (flat and tree variants) and its indexing progress indicator
 * through their UI, so the header and the indicator can be split into smaller composables safely.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class KnowledgeSourcesPanelUiTest {
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private val folder = LocalFoldersKnowledgeSourceConfig(resourceIdentifier = "/data/docs")
    private val file = LocalFilesKnowledgeSourceConfig(resourceIdentifier = "/data/notes.txt")
    private val url = UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com/page")
    private val otherUrl = UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com/other")

    private fun ComposeUiTest.exists(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.progressBars() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes()

    private fun ComposeUiTest.anyText() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()

    private fun ComposeUiTest.showPanel(
        sources: List<KnowledgeSourceConfig>,
        progress: IndexProgress = IndexProgress(),
        embeddingModelConfigured: Boolean = true,
        onAdd: (() -> Unit)? = null,
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                knowledgeSourcesPanel(
                    key = "k",
                    knowledgeSources = sources,
                    indexProgress = progress,
                    embeddingModelConfigured = embeddingModelConfigured,
                    onShowAddDialog = onAdd,
                    renderItem = { Text("item:${it.resourceIdentifier}") },
                )
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.showTreePanel(
        sources: List<KnowledgeSourceConfig>,
        progress: IndexProgress = IndexProgress(),
        embeddingModelConfigured: Boolean = true,
        onAdd: (() -> Unit)? = null,
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                knowledgeSourcesTreePanel(
                    key = "k",
                    knowledgeSources = sources,
                    indexProgress = progress,
                    indexedPaths = emptySet(),
                    embeddingModelConfigured = embeddingModelConfigured,
                    onShowAddDialog = onAdd,
                )
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.showIndicator(progress: IndexProgress, hasSources: Boolean = true, embeddingModelConfigured: Boolean = true) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    knowledgeSourcesIndexProgressIndicator(
                        indexProgress = progress,
                        hasKnowledgeSources = hasSources,
                        embeddingModelConfigured = embeddingModelConfigured,
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.showChangingProgress(initial: IndexProgress): (IndexProgress) -> Unit {
        var progress by mutableStateOf(initial)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    knowledgeSourcesIndexProgressIndicator(indexProgress = progress, hasKnowledgeSources = true)
                }
            }
        }
        waitForIdle()
        return { next -> runOnIdle { progress = next } }
    }

    private fun ComposeUiTest.fileLine(name: String): String? = onAllNodesWithText(name, substring = true)
        .fetchSemanticsNodes()
        .firstNotNullOfOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }

    private fun seconds(line: String?): Long? = line?.let { Regex("\\((\\d+)s\\)").find(it)?.groupValues?.get(1)?.toLong() }

    // ── header ───────────────────────────────────────────────────────────────

    @Test
    fun `an empty panel is expanded and explains itself`() = runComposeUiTest {
        showPanel(emptyList())

        assertTrue(exists(text("projects.sources.empty.title")))
        assertTrue(exists(text("projects.sources.empty.description")))
        assertFalse(hasDescription(text("projects.sources.collapse")))
        assertFalse(hasDescription(text("projects.sources.expand")))
    }

    @Test
    fun `a panel with sources starts collapsed and shows how many there are`() = runComposeUiTest {
        showPanel(listOf(folder, file, url))

        assertTrue(exists(text("projects.sources.count", 3)))
        assertTrue(hasDescription(text("projects.sources.expand")))
        assertFalse(exists(text("projects.sources.empty.title")))
        assertFalse(exists(text("projects.sources.empty.description")))
        assertFalse(exists("item:${folder.resourceIdentifier}"))
    }

    @Test
    fun `clicking the header expands and collapses the list`() = runComposeUiTest {
        showPanel(listOf(folder))

        onNodeWithText(text("projects.sources.count", 1)).performClick()
        waitForIdle()

        assertTrue(exists("item:${folder.resourceIdentifier}"))
        assertTrue(hasDescription(text("projects.sources.collapse")))
        assertFalse(hasDescription(text("projects.sources.expand")))

        onNodeWithText(text("projects.sources.count", 1)).performClick()
        waitUntil(timeoutMillis = 10_000) { !exists("item:${folder.resourceIdentifier}") }
        assertTrue(hasDescription(text("projects.sources.expand")))
    }

    @Test
    fun `expanded sources are grouped by type in the order the types first appear`() = runComposeUiTest {
        showPanel(listOf(url, folder, file, otherUrl))

        onNodeWithText(text("projects.sources.count", 4)).performClick()
        waitForIdle()

        val titles = listOf(text("projects.sources.type.urls"), text("projects.sources.type.local_folders"), text("projects.sources.type.local_files"))
        titles.forEach { assertEquals(1, onAllNodesWithText(it).fetchSemanticsNodes().size) }
        listOf(url, otherUrl, folder, file).forEach { assertTrue(exists("item:${it.resourceIdentifier}")) }
        val tops = titles.map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        val urlTop = onNodeWithText("item:${url.resourceIdentifier}").fetchSemanticsNode().boundsInRoot.top
        val otherUrlTop = onNodeWithText("item:${otherUrl.resourceIdentifier}").fetchSemanticsNode().boundsInRoot.top
        val folderTop = onNodeWithText("item:${folder.resourceIdentifier}").fetchSemanticsNode().boundsInRoot.top
        assertTrue(urlTop < otherUrlTop && otherUrlTop < folderTop)
    }

    @Test
    fun `a type without sources gets no group`() = runComposeUiTest {
        showPanel(listOf(folder))

        onNodeWithText(text("projects.sources.count", 1)).performClick()
        waitForIdle()

        assertTrue(exists(text("projects.sources.type.local_folders")))
        assertFalse(exists(text("projects.sources.type.local_files")))
        assertFalse(exists(text("projects.sources.type.urls")))
    }

    @Test
    fun `a new key resets the expanded state`() = runComposeUiTest {
        var key by mutableStateOf("a")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                knowledgeSourcesPanel(
                    key = key,
                    knowledgeSources = listOf(folder),
                    indexProgress = IndexProgress(),
                    renderItem = { Text("item:${it.resourceIdentifier}") },
                )
            }
        }
        onNodeWithText(text("projects.sources.count", 1)).performClick()
        waitForIdle()
        assertTrue(exists("item:${folder.resourceIdentifier}"))

        runOnIdle { key = "b" }
        waitUntil(timeoutMillis = 10_000) { !exists("item:${folder.resourceIdentifier}") }

        assertTrue(hasDescription(text("projects.sources.expand")))
    }

    @Test
    fun `the ready badge shows when indexing is ready`() = runComposeUiTest {
        showPanel(listOf(folder), IndexProgress(status = IndexStatus.READY))

        assertTrue(exists(text("project.indexing.ready.label")))
    }

    @Test
    fun `the ready badge shows while watching`() = runComposeUiTest {
        showPanel(listOf(folder), IndexProgress(status = IndexStatus.WATCHING))

        assertTrue(exists(text("project.indexing.ready.label")))
    }

    @Test
    fun `the ready badge stays away while indexing is unfinished`() = runComposeUiTest {
        showPanel(listOf(folder), IndexProgress(status = IndexStatus.INDEXING))

        assertFalse(exists(text("project.indexing.ready.label")))
    }

    @Test
    fun `an empty panel has no ready badge`() = runComposeUiTest {
        showPanel(emptyList(), IndexProgress(status = IndexStatus.READY))

        assertFalse(exists(text("project.indexing.ready.label")))
    }

    @Test
    fun `the guide link is shown on an empty panel`() = runComposeUiTest {
        showPanel(emptyList())

        assertTrue(exists(text("projects.sources.guide")))
    }

    @Test
    fun `the guide link is shown with sources too`() = runComposeUiTest {
        showPanel(listOf(folder))

        assertTrue(exists(text("projects.sources.guide")))
    }

    @Test
    fun `the add button calls its handler`() = runComposeUiTest {
        var added = 0
        showPanel(listOf(folder), onAdd = { added++ })

        onNodeWithContentDescription(text("projects.sources.add.tooltip")).performClick()

        assertEquals(1, added)
    }

    @Test
    fun `without an add handler there is no add button`() = runComposeUiTest {
        showPanel(listOf(folder))

        assertFalse(hasDescription(text("projects.sources.add.tooltip")))
    }

    @Test
    fun `an empty panel also offers the add button`() = runComposeUiTest {
        var added = 0
        showPanel(emptyList(), onAdd = { added++ })

        onNodeWithContentDescription(text("projects.sources.add.tooltip")).performClick()

        assertEquals(1, added)
    }

    @Test
    fun `skipped files are warned about and listed on demand`() = runComposeUiTest {
        showPanel(listOf(folder), IndexProgress(skippedFileNames = listOf("scan.pdf", "photo.pdf")))

        assertTrue(exists("2 file(s) skipped", substring = true))
        assertFalse(exists("• scan.pdf"))

        onNodeWithText("2 file(s) skipped", substring = true).performClick()
        waitForIdle()

        assertTrue(exists("• scan.pdf"))
        assertTrue(exists("• photo.pdf"))
    }

    @Test
    fun `no skipped files means no warning`() = runComposeUiTest {
        showPanel(listOf(folder))

        assertFalse(exists("skipped", substring = true))
    }

    @Test
    fun `the panel shows the indexing progress of its sources`() = runComposeUiTest {
        showPanel(listOf(folder), IndexProgress(status = IndexStatus.NOT_STARTED))

        assertTrue(exists(text("project.indexing.waiting")))
    }

    @Test
    fun `an unconfigured embedding model hides the progress`() = runComposeUiTest {
        showPanel(listOf(folder), IndexProgress(status = IndexStatus.NOT_STARTED), embeddingModelConfigured = false)

        assertFalse(exists(text("project.indexing.waiting")))
    }

    @Test
    fun `an empty panel shows no progress`() = runComposeUiTest {
        showPanel(emptyList(), IndexProgress(status = IndexStatus.NOT_STARTED))

        assertFalse(exists(text("project.indexing.waiting")))
    }

    // ── tree panel ───────────────────────────────────────────────────────────

    @Test
    fun `the tree panel starts collapsed with sources and shows the tree once expanded`() = runComposeUiTest {
        showTreePanel(listOf(url))

        assertTrue(exists(text("projects.sources.count", 1)))
        assertFalse(exists(text("rag.tree.search.placeholder")))

        onNodeWithText(text("projects.sources.count", 1)).performClick()
        waitForIdle()

        assertTrue(hasDescription(text("projects.sources.collapse")))
        assertTrue(exists(url.resourceIdentifier))
    }

    @Test
    fun `an empty tree panel explains itself and has no tree`() = runComposeUiTest {
        showTreePanel(emptyList())

        assertTrue(exists(text("projects.sources.empty.title")))
        assertTrue(exists(text("projects.sources.empty.description")))
        assertFalse(exists(url.resourceIdentifier))
    }

    @Test
    fun `the tree panel shares the header actions and the progress`() = runComposeUiTest {
        var added = 0
        showTreePanel(listOf(url), IndexProgress(status = IndexStatus.QUEUED, blockedByName = "Other"), onAdd = { added++ })

        onNodeWithContentDescription(text("projects.sources.add.tooltip")).performClick()

        assertEquals(1, added)
        assertTrue(exists(text("project.indexing.queued", "Other")))
    }

    @Test
    fun `the tree panel hides the progress without an embedding model`() = runComposeUiTest {
        showTreePanel(listOf(url), IndexProgress(status = IndexStatus.QUEUED), embeddingModelConfigured = false)

        assertFalse(exists(text("project.indexing.waiting")))
    }

    // ── indicator ────────────────────────────────────────────────────────────

    @Test
    fun `the indicator shows nothing without sources`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.NOT_STARTED), hasSources = false)

        assertTrue(anyText().isEmpty())
        assertTrue(progressBars().isEmpty())
    }

    @Test
    fun `the indicator shows nothing without an embedding model`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4), embeddingModelConfigured = false)

        assertTrue(anyText().isEmpty())
        assertTrue(progressBars().isEmpty())
    }

    @Test
    fun `a project that has not started says it is waiting`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.NOT_STARTED))

        assertTrue(exists(text("project.indexing.waiting")))
        assertEquals(1, progressBars().size)
    }

    @Test
    fun `a queued project without a blocker says it is waiting`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.QUEUED))

        assertTrue(exists(text("project.indexing.waiting")))
        assertEquals(1, progressBars().size)
    }

    @Test
    fun `a queued project names the one it waits for`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.QUEUED, blockedByName = "Atlas"))

        assertTrue(exists(text("project.indexing.queued", "Atlas")))
        assertFalse(exists(text("project.indexing.waiting")))
    }

    @Test
    fun `a project that has not started also names its blocker`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.NOT_STARTED, blockedByName = "Atlas"))

        assertTrue(exists(text("project.indexing.queued", "Atlas")))
    }

    @Test
    fun `an indexing project shows its source, counts and percentage`() = runComposeUiTest {
        val progress = IndexProgress(status = IndexStatus.INDEXING, resourceIdentifier = "/data/docs", totalFiles = 4, processedFiles = 1)
        showIndicator(progress)

        assertTrue(exists(text("project.indexing.label", "/data/docs")))
        assertTrue(exists("1 / 4 (${progress.progressPercentFormatted}%)"))
    }

    @Test
    fun `indexing without a source name or a file total shows no text`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING))

        assertTrue(anyText().isEmpty())
    }

    @Test
    fun `indexing with a source name but no file total shows only the name`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, resourceIdentifier = "/data/docs"))

        assertEquals(1, anyText().size)
        assertTrue(exists(text("project.indexing.label", "/data/docs")))
    }

    @Test
    fun `indexing with a file total but no source name shows only the counts`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, processedFiles = 2))

        assertEquals(1, anyText().size)
        assertTrue(exists("2 / 4", substring = true))
    }

    @Test
    fun `indexing with progress shows a determinate bar`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, processedFiles = 1))

        val bar = progressBars().single().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)!!
        assertEquals(0.25f, bar.current, 0.001f)
    }

    @Test
    fun `indexing without progress shows an indeterminate bar`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, processedFiles = 0))

        val bar = progressBars().single().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)!!
        assertEquals(ProgressBarRangeInfo.Indeterminate, bar)
    }

    @Test
    fun `the current file is shown without a time until it has been running`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, currentFile = "a.txt", currentFileElapsedMs = 90_000))

        assertTrue(exists("a.txt"))
    }

    @Test
    fun `no current file means no file line`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4))

        assertFalse(exists(".txt", substring = true))
    }

    @Test
    fun `a file that has been running for a while shows how long`() = runComposeUiTest {
        val base = IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, currentFile = "a.txt")
        val update = showChangingProgress(base)

        update(base.copy(currentFileElapsedMs = 30_000))

        waitUntil(timeoutMillis = 10_000) { (seconds(fileLine("a.txt")) ?: 0) >= 30 }
        assertTrue(seconds(fileLine("a.txt"))!! < 40)
    }

    @Test
    fun `the time never goes backwards when the backend reports less`() = runComposeUiTest {
        val base = IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, currentFile = "a.txt")
        val update = showChangingProgress(base)
        update(base.copy(currentFileElapsedMs = 30_000))
        waitUntil(timeoutMillis = 10_000) { (seconds(fileLine("a.txt")) ?: 0) >= 30 }

        update(base.copy(currentFileElapsedMs = 10_000))
        waitForIdle()

        assertTrue((seconds(fileLine("a.txt")) ?: 0) >= 30)
    }

    @Test
    fun `a new file starts counting from zero again`() = runComposeUiTest {
        val base = IndexProgress(status = IndexStatus.INDEXING, totalFiles = 4, currentFile = "a.txt")
        val update = showChangingProgress(base)
        update(base.copy(currentFileElapsedMs = 30_000))
        waitUntil(timeoutMillis = 10_000) { (seconds(fileLine("a.txt")) ?: 0) >= 30 }

        update(base.copy(currentFile = "b.txt", currentFileElapsedMs = 0))
        waitUntil(timeoutMillis = 10_000) { fileLine("b.txt") != null }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        assertTrue((seconds(fileLine("b.txt")) ?: 0) < 5)
        assertNull(fileLine("a.txt"))
    }

    @Test
    fun `the elapsed suffix appears only after a full second`() {
        assertEquals("", fileElapsedSuffix(0))
        assertEquals("", fileElapsedSuffix(999))
        assertEquals(" (${LocalizationManager.formatNumber(1L)}s)", fileElapsedSuffix(1000))
        assertEquals(" (${LocalizationManager.formatNumber(12L)}s)", fileElapsedSuffix(12_999))
    }

    @Test
    fun `a failed run shows the error`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.FAILED, error = "disk full"))

        assertTrue(exists("disk full"))
        assertFalse(exists(text("project.indexing.failed")))
    }

    @Test
    fun `a failed run without a message shows the standard one`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.FAILED))

        assertTrue(exists(text("project.indexing.failed")))
    }

    @Test
    fun `a ready project shows no indicator`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.READY, totalFiles = 4, processedFiles = 4, resourceIdentifier = "/data/docs"))

        assertTrue(progressBars().isEmpty())
        assertTrue(anyText().isEmpty())
    }

    @Test
    fun `a watching project shows no indicator`() = runComposeUiTest {
        showIndicator(IndexProgress(status = IndexStatus.WATCHING, totalFiles = 4, processedFiles = 4, resourceIdentifier = "/data/docs"))

        assertTrue(progressBars().isEmpty())
        assertTrue(anyText().isEmpty())
    }
}
