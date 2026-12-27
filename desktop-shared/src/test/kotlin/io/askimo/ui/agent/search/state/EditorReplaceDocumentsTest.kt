/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.state

import io.askimo.core.search.workspace.DefaultWorkspaceSearcher
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchPatterns
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.search.action.WorkspaceReplaceSpec
import io.askimo.ui.agent.search.action.WorkspaceReplacer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class EditorReplaceDocumentsTest {

    @TempDir
    lateinit var root: Path

    private val replacer = WorkspaceReplacer(EditorReplaceDocuments)

    @Test
    fun `an open document is replaced as one recorded edit, saved, and restored even after its tab closes`() = runBlocking {
        val file = root.resolve("Open.kt")
        val original = "val needle = 1\nfun needle() = needle\n"
        val replaced = "val pin = 1\nfun pin() = pin\n"
        Files.writeString(file, original)
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            withTimeout(TIMEOUT_MILLIS) { session.state.first { it.isLoaded } }
            val (results, spec) = search("needle", "pin", openBuffers = listOf(OpenBufferSnapshot(file, session.state.value.text)))
            val previews = replacer.prepare(results, spec)
            assertEquals(original, previews.getValue(file.path()).documentText)

            val outcome = replacer.apply(results.map { it to previews.getValue(it.path) }, spec)

            assertEquals(3, outcome.replacedMatches)
            assertEquals(replaced, session.state.value.text)
            assertEquals(1, session.recordedEditChain(original, replaced)?.size, "one editor undo step")
            awaitFileText(file, replaced)

            AgentWorkspaceDocumentSessions.remove(file.toString())
            val undone = replacer.undo(outcome.transaction!!)

            assertEquals(listOf(file.path()), undone.restoredPaths)
            assertEquals(original, Files.readString(file))
            assertNull(AgentWorkspaceDocumentSessions.find(file.toString()), "the reopened document is closed again")
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    private suspend fun search(
        query: String,
        replacement: String,
        openBuffers: List<OpenBufferSnapshot> = emptyList(),
    ): Pair<List<WorkspaceSearchFileResult>, WorkspaceReplaceSpec> {
        val request = WorkspaceSearchRequest(root, query)
        val results = DefaultWorkspaceSearcher().search(request, openBuffers)
            .filterIsInstance<WorkspaceSearchEvent.FileMatches>()
            .toList()
            .map { event ->
                val path = event.file.toAbsolutePath().normalize()
                WorkspaceSearchFileResult(path.toString(), root.relativize(path).toString(), event.matches, event.isFromOpenBuffer)
            }
        return results to WorkspaceReplaceSpec(WorkspaceSearchPatterns.compile(request), replacement, request.mode)
    }

    private fun Path.path(): String = toAbsolutePath().normalize().toString()

    private suspend fun awaitFileText(file: Path, text: String) {
        withTimeout(TIMEOUT_MILLIS) { while (Files.readString(file) != text) delay(POLL_MILLIS) }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
        const val POLL_MILLIS = 10L
    }
}
