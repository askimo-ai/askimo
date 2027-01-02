/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.search.workspace.SearchBackend
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchFailure
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.view.FileReplaceState
import io.askimo.ui.agent.common.view.searchFileRow
import io.askimo.ui.agent.search.model.WorkspaceSearchStatus
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.search.state.WorkspaceSearchControllerTest
import io.askimo.ui.agent.search.state.WorkspaceSearchControllerTest.MemoryWorkspaceSearchHistory
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class WorkspaceSearchPanelTest {

    @Test
    fun `preset menus append masks to editable include and exclude fields`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Completed(filesScanned = 0, matchCount = 0, isTruncated = false))
        }
        lateinit var controller: WorkspaceSearchController
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    controller = remember {
                        WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory())
                    }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithContentDescription(text("agents.search.details.toggle")).performClick()
            val presetIcon = onNodeWithTag("workspace-search-include-presets")
            val beforeHover = presetIcon.captureToImage().toPixelMap().buffer.copyOf()
            presetIcon.performMouseInput { moveTo(center) }
            val afterHover = presetIcon.captureToImage().toPixelMap().buffer.copyOf()
            assertTrue(beforeHover.contentEquals(afterHover), "hovering a file-type preset must not show a background")
            onNodeWithTag("workspace-search-include").performTextInput("src/**")
            onNodeWithTag("workspace-search-include-presets").requestFocus().performKeyInput { pressKey(Key.Enter) }
            onNode(hasText("src/**") and !hasTestTag("workspace-search-include")).assertDoesNotExist()
            onNodeWithText("Java").performClick()
            onNodeWithTag("workspace-search-include-presets").performClick()
            onNodeWithText("Kotlin").performClick()
            onNodeWithTag("workspace-search-include-presets").performClick()
            onNodeWithText("Java").performClick()
            onNodeWithTag("workspace-search-exclude").performTextInput("build/**")
            onNodeWithTag("workspace-search-exclude-presets").performClick()
            onNodeWithText("Java").performClick()
            runOnIdle {
                assertEquals("src/**, *.java, *.{kt,kts}", controller.includeText)
                assertEquals("build/**, *.java", controller.excludeText)
            }
            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) {
                searcher.requests.any { request ->
                    "*.java" in request.includeGlobs && "*.{kt,kts}" in request.includeGlobs &&
                        "build/**" in request.excludeGlobs && "*.java" in request.excludeGlobs
                }
            }
            onNodeWithTag("workspace-search-include").performTextReplacement("*.sql, *.md")
            runOnIdle { assertEquals("*.sql, *.md", controller.includeText) }
        }
    }

    @Test
    fun `history icon opens picker from keyboard without starting a search`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Completed(filesScanned = 0, matchCount = 0, isTruncated = false))
        }
        val history = MemoryWorkspaceSearchHistory().apply { record("recent query") }

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    val controller = remember {
                        WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = history)
                    }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }

            val searchIcon = onNodeWithTag("workspace-search-icon", useUnmergedTree = true)
            val dropdownIcon = onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true)
            searchIcon.assertHasNoClickAction()
            dropdownIcon.assertHasClickAction()

            val searchIconBeforeHover = searchIcon.captureToImage().toPixelMap().buffer.copyOf()
            searchIcon.performMouseInput { moveTo(center) }
            assertTrue(searchIconBeforeHover.contentEquals(searchIcon.captureToImage().toPixelMap().buffer))

            val dropdownIconBeforeHover = dropdownIcon.captureToImage().toPixelMap().buffer.copyOf()
            dropdownIcon.performMouseInput { moveTo(center) }
            assertTrue(dropdownIconBeforeHover.contentEquals(dropdownIcon.captureToImage().toPixelMap().buffer))

            dropdownIcon.requestFocus().performKeyInput { pressKey(Key.Enter) }

            onNodeWithText("recent query").assertExists()
            onNodeWithTag("workspace-search-query").performClick()
            onNodeWithText("recent query").assertDoesNotExist()
            assertTrue(searcher.requests.isEmpty())
        }
    }

    @Test
    fun `typing a query lists matches by file, a match opens and a file row collapses`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.FileMatches(root.resolve("src/A.kt"), listOf(match(line = 2), match(line = 5))))
            emit(WorkspaceSearchEvent.FileMatches(root.resolve("B.kt"), listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 2, matchCount = 3, isTruncated = false))
        }

        val opened = mutableListOf<Pair<String, Int>>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    val controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { result, match -> opened += result.relativePath to match.line })
                }
            }

            onNodeWithTag("workspace-search-hint").assertExists()

            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) { exists("workspace-search-file:src/A.kt") }
            onNodeWithTag("workspace-search-status").assertTextEquals("3 results in 2 files")
            assertEquals("needle", searcher.requests.single().query)

            onNodeWithTag("workspace-search-match:src/A.kt:5:4").performClick()
            assertEquals(listOf("src/A.kt" to 5), opened)

            onNodeWithTag("workspace-search-file:src/A.kt").performClick()
            waitUntil(timeoutMillis = 5_000) { !exists("workspace-search-match:src/A.kt:5:4") }
            onNodeWithTag("workspace-search-match:B.kt:1:4").assertExists()
        }
    }

    @Test
    fun `history picker selects a previous query and clears history without clearing results`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.FileMatches(root.resolve("A.kt"), listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
        }
        lateinit var controller: WorkspaceSearchController

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    controller = remember {
                        WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory())
                    }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }

            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).assertExists()
            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).performClick()
            onNodeWithText("Clear search history").assertDoesNotExist()
            onNodeWithTag("workspace-search-query").performTextInput("first")
            waitUntil(timeoutMillis = 5_000) { searcher.requests.size == 1 && controller.results.isNotEmpty() }
            onNodeWithTag("workspace-search-query").performTextReplacement("second")
            waitUntil(timeoutMillis = 5_000) { searcher.requests.size == 2 && controller.results.isNotEmpty() }

            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).performClick()
            onNodeWithText("first").assertExists()
            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).performClick()
            onNodeWithText("first").assertDoesNotExist()
            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).performClick()
            onNodeWithText("first").performClick()
            waitUntil(timeoutMillis = 5_000) { searcher.requests.size == 3 && controller.status == WorkspaceSearchStatus.COMPLETED }

            runOnIdle {
                assertEquals("first", controller.query)
                assertEquals(listOf("first", "second"), controller.searchHistory)
                assertEquals(1, controller.results.size)
            }

            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).performClick()
            onNodeWithText("Clear search history").performClick()
            runOnIdle {
                assertEquals(emptyList<String>(), controller.searchHistory)
                assertEquals("first", controller.query)
                assertEquals(1, controller.results.size)
                assertEquals(3, searcher.requests.size)
            }

            onNodeWithTag("workspace-search-history-dropdown", useUnmergedTree = true).performClick()
            onNodeWithText("Clear search history").assertDoesNotExist()
        }
    }

    @Test
    fun `replace all from the panel, then undo replace`(@TempDir root: Path) {
        val file = root.resolve("A.kt")
        Files.writeString(file, "val needle = 1\n")
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.FileMatches(file, listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
        }
        lateinit var controller: WorkspaceSearchController

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithTag("workspace-search-replacement").assertDoesNotExist()
            onNodeWithTag("workspace-search-replace-toggle").performClick()
            onNodeWithTag("workspace-search-replacement").performTextInput("pin")
            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) { controller.replaceBlocker == null }

            onNodeWithTag("workspace-search-replace-all").performClick()
            waitUntil(timeoutMillis = 5_000) { Files.readString(file) == "val pin = 1\n" }
            waitUntil(timeoutMillis = 5_000) { exists("workspace-search-undo-replace") }

            // Move off Replace All so its tooltip, shown below it, no longer covers the Undo button.
            onNodeWithTag("workspace-search-status").performMouseInput { moveTo(center) }
            waitForIdle()
            onNodeWithTag("workspace-search-undo-replace").performClick()
            waitUntil(timeoutMillis = 5_000) { Files.readString(file) == "val needle = 1\n" }
        }
    }

    @Test
    fun `basic search shows the fallback notice`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Started(SearchBackend.JVM_FALLBACK, "ripgrep at /app/resources/rg is not executable"))
            emit(WorkspaceSearchEvent.FileMatches(root.resolve("A.kt"), listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
        }

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    val controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithText("Basic search: ripgrep is unavailable", substring = true).assertDoesNotExist()

            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) { exists("workspace-search-file:A.kt") }
            onNodeWithText("Basic search: ripgrep is unavailable", substring = true).assertExists()
        }
    }

    @Test
    fun `completion notices retain their order and change the truncation message in replace mode`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Started(SearchBackend.JVM_FALLBACK, "not executable"))
            emit(
                WorkspaceSearchEvent.Completed(
                    filesScanned = 1,
                    matchCount = 0,
                    isTruncated = true,
                    regexTimeouts = 2,
                    areOpenBuffersSkipped = true,
                    warnings = listOf("first warning", "second warning"),
                ),
            )
        }

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    val controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithTag("workspace-search-query").performTextInput("needle")
            val texts = listOf(
                text("agents.search.fallback"),
                text("agents.search.truncated"),
                text("agents.search.regexTimeouts", 2),
                text("agents.search.openBuffersSkipped"),
                text("agents.search.warnings", 2),
            )
            waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasText(texts.last())).fetchSemanticsNodes().isNotEmpty() }
            val tops = texts.map { onNodeWithText(it).getUnclippedBoundsInRoot().top }
            assertEquals(tops.sorted(), tops)
            onNodeWithTag("workspace-search-replace-toggle").performClick()
            onNodeWithText(text("agents.search.replace.truncated")).assertExists()
            onNodeWithText(text("agents.search.truncated")).assertDoesNotExist()
        }
    }

    @Test
    fun `search failure displays its reason`(@TempDir root: Path) {
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.INVALID_PATTERN, "Unclosed group"))
        }
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    val controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithTag("workspace-search-query").performTextInput("needle")
            val failure = text("agents.search.failed.invalidPattern", "Unclosed group")
            waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasText(failure)).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(failure).assertExists()
        }
    }

    @Test
    fun `stale results show a refresh action`(@TempDir root: Path) {
        val file = root.resolve("A.kt")
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.FileMatches(file, listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
        }
        lateinit var controller: WorkspaceSearchController
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) { exists("workspace-search-file:A.kt") }
            runOnIdle { controller.markStale(file.toString()) }
            onNodeWithText(text("agents.search.stale")).assertExists()
            onNodeWithText(text("action.refresh")).performClick()
            waitUntil(timeoutMillis = 5_000) { searcher.requests.size == 2 }
            onNodeWithText(text("agents.search.stale")).assertDoesNotExist()
        }
    }

    @Test
    fun `replace result rows preserve preview selection collapse and diff actions`(@TempDir root: Path) {
        val file = root.resolve("A.kt")
        val changed = root.resolve("B.kt")
        Files.writeString(file, "val needle = 1\n")
        Files.writeString(changed, "  val needle = 1\n")
        val searcher = WorkspaceSearchControllerTest.FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.FileMatches(file, listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.FileMatches(changed, listOf(match(line = 1))))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 2, matchCount = 2, isTruncated = false))
        }
        lateinit var controller: WorkspaceSearchController
        val opened = mutableListOf<String>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    workspaceSearchPanel(controller, onOpenMatch = { result, _ -> opened += result.relativePath })
                }
            }
            onNodeWithTag("workspace-search-replace-toggle").performClick()
            onNodeWithTag("workspace-search-replacement").performTextInput("pin")
            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) { controller.replaceBlocker == null }

            val checkbox = onNodeWithTag("workspace-search-include:A.kt")
            val matchTag = "workspace-search-match:A.kt:1:4"
            checkbox.assertIsOn()
            onNodeWithText("val needlepin = 1").assertExists()
            onNodeWithTag("workspace-search-include:B.kt").assertIsNotEnabled()
            onNodeWithTag("workspace-search-issue:B.kt", useUnmergedTree = true).assertExists()
            checkbox.performClick().assertIsOff()
            onNodeWithText("val needlepin = 1").assertDoesNotExist()
            onNodeWithTag(matchTag).performClick()
            runOnIdle {
                assertEquals(listOf("A.kt"), opened)
                assertEquals("m:$file:1:4", controller.selectedRowKey)
            }
            onNodeWithTag("workspace-search-collapse:A.kt").performClick()
            onNodeWithTag(matchTag).assertDoesNotExist()
            onNodeWithTag("workspace-search-collapse:A.kt").performClick()
            onNodeWithTag(matchTag).assertExists()
            onNodeWithTag("workspace-search-file:A.kt").performClick()
            waitUntil(timeoutMillis = 5_000) { controller.diff != null }
            runOnIdle {
                assertEquals(file.toString(), controller.diff?.result?.path)
                assertEquals("f:$file", controller.selectedRowKey)
            }
            onNodeWithTag("workspace-replace-diff").assertExists()
        }
    }

    @Test
    fun `file row controls preserve checkbox collapse and issue behavior`() {
        var included by mutableStateOf(true)
        var collapsed by mutableStateOf(false)
        var issue by mutableStateOf<String?>(null)
        var rowClicks = 0
        val result = WorkspaceSearchFileResult("/src/A.kt", "src/A.kt", listOf(match(1)), isFromOpenBuffer = false)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    searchFileRow(
                        result = result,
                        isCollapsed = collapsed,
                        isStale = false,
                        isSelected = false,
                        onClick = { rowClicks++ },
                        onToggleCollapsed = { collapsed = !collapsed },
                        replaceState = FileReplaceState(included, issue) { included = !included },
                    )
                }
            }
            val checkbox = onNodeWithTag("workspace-search-include:src/A.kt")
            checkbox.assertIsOn().performClick()
            checkbox.assertIsOff()
            onNodeWithTag("workspace-search-collapse:src/A.kt").performClick()
            runOnIdle {
                assertEquals(true, collapsed)
                assertEquals(0, rowClicks)
                issue = "File changed"
            }
            checkbox.assertIsNotEnabled()
            onNodeWithTag("workspace-search-issue:src/A.kt", useUnmergedTree = true).assertExists()
            onNodeWithTag("workspace-search-file:src/A.kt").performClick()
            runOnIdle { assertEquals(1, rowClicks) }
        }
    }

    private fun ComposeUiTest.exists(tag: String): Boolean = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun match(line: Int) = SearchMatch(
        line = line,
        startColumn = 4,
        endColumn = 10,
        matchedText = "needle",
        preview = SearchPreview("val needle = 1", matchStart = 4, matchEnd = 10, isCutAtStart = false, isCutAtEnd = false),
    )
}
