/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.state

import io.askimo.core.config.WorkspaceSearchConfig
import io.askimo.core.db.DatabaseManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class WorkspaceSearchHistoryTest {

    @Test
    fun `malformed payload errors do not expose saved query text`(@TempDir tempDir: Path) {
        val query = "sensitive-search-text"
        val context = WorkspaceStateContext("workspace", tempDir.toFile())

        val error = assertThrows(SerializationException::class.java) {
            WorkspaceSearchHistorySection.decode("""["$query",]""", WorkspaceSearchHistorySection.version, context)
        }

        assertFalse(error.stackTraceToString().contains(query))
    }

    @Test
    fun `history is bounded promoted and restored independently per workspace`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaces = databaseManager.getWorkspaceRepository()
            val workspaceA = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("a")).toFile())
            val workspaceB = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("b")).toFile())
            val contextA = WorkspaceStateContext(workspaceA)
            val contextB = WorkspaceStateContext(workspaceB)
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val historyA = StoredWorkspaceSearchHistory(contextA, store)
            val historyB = StoredWorkspaceSearchHistory(contextB, store)

            (1..21).forEach { historyA.record("query-$it") }
            historyA.record("query-2")
            historyA.record(" spaced ")
            historyA.record("にほんご 🔍")
            historyA.record("")
            historyB.record("other workspace")
            store.flush()

            val reopened = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            assertEquals(
                listOf("にほんご 🔍", " spaced ", "query-2") + (21 downTo 5).map { "query-$it" },
                reopened.get(WorkspaceSearchHistorySection, contextA),
            )
            assertEquals(listOf("other workspace"), reopened.get(WorkspaceSearchHistorySection, contextB))
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `clear affects only its workspace and persists`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaces = databaseManager.getWorkspaceRepository()
            val workspaceA = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("a")).toFile())
            val workspaceB = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("b")).toFile())
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val historyA = StoredWorkspaceSearchHistory(WorkspaceStateContext(workspaceA), store)
            val historyB = StoredWorkspaceSearchHistory(WorkspaceStateContext(workspaceB), store)
            historyA.record("one")
            historyB.record("two")

            historyA.clear()
            store.flush()

            val reopened = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            assertEquals(emptyList<String>(), reopened.get(WorkspaceSearchHistorySection, WorkspaceStateContext(workspaceA)))
            assertEquals(listOf("two"), reopened.get(WorkspaceSearchHistorySection, WorkspaceStateContext(workspaceB)))
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `invalid history payloads fall back to empty`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaces = databaseManager.getWorkspaceRepository()
            val invalidJson = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("invalid-json")).toFile())
            val invalidItem = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("invalid-item")).toFile())
            val unsupportedVersion = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("future")).toFile())
            val repository = databaseManager.getAgentWorkspaceStateRepository()
            repository.save(invalidJson.id, WorkspaceSearchHistorySection.key, WorkspaceSearchHistorySection.version, "not json")
            repository.save(
                invalidItem.id,
                WorkspaceSearchHistorySection.key,
                WorkspaceSearchHistorySection.version,
                JsonArray(listOf(JsonPrimitive("valid"), JsonPrimitive(42))).toString(),
            )
            repository.save(unsupportedVersion.id, WorkspaceSearchHistorySection.key, WorkspaceSearchHistorySection.version + 1, "[]")
            val store = WorkspaceStateStore(repository)

            assertEquals(emptyList<String>(), store.get(WorkspaceSearchHistorySection, WorkspaceStateContext(invalidJson)))
            assertEquals(emptyList<String>(), store.get(WorkspaceSearchHistorySection, WorkspaceStateContext(invalidItem)))
            assertEquals(emptyList<String>(), store.get(WorkspaceSearchHistorySection, WorkspaceStateContext(unsupportedVersion)))
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `stored history normalization removes blanks duplicates and entries beyond limit`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspace = databaseManager.getWorkspaceRepository()
                .upsertByPath(Files.createDirectories(tempDir.resolve("workspace")).toFile())
            val context = WorkspaceStateContext(workspace)
            val values = listOf("", "first", "second", "first") + (1..30).map { "tail-$it" }
            val repository = databaseManager.getAgentWorkspaceStateRepository()
            repository.save(
                workspace.id,
                WorkspaceSearchHistorySection.key,
                WorkspaceSearchHistorySection.version,
                JsonArray(values.map { JsonPrimitive(it) }).toString(),
            )

            val history = WorkspaceStateStore(repository).get(WorkspaceSearchHistorySection, context)

            assertEquals(
                (listOf("first", "second") + (1..30).map { "tail-$it" }).take(WorkspaceSearchConfig.SEARCH_HISTORY_LIMIT),
                history,
            )
        } finally {
            databaseManager.close()
        }
    }
}
