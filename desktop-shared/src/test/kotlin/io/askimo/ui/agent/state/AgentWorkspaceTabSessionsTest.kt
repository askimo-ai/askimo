/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class AgentWorkspaceTabSessionsTest {

    @Test
    fun `tab snapshots restore independently for each workspace after reopening`(@org.junit.jupiter.api.io.TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaceRepository = databaseManager.getWorkspaceRepository()
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val rootA = Files.createDirectories(tempDir.resolve("workspace-a"))
            val fileA = Files.writeString(rootA.resolve("one.txt"), "one")
            val fileB = Files.writeString(rootA.resolve("two.txt"), "two")
            val rootB = Files.createDirectories(tempDir.resolve("workspace-b"))
            val fileC = Files.writeString(rootB.resolve("three.txt"), "three")
            val workspaceA = workspaceRepository.upsertByPath(rootA.toFile())
            val workspaceB = workspaceRepository.upsertByPath(rootB.toFile())
            val tabsA = AgentWorkspaceTabs().open(fileA.toFile()).open(fileB.toFile()).close(fileB.toString())
            val tabsB = AgentWorkspaceTabs().open(fileC.toFile())

            store.set(EditorTabsSection, WorkspaceStateContext(workspaceA), tabsA)
            store.set(EditorTabsSection, WorkspaceStateContext(workspaceB), tabsB)
            store.flush()

            val reopenedStore = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            assertEquals(tabsA, reopenedStore.get(EditorTabsSection, WorkspaceStateContext(workspaceA)))
            assertEquals(tabsB, reopenedStore.get(EditorTabsSection, WorkspaceStateContext(workspaceB)))
        } finally {
            databaseManager.close()
        }
    }
}
