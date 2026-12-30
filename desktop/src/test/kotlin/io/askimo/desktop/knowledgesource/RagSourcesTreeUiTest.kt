/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.rag.state.IndexStateManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * Pins the knowledge-source tree (tree mode, search mode, chat selection bar and the folder, file and URL
 * context menus) through its UI, so its rows can be split into smaller composables safely.
 *
 * "Open" and "Copy" menu items are only checked for presence, never clicked: they would open an external
 * application or overwrite the developer's clipboard.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class RagSourcesTreeUiTest {
    private companion object {
        const val ICON_AREA_WIDTH_PX = 30
        const val ICON_MIN_PIXELS = 20
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private class Recorder {
        var selectedNode by mutableStateOf<TreeNode?>(null)
        val selected = mutableListOf<TreeNode>()
        val removed = mutableListOf<KnowledgeSourceConfig>()
        val chatAdds = mutableListOf<List<String>>()
        val watchToggles = mutableListOf<Pair<LocalFoldersKnowledgeSourceConfig, Boolean>>()
    }

    private class Fixture(val root: File) {
        val docs = File(root, "docs").apply { mkdirs() }
        val alpha = File(docs, "alpha.txt").apply { writeText("a") }
        val beta = File(docs, "beta.md").apply { writeText("b") }
        val sub = File(docs, "sub").apply { mkdirs() }
        val gamma = File(sub, "gamma.txt").apply { writeText("g") }
        val deep = File(sub, "deep").apply { mkdirs() }
        val delta = File(deep, "delta.txt").apply { writeText("d") }
        val notes = File(root, "notes.txt").apply { writeText("n") }

        val docsSource = LocalFoldersKnowledgeSourceConfig(resourceIdentifier = docs.absolutePath)
        val notesSource = LocalFilesKnowledgeSourceConfig(resourceIdentifier = notes.absolutePath)
        val urlSource = UrlKnowledgeSourceConfig(resourceIdentifier = "https://example.com/page")
        val all: List<KnowledgeSourceConfig> = listOf(docsSource, notesSource, urlSource)
    }

    private fun fixture(tempDir: Path) = Fixture(tempDir.toFile())

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.countDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().size

    private fun ComposeUiTest.top(text: String) = onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    private fun ComposeUiTest.left(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left

    private fun ComposeUiTest.show(
        sources: List<KnowledgeSourceConfig>,
        indexedPaths: Set<String> = emptySet(),
        withChat: Boolean = false,
        withWatch: Boolean = false,
    ): Recorder {
        val recorder = Recorder()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                ragSourcesTree(
                    sources = sources,
                    indexedPaths = indexedPaths,
                    selectedNode = recorder.selectedNode,
                    modifier = Modifier.fillMaxSize(),
                    onNodeSelected = { node -> node?.let { recorder.selected += it } },
                    onRemove = { recorder.removed += it },
                    onAddToChat = if (withChat) { paths -> recorder.chatAdds += paths } else null,
                    onWatchToggle = if (withWatch) { source, checked -> recorder.watchToggles += source to checked } else null,
                )
            }
        }
        waitForIdle()
        return recorder
    }

    // The search box shows the typed query, so a row that is named like the query needs the box filtered out.
    private fun ComposeUiTest.row(text: String) = onNode(hasText(text).and(hasSetTextAction().not()))

    // A hovered row opens a tooltip that covers the rows below it, so the pointer leaves before the next click.
    private fun ComposeUiTest.movePointerAway() {
        onAllNodes(isRoot())[0].performMouseInput { moveTo(Offset(1f, 1f)) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    // Files and search results also react to a double click, so their single click only lands after its timeout.
    private fun ComposeUiTest.clickRow(text: String) {
        movePointerAway()
        row(text).performMouseInput { click() }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun ComposeUiTest.rightClickRow(text: String) {
        movePointerAway()
        row(text).performMouseInput { rightClick() }
        waitForIdle()
    }

    private fun ComposeUiTest.search(query: String) {
        onNode(hasSetTextAction()).performTextInput(query)
        waitForIdle()
    }

    private fun ComposeUiTest.awaitText(text: String) = waitUntil(timeoutMillis = 15_000) { exists(text) }

    private fun ComposeUiTest.selectAt(index: Int) {
        onAllNodesWithContentDescription(text("rag.tree.chat.select"))[index].performClick()
        waitForIdle()
    }

    // The status icon has no semantics and its tooltip is hidden behind the row tooltip, so it is read from the pixels at
    // the end of the row: indexed paints a dark check circle, not indexed a warning colored ring.
    private fun ComposeUiTest.statusIconIsIndexed(rowText: String): Boolean {
        val pixels = row(rowText).captureToImage().toPixelMap()
        val iconColumns = pixels.width - ICON_AREA_WIDTH_PX until pixels.width
        val colors = iconColumns.flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }
        val darkPixels = colors.count { it.alpha > 0.9f && it.red < 0.4f && it.green < 0.4f && it.blue < 0.4f }
        val warningPixels = colors.count { it.alpha > 0.4f && it.red > 0.5f && it.green < 0.3f }
        val looksIndexed = darkPixels > ICON_MIN_PIXELS
        val looksNotIndexed = warningPixels > ICON_MIN_PIXELS
        assertTrue(looksIndexed != looksNotIndexed, "unrecognised status icon: dark=$darkPixels warning=$warningPixels")
        return looksIndexed
    }

    // The row background shows in the end padding, away from the rounded corners, the match highlight and the status icon.
    private fun ComposeUiTest.rowBackground(rowText: String) = row(rowText).captureToImage().toPixelMap().let { it[it.width - 1, it.height / 2] }

    private fun ComposeUiTest.highlight(fileName: String) = row(fileName).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.Text)!!.first { it.text == fileName }.spanStyles.singleOrNull()

    // ── tree mode ────────────────────────────────────────────────────────────

    @Test
    fun `sources are listed collapsed with their names`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        assertTrue(exists("docs"))
        assertTrue(exists("notes.txt"))
        assertTrue(exists("https://example.com/page"))
        assertTrue(hasDescription(text("rag.tree.expand")))
        assertFalse(hasDescription(text("rag.tree.collapse")))
        assertFalse(exists("alpha.txt"))
    }

    @Test
    fun `clicking a folder expands it showing sub-folders first and then files by name`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        File(f.docs, "Zeta.txt").writeText("z")
        File(f.docs, "aardvark.txt").writeText("a")
        val recorder = show(f.all)

        clickRow("docs")

        assertTrue(hasDescription(text("rag.tree.collapse")))
        val order = listOf("sub", "aardvark.txt", "alpha.txt", "beta.md", "Zeta.txt").map { top(it) }
        assertEquals(order.sorted(), order)
        assertEquals(listOf<TreeNode>(FolderTreeNode(path = f.docs.absolutePath, source = f.docsSource)), recorder.selected)
    }

    @Test
    fun `clicking an expanded folder collapses it again`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        clickRow("docs")
        assertTrue(exists("alpha.txt"))

        clickRow("docs")

        assertFalse(exists("alpha.txt"))
        assertTrue(hasDescription(text("rag.tree.expand")))
    }

    @Test
    fun `nested folders expand independently and are indented one level deeper`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        clickRow("docs")
        clickRow("sub")

        assertTrue(exists("gamma.txt"))
        assertTrue(exists("deep"))
        assertFalse(exists("delta.txt"))
        assertEquals(16f * density.density, left("gamma.txt") - left("alpha.txt"), 0.5f)
        assertEquals(16f * density.density, left("sub") - left("docs"), 0.5f)

        clickRow("deep")
        assertTrue(exists("delta.txt"))
        assertTrue(exists("alpha.txt"))
    }

    @Test
    fun `a file name starts 4 dp before the name of a sibling folder`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        clickRow("docs")

        assertEquals(4f * density.density, left("sub") - left("alpha.txt"), 0.5f)
    }

    @Test
    fun `clicking folders files and urls selects matching nodes`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)
        clickRow("docs")

        clickRow("notes.txt")
        clickRow("alpha.txt")
        clickRow("https://example.com/page")

        assertEquals(
            listOf<TreeNode>(
                FolderTreeNode(path = f.docs.absolutePath, source = f.docsSource),
                FileTreeNode(path = f.notes.absolutePath, source = f.notesSource),
                FileTreeNode(path = f.alpha.absolutePath, source = LocalFilesKnowledgeSourceConfig(f.alpha.absolutePath)),
                UrlTreeNode(url = f.urlSource.resourceIdentifier, source = f.urlSource),
            ),
            recorder.selected,
        )
    }

    @Test
    fun `a missing folder expands to nothing`(@TempDir tempDir: Path) = runComposeUiTest {
        val missing = LocalFoldersKnowledgeSourceConfig(resourceIdentifier = File(tempDir.toFile(), "gone").absolutePath)
        show(listOf(missing))

        clickRow("gone")

        assertTrue(hasDescription(text("rag.tree.collapse")))
    }

    @Test
    fun `an expanded folder stays expanded after a search`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        clickRow("docs")

        search("alp")
        awaitText(text("rag.tree.search.results.count", 1))
        onNodeWithContentDescription(text("rag.tree.search.clear")).performClick()
        waitForIdle()

        assertTrue(exists("alpha.txt"))
        assertTrue(hasDescription(text("rag.tree.collapse")))
    }

    // ── row background ───────────────────────────────────────────────────────

    @Test
    fun `a selected folder, file or url row is painted apart from the plain row`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)
        val selectable = mapOf<String, TreeNode>(
            "docs" to treeNodeFor(f.docsSource),
            "notes.txt" to treeNodeFor(f.notesSource),
            "https://example.com/page" to treeNodeFor(f.urlSource),
        )

        selectable.forEach { (rowText, node) ->
            val plain = rowBackground(rowText)
            runOnIdle { recorder.selectedNode = node }
            waitForIdle()
            assertNotEquals(plain, rowBackground(rowText), "selected $rowText")
            runOnIdle { recorder.selectedNode = null }
            waitForIdle()
            assertEquals(plain, rowBackground(rowText), "deselected $rowText")
        }
    }

    @Test
    fun `a file chosen for chat is painted apart from a plain and from a selected row`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all, withChat = true)
        val plain = rowBackground("notes.txt")
        runOnIdle { recorder.selectedNode = treeNodeFor(f.notesSource) }
        waitForIdle()
        val selected = rowBackground("notes.txt")
        runOnIdle { recorder.selectedNode = null }

        selectAt(0)
        val chosen = rowBackground("notes.txt")

        assertNotEquals(plain, chosen)
        assertNotEquals(selected, chosen)
        runOnIdle { recorder.selectedNode = treeNodeFor(f.notesSource) }
        waitForIdle()
        assertEquals(chosen, rowBackground("notes.txt"))
    }

    @Test
    fun `a selected search result is painted apart from the others`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)
        search("a.txt")
        awaitText(text("rag.tree.search.results.count", 3))
        val plain = rowBackground("alpha.txt")

        runOnIdle { recorder.selectedNode = FileTreeNode(f.alpha.absolutePath, LocalFilesKnowledgeSourceConfig(f.alpha.absolutePath)) }
        waitForIdle()

        assertNotEquals(plain, rowBackground("alpha.txt"))
        assertEquals(plain, rowBackground("gamma.txt"))
    }

    // ── watch checkbox ───────────────────────────────────────────────────────

    @Test
    fun `a top level folder offers a watch checkbox that reports the new state`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all, withWatch = true)

        val checkbox = onAllNodes(isToggleable())
        assertEquals(1, checkbox.fetchSemanticsNodes().size)
        assertEquals(ToggleableState.On, checkbox[0].fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        checkbox[0].performClick()

        assertEquals(listOf(f.docsSource to false), recorder.watchToggles)
    }

    @Test
    fun `the watch checkbox reflects a folder that is not watched`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(listOf(f.docsSource.copy(shouldWatchForChanges = false)), withWatch = true)

        val state = onAllNodes(isToggleable())[0].fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState)

        assertEquals(ToggleableState.Off, state)
    }

    @Test
    fun `nested folders have no watch checkbox`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withWatch = true)
        clickRow("docs")

        assertTrue(exists("sub"))
        assertEquals(1, onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    @Test
    fun `without a watch handler there is no checkbox`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        assertEquals(0, onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    // ── chat selection ───────────────────────────────────────────────────────

    @Test
    fun `without an add to chat handler there are no selection buttons`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        clickRow("docs")

        assertFalse(hasDescription(text("rag.tree.chat.select")))
    }

    @Test
    fun `only files get a select button`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withChat = true)
        assertEquals(1, countDescription(text("rag.tree.chat.select")))

        clickRow("docs")

        assertEquals(1 + 2, countDescription(text("rag.tree.chat.select")))
    }

    @Test
    fun `selecting files fills a bar that counts and can clear them`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withChat = true)
        clickRow("docs")
        assertFalse(exists(text("rag.tree.chat.clear")))

        selectAt(0)
        assertTrue(exists(text("rag.tree.chat.selected", 1)))
        assertEquals(1, countDescription(text("rag.tree.chat.deselect")))

        selectAt(0)
        assertTrue(exists(text("rag.tree.chat.selected", 2)))

        onNodeWithText(text("rag.tree.chat.clear")).performClick()
        waitForIdle()

        assertFalse(exists(text("rag.tree.chat.clear")))
        assertEquals(3, countDescription(text("rag.tree.chat.select")))
        assertFalse(hasDescription(text("rag.tree.chat.deselect")))
    }

    @Test
    fun `deselecting a file removes it from the bar`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withChat = true)
        selectAt(0)
        assertTrue(exists(text("rag.tree.chat.selected", 1)))

        onNodeWithContentDescription(text("rag.tree.chat.deselect")).performClick()
        waitForIdle()

        assertFalse(exists(text("rag.tree.chat.clear")))
    }

    @Test
    fun `adding to chat hands over the selected paths and empties the selection`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all, withChat = true)
        clickRow("docs")
        selectAt(0)
        selectAt(0)

        onNodeWithText(text("rag.tree.chat.add")).performClick()
        waitForIdle()

        assertEquals(1, recorder.chatAdds.size)
        assertEquals(2, recorder.chatAdds.single().size)
        assertEquals(setOf(f.alpha.absolutePath, f.beta.absolutePath), recorder.chatAdds.single().toSet())
        assertFalse(exists(text("rag.tree.chat.clear")))
        assertFalse(hasDescription(text("rag.tree.chat.deselect")))
    }

    // ── status icons ─────────────────────────────────────────────────────────

    @Test
    fun `a file in the indexed set shows the indexed icon`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, indexedPaths = setOf(IndexStateManager.normalizePathKey(f.notes.absolutePath)))

        assertTrue(statusIconIsIndexed("notes.txt"))
    }

    @Test
    fun `a file outside the indexed set shows the not indexed icon`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        assertFalse(statusIconIsIndexed("notes.txt"))
    }

    @Test
    fun `an expanded file is judged on its own path`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, indexedPaths = setOf(IndexStateManager.normalizePathKey(f.alpha.absolutePath)))
        clickRow("docs")

        assertTrue(statusIconIsIndexed("alpha.txt"))
        assertFalse(statusIconIsIndexed("beta.md"))
        assertFalse(statusIconIsIndexed("notes.txt"))
    }

    // ── context menus ────────────────────────────────────────────────────────

    @Test
    fun `a folder menu offers open, copy and remove and removing reports the source`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)

        rightClickRow("docs")

        val labels = listOf("rag.tree.folder.open", "rag.tree.folder.copy.path", "rag.tree.remove").map { text(it) }
        labels.forEach { assertTrue(exists(it)) }
        val order = labels.map { top(it) }
        assertEquals(order.sorted(), order)

        onNodeWithText(text("rag.tree.remove")).performClick()
        waitForIdle()

        assertEquals(listOf<KnowledgeSourceConfig>(f.docsSource), recorder.removed)
        assertFalse(exists(text("rag.tree.folder.open")))
    }

    @Test
    fun `a nested folder removes with its own default source`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)
        clickRow("docs")

        rightClickRow("sub")
        onNodeWithText(text("rag.tree.remove")).performClick()
        waitForIdle()

        assertEquals(listOf<KnowledgeSourceConfig>(LocalFoldersKnowledgeSourceConfig(f.sub.absolutePath)), recorder.removed)
    }

    @Test
    fun `a file menu without chat offers preview, open, open folder, copy and remove`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)

        rightClickRow("notes.txt")

        val labels = listOf("rag.tree.file.preview", "rag.tree.file.open", "rag.tree.file.open.folder", "rag.tree.file.copy.path", "rag.tree.remove").map { text(it) }
        labels.forEach { assertTrue(exists(it)) }
        val order = labels.map { top(it) }
        assertEquals(order.sorted(), order)
        assertFalse(exists(text("rag.tree.chat.select")))

        onNodeWithText(text("rag.tree.file.preview")).performClick()
        waitForIdle()

        assertEquals(listOf<TreeNode>(FileTreeNode(f.notes.absolutePath, f.notesSource)), recorder.selected)
        assertFalse(exists(text("rag.tree.file.open")))
    }

    @Test
    fun `a file menu removes the file source`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)

        rightClickRow("notes.txt")
        onNodeWithText(text("rag.tree.remove")).performClick()
        waitForIdle()

        assertEquals(listOf<KnowledgeSourceConfig>(f.notesSource), recorder.removed)
        assertFalse(exists(text("rag.tree.file.open")))
    }

    @Test
    fun `a file menu with chat starts with a select item that adds the file`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withChat = true)

        rightClickRow("notes.txt")

        assertTrue(top(text("rag.tree.chat.select")) < top(text("rag.tree.file.preview")))
        onNodeWithText(text("rag.tree.chat.select")).performClick()
        waitForIdle()

        assertTrue(exists(text("rag.tree.chat.selected", 1)))
        assertFalse(exists(text("rag.tree.file.preview")))
    }

    @Test
    fun `a selected file offers deselect in its menu`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withChat = true)
        selectAt(0)

        rightClickRow("notes.txt")

        assertTrue(exists(text("rag.tree.chat.deselect")))
        assertTrue(exists(text("rag.tree.file.preview")))
        onNodeWithText(text("rag.tree.chat.deselect")).performClick()
        waitForIdle()

        assertFalse(exists(text("rag.tree.chat.selected", 1)))
        assertFalse(hasDescription(text("rag.tree.chat.deselect")))
        assertFalse(exists(text("rag.tree.file.preview")))
    }

    @Test
    fun `a url menu offers open, copy and remove and removing reports the source`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)

        rightClickRow("https://example.com/page")

        val labels = listOf("rag.tree.url.open", "rag.tree.url.copy", "rag.tree.remove").map { text(it) }
        labels.forEach { assertTrue(exists(it)) }
        val order = labels.map { top(it) }
        assertEquals(order.sorted(), order)

        onNodeWithText(text("rag.tree.remove")).performClick()
        waitForIdle()

        assertEquals(listOf<KnowledgeSourceConfig>(f.urlSource), recorder.removed)
        assertFalse(exists(text("rag.tree.url.open")))
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    fun `typing searches file names of every folder level`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("a.txt")

        awaitText(text("rag.tree.search.results.count", 3))
        assertTrue(exists("alpha.txt"))
        assertTrue(exists("gamma.txt"))
        assertTrue(exists("delta.txt"))
        assertFalse(exists("beta.md"))
        assertFalse(exists("docs"))
    }

    @Test
    fun `the search ignores case`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("ALPHA")

        awaitText(text("rag.tree.search.results.count", 1))
        assertTrue(exists("alpha.txt"))
    }

    @Test
    fun `the search trims blanks around the query`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("  alpha ")

        awaitText(text("rag.tree.search.results.count", 1))
        val highlighted = highlight("alpha.txt")!!
        assertEquals(0, highlighted.start)
        assertEquals(5, highlighted.end)
    }

    @Test
    fun `the search matches names only and never the folders it walks`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("docs")

        awaitText(text("rag.tree.search.no.results"))
    }

    @Test
    fun `a search without matches says so`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("zzz")

        awaitText(text("rag.tree.search.no.results"))
        assertFalse(exists("docs"))
    }

    @Test
    fun `a blank query finds nothing`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("   ")

        awaitText(text("rag.tree.search.no.results"))
        assertFalse(exists("docs"))
    }

    @Test
    fun `folders are found too and show their parent`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("deep")

        awaitText(text("rag.tree.search.results.count", 1))
        assertTrue(exists(f.sub.absolutePath))
        assertFalse(hasDescription(text("rag.tree.chat.select")))
    }

    @Test
    fun `single files are searchable and show their parent`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("notes")

        awaitText(text("rag.tree.search.results.count", 1))
        assertTrue(exists(f.root.absolutePath))
    }

    @Test
    fun `the match inside a file name is highlighted`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("LPH")

        awaitText(text("rag.tree.search.results.count", 1))
        val highlighted = highlight("alpha.txt")!!
        assertEquals(1, highlighted.start)
        assertEquals(4, highlighted.end)
    }

    @Test
    fun `a match covering the whole name is highlighted`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        search("alpha.txt")

        awaitText(text("rag.tree.search.results.count", 1))
        val highlighted = highlight("alpha.txt")!!
        assertEquals(0, highlighted.start)
        assertEquals(9, highlighted.end)
    }

    @Test
    fun `clearing the search returns to the tree`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        search("alpha")
        awaitText(text("rag.tree.search.results.count", 1))

        onNodeWithContentDescription(text("rag.tree.search.clear")).performClick()
        waitForIdle()

        assertTrue(exists("docs"))
        assertFalse(hasDescription(text("rag.tree.search.clear")))
        assertFalse(exists(text("rag.tree.search.results.count", 1)))
    }

    @Test
    fun `the clear button only exists while there is a query`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)

        assertFalse(hasDescription(text("rag.tree.search.clear")))
        search("a")
        assertTrue(hasDescription(text("rag.tree.search.clear")))
    }

    @Test
    fun `the results header caps at 200`(@TempDir tempDir: Path) = runComposeUiTest {
        val many = File(tempDir.toFile(), "many").apply { mkdirs() }
        repeat(205) { File(many, "file$it.txt").writeText("x") }
        show(listOf(LocalFoldersKnowledgeSourceConfig(many.absolutePath)))

        search("file")

        awaitText(text("rag.tree.search.results.capped", 200))
    }

    @Test
    fun `fewer results than the cap show their count`(@TempDir tempDir: Path) = runComposeUiTest {
        val many = File(tempDir.toFile(), "many").apply { mkdirs() }
        repeat(199) { File(many, "file$it.txt").writeText("x") }
        show(listOf(LocalFoldersKnowledgeSourceConfig(many.absolutePath)))

        search("file")

        awaitText(text("rag.tree.search.results.count", 199))
    }

    @Test
    fun `exactly the cap counts as capped`(@TempDir tempDir: Path) = runComposeUiTest {
        val many = File(tempDir.toFile(), "many").apply { mkdirs() }
        repeat(200) { File(many, "file$it.txt").writeText("x") }
        show(listOf(LocalFoldersKnowledgeSourceConfig(many.absolutePath)))

        search("file")

        awaitText(text("rag.tree.search.results.capped", 200))
    }

    @Test
    fun `a file result click selects a file node`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)
        search("a.txt")
        awaitText(text("rag.tree.search.results.count", 3))

        clickRow("alpha.txt")

        assertEquals(
            listOf<TreeNode>(FileTreeNode(f.alpha.absolutePath, LocalFilesKnowledgeSourceConfig(f.alpha.absolutePath))),
            recorder.selected,
        )
    }

    @Test
    fun `a folder result click selects a folder node`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all)
        search("deep")
        awaitText(text("rag.tree.search.results.count", 1))

        clickRow("deep")

        assertEquals(
            listOf<TreeNode>(FolderTreeNode(f.deep.absolutePath, LocalFoldersKnowledgeSourceConfig(f.deep.absolutePath))),
            recorder.selected,
        )
    }

    @Test
    fun `folder results have no select button`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, withChat = true)
        search("deep")
        awaitText(text("rag.tree.search.results.count", 1))

        assertFalse(hasDescription(text("rag.tree.chat.select")))
    }

    @Test
    fun `search results offer chat selection for files and share it with the tree`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val recorder = show(f.all, withChat = true)
        search("a.txt")
        awaitText(text("rag.tree.search.results.count", 3))
        assertEquals(3, countDescription(text("rag.tree.chat.select")))

        selectAt(0)
        assertTrue(exists(text("rag.tree.chat.selected", 1)))
        assertEquals(1, countDescription(text("rag.tree.chat.deselect")))

        onNodeWithContentDescription(text("rag.tree.chat.deselect")).performClick()
        waitForIdle()
        assertFalse(exists(text("rag.tree.chat.selected", 1)))

        selectAt(0)
        onNodeWithContentDescription(text("rag.tree.search.clear")).performClick()
        waitForIdle()

        assertTrue(exists("docs"))
        assertTrue(exists(text("rag.tree.chat.selected", 1)))
        onNodeWithText(text("rag.tree.chat.add")).performClick()
        waitForIdle()
        assertEquals(1, recorder.chatAdds.single().size)
    }

    @Test
    fun `a search result in the indexed set shows the indexed icon`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all, indexedPaths = setOf(IndexStateManager.normalizePathKey(f.alpha.absolutePath)))
        search("alpha")
        awaitText(text("rag.tree.search.results.count", 1))

        assertTrue(statusIconIsIndexed("alpha.txt"))
    }

    @Test
    fun `a search result outside the indexed set shows the not indexed icon`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        search("alpha")
        awaitText(text("rag.tree.search.results.count", 1))

        assertFalse(statusIconIsIndexed("alpha.txt"))
    }

    @Test
    fun `new sources rebuild the search index`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        var sources by mutableStateOf<List<KnowledgeSourceConfig>>(listOf(f.notesSource))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                ragSourcesTree(sources = sources, modifier = Modifier.fillMaxSize())
            }
        }
        search("alpha")
        awaitText(text("rag.tree.search.no.results"))

        runOnIdle { sources = listOf(f.docsSource) }

        awaitText(text("rag.tree.search.results.count", 1))
    }

    @Test
    fun `new sources replace the rows of the tree`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        var sources by mutableStateOf<List<KnowledgeSourceConfig>>(listOf(f.notesSource))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                ragSourcesTree(sources = sources, modifier = Modifier.fillMaxSize())
            }
        }
        assertTrue(exists("notes.txt"))

        runOnIdle { sources = listOf(f.docsSource) }
        waitForIdle()

        assertTrue(exists("docs"))
        assertFalse(exists("notes.txt"))
    }

    @Test
    fun `new sources send the search back to building the index`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        val allowRebuild = CompletableDeferred<Unit>()
        var sources by mutableStateOf<List<KnowledgeSourceConfig>>(listOf(f.notesSource))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                ragSourcesTree(
                    sources = sources,
                    modifier = Modifier.fillMaxSize(),
                    indexBuilder = { currentSources ->
                        if (f.docsSource in currentSources) allowRebuild.await()
                        buildFlatIndex(currentSources)
                    },
                )
            }
        }
        search("alpha")
        awaitText(text("rag.tree.search.no.results"))

        runOnIdle { sources = listOf(f.docsSource) }
        awaitText(text("rag.tree.search.indexing"))
        assertFalse(exists(text("rag.tree.search.no.results")))

        allowRebuild.complete(Unit)
        awaitText(text("rag.tree.search.results.count", 1))
        awaitText("alpha.txt")
    }

    @Test
    fun `stale results stay until the debounce has passed`(@TempDir tempDir: Path) = runComposeUiTest {
        val f = fixture(tempDir)
        show(f.all)
        search("alpha")
        awaitText(text("rag.tree.search.results.count", 1))

        mainClock.autoAdvance = false
        onNode(hasSetTextAction()).performTextInput("zzz")
        mainClock.advanceTimeBy(100)

        assertTrue(exists(text("rag.tree.search.results.count", 1)))
        assertFalse(exists(text("rag.tree.search.no.results")))

        // The filtering runs on another thread, so real time passes between the frames that deliver its result.
        repeat(10) {
            mainClock.advanceTimeBy(100)
            Thread.sleep(30)
        }
        assertTrue(exists(text("rag.tree.search.no.results")))

        mainClock.autoAdvance = true
        awaitText(text("rag.tree.search.no.results"))
    }
}
