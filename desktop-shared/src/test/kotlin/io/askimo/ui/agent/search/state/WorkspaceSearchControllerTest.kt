/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.state

import androidx.compose.ui.text.TextRange
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.SearchBackend
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchFailure
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.core.search.workspace.WorkspaceSearcher
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.WorkspaceSearchBuffer
import io.askimo.ui.agent.search.model.WorkspaceReplaceBlocker
import io.askimo.ui.agent.search.model.WorkspaceReplaceNotice
import io.askimo.ui.agent.search.model.WorkspaceReplacePreviewStatus
import io.askimo.ui.agent.search.model.WorkspaceReplaceProblem
import io.askimo.ui.agent.search.model.WorkspaceSearchStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class WorkspaceSearchControllerTest {

    @TempDir
    lateinit var root: Path

    @Test
    fun `results are grouped folder by folder and counted when the search completes`() = withController(
        searcher = FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Started(SearchBackend.RIPGREP))
            listOf("B.kt", "a.kt", "a/x.kt", "a/b/y.kt").forEach { emit(fileMatches(it, matchCount = 2)) }
            emit(WorkspaceSearchEvent.Completed(filesScanned = 10, matchCount = 8, isTruncated = false))
        },
    ) { controller, _ ->
        controller.onQueryChange("needle")
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)

        assertEquals(listOf("a/b/y.kt", "a/x.kt", "a.kt", "B.kt"), controller.results.map { it.relativePath })
        assertEquals(root.resolve("a/x.kt").toString(), controller.results[1].path)
        assertEquals(8, controller.matchCount)
        assertEquals(10, controller.filesScanned)
    }

    @Test
    fun `a prefill replaces the query, selects it and searches once`() = withController(
        searcher = FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Completed(filesScanned = 0, matchCount = 0, isTruncated = false))
        },
    ) { controller, searcher ->
        controller.show(prefill = "needle")
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)

        assertEquals("needle", controller.queryField.text.toString())
        assertEquals(TextRange(0, 6), controller.queryField.selection)
        controller.onQueryChange("needle")
        delay(50)
        assertEquals(listOf("needle"), searcher.requests.map { it.query })
    }

    @Test
    fun `a newer query cancels the running search`() {
        val cancelled = CompletableDeferred<Unit>()
        withController(
            searcher = FakeSearcher { request, _ ->
                emit(WorkspaceSearchEvent.Started(SearchBackend.RIPGREP))
                if (request.query == "slow") {
                    try {
                        emit(fileMatches("slow.kt"))
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
                emit(fileMatches("fast.kt"))
                emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
            },
        ) { controller, searcher ->
            controller.onQueryChange("slow")
            withTimeout(TIMEOUT_MILLIS) { while (searcher.requests.isEmpty()) delay(POLL_MILLIS) }

            controller.onQueryChange("fast")
            withTimeout(TIMEOUT_MILLIS) { cancelled.await() }
            awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)

            assertEquals(listOf("fast.kt"), controller.results.map { it.relativePath })
        }
    }

    @Test
    fun `an open buffer edited after the search marks its results stale`() {
        val path = root.resolve("Open.kt").toString()
        val text = MutableStateFlow("val needle = 1")
        withController(
            searcher = FakeSearcher { _, _ ->
                emit(WorkspaceSearchEvent.FileMatches(Path.of(path), listOf(match()), isFromOpenBuffer = true))
                emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
            },
            buffers = { listOf(WorkspaceSearchBuffer(path, text.value, text)) },
        ) { controller, searcher ->
            controller.searchNowWith("needle")
            awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)
            assertEquals(listOf(OpenBufferSnapshot(Path.of(path), "val needle = 1")), searcher.openBuffers.last())
            assertTrue(controller.stalePaths.isEmpty())

            text.value = "val needle = 2"
            withTimeout(TIMEOUT_MILLIS) { while (path !in controller.stalePaths) delay(POLL_MILLIS) }

            controller.searchNow()
            assertTrue(controller.stalePaths.isEmpty(), "a new search starts with fresh results")
        }
    }

    @Test
    fun `a failed search clears the results and keeps the reason`() = withController(
        searcher = FakeSearcher { request, _ ->
            if (request.query == "ok") {
                emit(fileMatches("a.kt"))
                emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
            } else {
                emit(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.INVALID_PATTERN, "Unclosed group"))
            }
        },
    ) { controller, _ ->
        controller.searchNowWith("ok")
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)
        assertEquals(1, controller.results.size)

        controller.toggleRegex()
        controller.searchNowWith("(")
        awaitStatus(controller, WorkspaceSearchStatus.FAILED)

        assertTrue(controller.results.isEmpty())
        assertEquals(WorkspaceSearchFailure.INVALID_PATTERN, controller.failure?.reason)
    }

    @Test
    fun `the form is remembered per workspace and a multi-line selection does not replace the query`() = withController(
        searcher = FakeSearcher { _, _ -> emit(WorkspaceSearchEvent.Completed(0, 0, isTruncated = false)) },
    ) { controller, searcher ->
        controller.show(prefill = "needle")
        controller.toggleCaseSensitive()
        controller.onIncludeChange("src")
        controller.onExcludeChange("build/**, *.sql")
        controller.findInFolder(root.resolve("src").toFile())
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)

        val request = searcher.requests.last()
        assertEquals("needle", request.query)
        assertTrue(request.isCaseSensitive)
        assertEquals(listOf("src", "**/src/**"), request.includeGlobs)
        assertEquals(root.resolve("src"), request.scope)

        val restored = WorkspaceSearchController(root.toFile(), this, searcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory())
        assertTrue(restored.isVisible)
        assertEquals("needle", restored.query)
        assertTrue(restored.isCaseSensitive)
        assertEquals("src", restored.includeText)
        assertEquals("build/**, *.sql", restored.excludeText)
        assertEquals(root.resolve("src"), restored.scopeFolder)
        restored.show(prefill = "line one\nline two")
        assertEquals("needle", restored.query)
        restored.dispose()

        controller.findInFolder(root.toFile())
        assertNull(controller.scopeFolder, "the workspace root means no folder limit")
        controller.hide()
        assertFalse(controller.isVisible)
    }

    @Test
    fun `replace all changes the checked files and undo replace restores them`() {
        val a = root.resolve("a.kt")
        val b = root.resolve("b.kt")
        listOf(a, b).forEach { Files.writeString(it, "val needle = 1\n") }
        withController(
            searcher = FakeSearcher { _, _ ->
                emit(fileMatches("a.kt"))
                emit(fileMatches("b.kt"))
                emit(WorkspaceSearchEvent.Completed(filesScanned = 2, matchCount = 2, isTruncated = false))
            },
        ) { controller, _ ->
            controller.toggleReplaceMode()
            controller.onReplacementChange("pin")
            controller.searchNowWith("needle")
            awaitUntil { controller.replaceBlocker == null }
            assertEquals("pin", controller.replacementFor(controller.results.first(), 0))

            controller.toggleIncluded(b.toString())
            controller.replaceAll()
            awaitUntil { !controller.isReplacing }

            assertEquals("val pin = 1\n", Files.readString(a))
            assertEquals("val needle = 1\n", Files.readString(b))
            assertEquals(listOf("b.kt"), controller.results.map { it.relativePath })
            assertEquals(1, controller.matchCount)
            assertEquals(WorkspaceReplaceNotice.Replaced(matches = 1, files = 1, issues = emptyMap()), controller.replaceNotice)
            assertEquals(WorkspaceReplaceBlocker.NOTHING_SELECTED, controller.replaceBlocker)

            controller.undoReplace()
            awaitUntil { !controller.isReplacing }

            assertEquals("val needle = 1\n", Files.readString(a))
            assertEquals(WorkspaceReplaceNotice.Undone(files = 1, issues = emptyMap()), controller.replaceNotice)
            assertNull(controller.undoTransaction)
            assertTrue(controller.hasStaleResults, "results may be out of date after Undo Replace")
        }
    }

    @Test
    fun `search starts promote history and selection searches with current options`() = withController(
        searcher = FakeSearcher { _, _ ->
            emit(fileMatches("found.kt"))
            emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = false))
        },
    ) { controller, searcher ->
        controller.toggleCaseSensitive()
        controller.searchNowWith(" first ")
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)
        controller.searchNowWith("second")
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)

        assertEquals(listOf("second", " first "), controller.searchHistory)
        controller.selectSearchHistory(" first ")
        awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)

        assertEquals(" first ", controller.query)
        assertEquals(listOf(" first ", "second"), controller.searchHistory)
        assertEquals(" first ", searcher.requests.last().query)
        assertTrue(searcher.requests.last().isCaseSensitive)
        assertEquals(1, controller.results.size)

        controller.clearSearchHistory()

        assertEquals(emptyList<String>(), controller.searchHistory)
        assertEquals(" first ", controller.query)
        assertEquals(1, controller.results.size)
        assertEquals(3, searcher.requests.size)
    }

    @Test
    fun `an empty search is not recorded`() = withController(
        searcher = FakeSearcher { _, _ ->
            emit(WorkspaceSearchEvent.Completed(filesScanned = 0, matchCount = 0, isTruncated = false))
        },
    ) { controller, searcher ->
        controller.searchNow()

        assertEquals(emptyList<String>(), controller.searchHistory)
        assertTrue(searcher.requests.isEmpty())
    }

    @Test
    fun `truncated results and files that no longer match cannot be replaced`() {
        Files.writeString(root.resolve("a.kt"), "  val needle = 1\n")
        withController(
            searcher = FakeSearcher { request, _ ->
                emit(fileMatches("a.kt"))
                emit(WorkspaceSearchEvent.Completed(filesScanned = 1, matchCount = 1, isTruncated = request.query == "many"))
            },
        ) { controller, _ ->
            controller.toggleReplaceMode()
            controller.searchNowWith("many")
            awaitStatus(controller, WorkspaceSearchStatus.COMPLETED)
            assertEquals(WorkspaceReplaceBlocker.TRUNCATED, controller.replaceBlocker)

            controller.searchNowWith("needle")
            awaitUntil { controller.previewStatus == WorkspaceReplacePreviewStatus.READY }

            assertEquals(WorkspaceReplaceProblem.OUT_OF_DATE, controller.replaceIssue(root.resolve("a.kt").toString())?.problem)
            assertEquals(WorkspaceReplaceBlocker.NOTHING_SELECTED, controller.replaceBlocker)
        }
    }

    private fun withController(
        searcher: FakeSearcher,
        buffers: (Path) -> List<WorkspaceSearchBuffer> = { emptyList() },
        block: suspend CoroutineScope.(WorkspaceSearchController, FakeSearcher) -> Unit,
    ) = runBlocking {
        // Same thread as the test, like the UI thread in the app; not a child, so runBlocking doesn't wait for it.
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = WorkspaceSearchController(
            root.toFile(),
            scope,
            searcher,
            buffers,
            debounceMillis = { 0L },
            history = MemoryWorkspaceSearchHistory(),
        )
        try {
            scope.block(controller, searcher)
        } finally {
            controller.dispose()
            scope.cancel()
        }
    }

    private fun WorkspaceSearchController.searchNowWith(query: String) {
        onQueryChange(query)
        searchNow()
    }

    private suspend fun awaitStatus(controller: WorkspaceSearchController, status: WorkspaceSearchStatus) {
        withTimeout(TIMEOUT_MILLIS) { while (controller.status != status) delay(POLL_MILLIS) }
    }

    private suspend fun awaitUntil(condition: () -> Boolean) {
        withTimeout(TIMEOUT_MILLIS) { while (!condition()) delay(POLL_MILLIS) }
    }

    private fun fileMatches(relativePath: String, matchCount: Int = 1) = WorkspaceSearchEvent.FileMatches(
        root.resolve(relativePath),
        List(matchCount) { match(line = it + 1) },
    )

    private fun match(line: Int = 1) = SearchMatch(
        line = line,
        startColumn = 4,
        endColumn = 10,
        matchedText = "needle",
        preview = SearchPreview("val needle = 1", matchStart = 4, matchEnd = 10, isCutAtStart = false, isCutAtEnd = false),
    )

    class FakeSearcher(
        private val events: suspend FlowCollector<WorkspaceSearchEvent>.(WorkspaceSearchRequest, List<OpenBufferSnapshot>) -> Unit,
    ) : WorkspaceSearcher {
        val requests = mutableListOf<WorkspaceSearchRequest>()
        val openBuffers = mutableListOf<List<OpenBufferSnapshot>>()

        override fun search(request: WorkspaceSearchRequest, openBuffers: List<OpenBufferSnapshot>): Flow<WorkspaceSearchEvent> = flow {
            requests += request
            this@FakeSearcher.openBuffers += openBuffers
            events(request, openBuffers)
        }
    }

    internal class MemoryWorkspaceSearchHistory : WorkspaceSearchHistory {
        private var entries = emptyList<String>()

        override fun load(): List<String> = entries

        override fun record(query: String): List<String> {
            if (query.isNotEmpty()) entries = (listOf(query) + entries.filterNot { it == query }).take(20)
            return entries
        }

        override fun clear() {
            entries = emptyList()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
        const val POLL_MILLIS = 5L
    }
}
