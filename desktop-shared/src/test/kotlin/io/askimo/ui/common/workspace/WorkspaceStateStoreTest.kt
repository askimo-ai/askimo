/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.workspace

import io.askimo.core.db.DatabaseManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class WorkspaceStateStoreTest {

    @Test
    fun `unreadable or unknown format sections fall back to default without affecting other sections`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaces = databaseManager.getWorkspaceRepository()
            val repository = databaseManager.getAgentWorkspaceStateRepository()
            val corrupt = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("corrupt")).toFile())
            val future = workspaces.upsertByPath(Files.createDirectories(tempDir.resolve("future")).toFile())
            repository.save(corrupt.id, CounterSection.key, CounterSection.version, "not-a-number")
            repository.save(corrupt.id, LabelSection.key, LabelSection.version, "kept")
            repository.save(future.id, CounterSection.key, CounterSection.version + 1, "7")

            val store = WorkspaceStateStore(repository)

            assertEquals(-1, store.get(CounterSection, WorkspaceStateContext(corrupt)))
            assertEquals("kept", store.get(LabelSection, WorkspaceStateContext(corrupt)))
            assertEquals(-1, store.get(CounterSection, WorkspaceStateContext(future)))
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `flush persists the latest value of each section for a fresh store`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspace = databaseManager.getWorkspaceRepository()
                .upsertByPath(Files.createDirectories(tempDir.resolve("workspace")).toFile())
            val context = WorkspaceStateContext(workspace)
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())

            store.set(CounterSection, context, 1)
            store.set(CounterSection, context, 2)
            store.set(LabelSection, context, "latest")
            store.flush()

            val reopened = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            assertEquals(2, reopened.get(CounterSection, context))
            assertEquals("latest", reopened.get(LabelSection, context))
        } finally {
            databaseManager.close()
        }
    }

    private object CounterSection : WorkspaceStateSection<Int> {
        override val key = "test.counter"
        override val version = 2

        override fun default(context: WorkspaceStateContext) = -1

        override fun encode(value: Int) = value.toString()

        override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): Int {
            require(version == 2)
            return stateJson.toInt()
        }
    }

    private object LabelSection : WorkspaceStateSection<String> {
        override val key = "test.label"
        override val version = 1

        override fun default(context: WorkspaceStateContext) = ""

        override fun encode(value: String) = value

        override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext) = stateJson
    }
}
