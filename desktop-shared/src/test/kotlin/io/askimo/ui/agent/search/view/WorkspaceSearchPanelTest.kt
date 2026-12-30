/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.search.workspace.SearchBackend
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.search.state.WorkspaceSearchControllerTest
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class WorkspaceSearchPanelTest {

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
                    val controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }) }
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
                    controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }) }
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
                    val controller = remember { WorkspaceSearchController(root.toFile(), scope, searcher, { emptyList() }, { 0L }) }
                    workspaceSearchPanel(controller, onOpenMatch = { _, _ -> })
                }
            }
            onNodeWithText("Basic search: ripgrep is unavailable", substring = true).assertDoesNotExist()

            onNodeWithTag("workspace-search-query").performTextInput("needle")
            waitUntil(timeoutMillis = 5_000) { exists("workspace-search-file:A.kt") }
            onNodeWithText("Basic search: ripgrep is unavailable", substring = true).assertExists()
        }
    }

    private fun ComposeUiTest.exists(tag: String): Boolean = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun match(line: Int) = SearchMatch(
        line = line,
        startColumn = 4,
        endColumn = 10,
        matchedText = "needle",
        preview = SearchPreview("val needle = 1", matchStart = 4, matchEnd = 10, isCutAtStart = false, isCutAtEnd = false),
    )
}
