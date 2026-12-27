/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.ui.unit.dp
import io.askimo.core.db.DatabaseManager
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class TerminalWorkspaceStateTest {

    @Test
    fun `terminal state round trips through its stored format`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val nested = Files.createDirectories(tempDir.resolve("workspace/app")).toFile()
        val state = WorkspaceTerminalState(
            isPanelOpen = true,
            panelHeightDp = 420,
            tabs = listOf(
                TerminalTabState("one", "Terminal 1", root.absolutePath),
                TerminalTabState("two", "Build", nested.absolutePath),
            ),
            selectedTabId = "two",
            tool = TerminalPanelTool.QUICK_RUNS,
        )

        val restored = TerminalStateSection.decode(
            TerminalStateSection.encode(state),
            TerminalStateSection.version,
            WorkspaceStateContext("workspace", root),
        )

        assertEquals(state, restored)
    }

    @Test
    fun `restoring terminal state repairs tabs, selection, and height`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val stateJson = """
            {
              "panelOpen": true,
              "panelHeightDp": 5000,
              "tabs": [
                {"id": "", "title": "No id", "directory": ${jsonString(root.absolutePath)}},
                {"id": "kept", "title": " ", "directory": ${jsonString(tempDir.resolve("missing").toString())}},
                {"id": "kept", "title": "Duplicate", "directory": ${jsonString(root.absolutePath)}}
              ],
              "selectedTabId": "unknown"
            }
        """.trimIndent()

        val restored = TerminalStateSection.decode(stateJson, TerminalStateSection.version, WorkspaceStateContext("workspace", root))

        assertEquals(listOf(TerminalTabState("kept", "Terminal", root.absolutePath)), restored.tabs)
        assertEquals("kept", restored.selectedTabId)
        assertEquals(MAX_TERMINAL_PANEL_HEIGHT_DP, restored.panelHeightDp)
        assertTrue(restored.isPanelOpen)
        assertEquals(TerminalPanelTool.TERMINAL, restored.tool)
    }

    @Test
    fun `terminal panel keeps visibility, tabs, and height per workspace`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaces = databaseManager.getWorkspaceRepository()
            val rootA = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val rootB = Files.createDirectories(tempDir.resolve("b")).toFile().canonicalFile
            val contextA = WorkspaceStateContext(workspaces.upsertByPath(rootA))
            val contextB = WorkspaceStateContext(workspaces.upsertByPath(rootB))
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val panel = TerminalPanelState(store)

            panel.bind(contextA, store.get(TerminalStateSection, contextA))
            panel.open()
            panel.ensureTab()
            panel.addTab(rootA, "Build")
            panel.updateHeight(420.dp)
            panel.selectTool(TerminalPanelTool.QUICK_RUNS)

            panel.bind(contextB, store.get(TerminalStateSection, contextB))
            assertFalse(panel.isOpen)
            assertTrue(panel.tabs.isEmpty())

            store.flush()
            val reopened = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            panel.bind(contextA, reopened.get(TerminalStateSection, contextA))
            assertTrue(panel.isOpen)
            assertEquals(listOf("Terminal 1", "Build"), panel.tabs.map { it.title })
            assertEquals(listOf(rootA.absolutePath, rootA.absolutePath), panel.tabs.map { it.directory })
            assertEquals("Build", panel.selectedTab?.title)
            assertEquals(420.dp, panel.panelHeight)
            assertEquals(TerminalPanelTool.QUICK_RUNS, panel.selectedTool)
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `terminal changes outside the Agent view are not persisted`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val root = Files.createDirectories(tempDir.resolve("workspace")).toFile().canonicalFile
            val context = WorkspaceStateContext(databaseManager.getWorkspaceRepository().upsertByPath(root))
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val panel = TerminalPanelState(store)

            panel.bind(context, store.get(TerminalStateSection, context))
            panel.open()
            panel.ensureTab()
            panel.updateHeight(420.dp)
            store.flush()
            val savedWhileInAgent = store.get(TerminalStateSection, context)

            panel.disableWorkspacePersistence()
            panel.close()
            panel.updateHeight(500.dp)
            panel.addTab(root, "Temporary")
            store.flush()

            assertEquals(savedWhileInAgent, store.get(TerminalStateSection, context))
            panel.dispose()
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `returning to the Agent view keeps the live terminal and saves it`(@TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val root = Files.createDirectories(tempDir.resolve("workspace")).toFile().canonicalFile
            val context = WorkspaceStateContext(databaseManager.getWorkspaceRepository().upsertByPath(root))
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val panel = TerminalPanelState(store)

            runBlocking { panel.activateWorkspace(context) }
            panel.ensureTab()
            val generation = panel.generation

            panel.disableWorkspacePersistence()
            panel.addTab(root, "Opened in Chat")
            runBlocking { panel.activateWorkspace(context) }

            assertEquals(generation, panel.generation)
            assertEquals(listOf("Terminal 1", "Opened in Chat"), panel.tabs.map { it.title })
            store.flush()
            val reopened = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            assertEquals(listOf("Terminal 1", "Opened in Chat"), reopened.get(TerminalStateSection, context).tabs.map { it.title })
            panel.dispose()
        } finally {
            databaseManager.close()
        }
    }

    /** Quotes and escapes [value] so Windows paths (backslashes) stay valid inside JSON. */
    private fun jsonString(value: String): String = JsonPrimitive(value).toString()
}
