/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.menu

import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentMenuWorkspace
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.quickrun.model.QuickRunMenuItem
import io.askimo.ui.agent.quickrun.model.QuickRunMenuState
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent

class AgentMenusTest {

    private val commands = mutableListOf<AgentShellCommand>()
    private val openedPaths = mutableListOf<String>()
    private val actions = AgentMenuActions(onCommand = commands::add, onOpenWorkspace = openedPaths::add)

    private fun List<MenuEntry>.action(label: String) = filterIsInstance<MenuEntry.Action>().single { it.label == label }

    @Test
    fun `switch workspace lists recent workspaces and disables missing ones`() {
        val state = AgentMenuState(
            hasWorkspace = true,
            recentWorkspaces = listOf(
                AgentMenuWorkspace("alpha", "/w/alpha", isMissing = false),
                AgentMenuWorkspace("gone", "/w/gone", isMissing = true),
            ),
        )

        val switch = agentFileMenuEntries(state, actions) { it }
            .filterIsInstance<MenuEntry.Submenu>()
            .single { it.label == "menu.switch.workspace" }
        val alpha = switch.entries.action("alpha")
        alpha.onClick()

        assertEquals(
            listOf("alpha", "gone", MenuEntry.Separator, "menu.all.workspaces"),
            switch.entries.map { (it as? MenuEntry.Action)?.label ?: it },
        )
        assertTrue(alpha.isEnabled)
        assertFalse(switch.entries.action("gone").isEnabled)
        assertEquals(listOf("/w/alpha"), openedPaths)
    }

    @Test
    fun `file menu items need a workspace or tabs to act on`() {
        val entries = agentFileMenuEntries(AgentMenuState(), actions) { it }
        val switch = entries.filterIsInstance<MenuEntry.Submenu>().single()

        assertTrue(entries.action("menu.open.workspace").isEnabled)
        assertEquals(listOf("menu.all.workspaces"), switch.entries.map { (it as MenuEntry.Action).label })
        assertFalse(switch.entries.action("menu.all.workspaces").isEnabled)
        assertFalse(entries.action("menu.close.tab").isEnabled)
        assertFalse(entries.action("menu.reopen.closed.tab").isEnabled)

        val withTabs = agentFileMenuEntries(AgentMenuState(hasActiveTab = true, hasClosedTab = true), actions) { it }
        withTabs.action("menu.reopen.closed.tab").onClick()

        assertTrue(withTabs.action("menu.close.tab").isEnabled)
        assertEquals(listOf(AgentShellCommand.REOPEN_CLOSED_TAB), commands)
    }

    @Test
    fun `edit menu enables editor items only while the text editor shows`() {
        val noWorkspace = agentEditMenuEntries(AgentMenuState(), actions) { it }
        val workspaceOnly = agentEditMenuEntries(AgentMenuState(hasWorkspace = true), actions) { it }
        val editorShown = agentEditMenuEntries(
            AgentMenuState(hasWorkspace = true, isEditorFindAvailable = true, hasEditorSelection = true),
            actions,
        ) { it }
        val editorItems = listOf("menu.find", "menu.replace", "menu.go.to.definition", "menu.find.usages", "menu.add.selection.to.agent")
        val workspaceItems = listOf("menu.find.in.files", "menu.replace.in.files", "menu.go.to.file")

        assertTrue(workspaceItems.none { noWorkspace.action(it).isEnabled })
        assertTrue(editorItems.none { workspaceOnly.action(it).isEnabled })
        assertTrue(workspaceItems.all { workspaceOnly.action(it).isEnabled })
        assertTrue((editorItems + workspaceItems).all { editorShown.action(it).isEnabled })

        editorShown.action("menu.add.selection.to.agent").onClick()
        assertEquals(listOf(AgentShellCommand.ADD_SELECTION_TO_AGENT), commands)
    }

    @Test
    fun `format document follows find usages and is enabled only when the file has a formatter`() {
        val editorShown = AgentMenuState(hasWorkspace = true, isEditorFindAvailable = true)
        val withoutFormatter = agentEditMenuEntries(editorShown, actions) { it }
        val entries = agentEditMenuEntries(editorShown.copy(canFormatDocument = true), actions) { it }
        val labels = entries.map { (it as? MenuEntry.Action)?.label ?: it }

        entries.action("menu.format.document").onClick()

        assertEquals(
            listOf("menu.find.usages", MenuEntry.Separator, "menu.format.document", MenuEntry.Separator),
            labels.subList(labels.indexOf("menu.find.usages"), labels.indexOf("menu.format.document") + 2),
        )
        assertEquals(AppShortcut.FORMAT_DOCUMENT, entries.action("menu.format.document").shortcut)
        assertFalse(withoutFormatter.action("menu.format.document").isEnabled)
        assertTrue(entries.action("menu.format.document").isEnabled)
        assertEquals(listOf(AgentShellCommand.FORMAT_DOCUMENT), commands)
    }

    @Test
    fun `view menu checks visible panels and toggles them`() {
        val entries = agentViewMenuEntries(
            AgentMenuState(hasWorkspace = true, isFilesPanelVisible = false, isAgentPanelVisible = true),
            actions,
        ) { it }

        entries.action("menu.view.files.panel").onClick()

        assertEquals(false, entries.action("menu.view.files.panel").isChecked)
        assertEquals(true, entries.action("menu.view.agent.panel").isChecked)
        assertFalse(entries.action("menu.view.toggle.markdown.preview").isEnabled)
        assertFalse(entries.action("menu.view.next.tab").isEnabled)
        assertNull(entries.action("menu.view.next.tab").isChecked)
        assertEquals(listOf(AgentShellCommand.TOGGLE_FILES_PANEL), commands)
    }

    @Test
    fun `git menu lists the repository views and actions, enabled only with a repository`() {
        val noRepository = agentGitMenuEntries(AgentMenuState(hasWorkspace = true), actions) { it }
        val entries = agentGitMenuEntries(AgentMenuState(hasWorkspace = true, hasGitRepository = true), actions) { it }

        entries.filterIsInstance<MenuEntry.Action>().forEach { it.onClick() }

        assertEquals(
            listOf(
                "repository", "branchCommits", "compareWithBase", "uncommitted", "repoHistory", MenuEntry.Separator,
                "fetch", "pull", "push", MenuEntry.Separator, "switchBranch", "stash", "commit",
            ),
            entries.map { (it as? MenuEntry.Action)?.label?.removePrefix("agents.workspace.git.menu.") ?: it },
        )
        assertTrue(noRepository.filterIsInstance<MenuEntry.Action>().none { it.isEnabled })
        assertTrue(entries.filterIsInstance<MenuEntry.Action>().all { it.isEnabled })
        assertEquals(AgentShellCommand.entries.filter { it.name.startsWith("GIT_") }, commands)
    }

    @Test
    fun `run menu lists quick runs, marks running ones, and enables actions once ready`() {
        val calls = mutableListOf<String>()
        val runActions = QuickRunMenuActions(onRun = { calls += "run:$it" }, onStopAll = { calls += "stop" }, onAdd = { calls += "add" })
        val items = listOf(QuickRunMenuItem("a", "Build", isRunning = false), QuickRunMenuItem("b", "Serve", isRunning = true))

        val entries = agentRunMenuEntries(AgentMenuState(quickRuns = QuickRunMenuState(isReady = true, items = items)), runActions) { it }
        entries.filterIsInstance<MenuEntry.Action>().forEach { it.onClick() }
        val idle = agentRunMenuEntries(
            AgentMenuState(quickRuns = QuickRunMenuState(isReady = true, items = items.map { it.copy(isRunning = false) })),
            runActions,
        ) { it }
        val loading = agentRunMenuEntries(AgentMenuState(quickRuns = QuickRunMenuState(items = items)), runActions) { it }
        val empty = agentRunMenuEntries(AgentMenuState(quickRuns = QuickRunMenuState(isReady = true)), runActions) { it }

        assertEquals(
            listOf("Build", "● Serve", MenuEntry.Separator, "menu.run.stop.all", "menu.run.add"),
            entries.map { (it as? MenuEntry.Action)?.label ?: it },
        )
        assertTrue(entries.filterIsInstance<MenuEntry.Action>().all { it.isEnabled })
        assertEquals(listOf("run:a", "run:b", "stop", "add"), calls)
        assertFalse(idle.action("menu.run.stop.all").isEnabled)
        assertTrue(loading.filterIsInstance<MenuEntry.Action>().none { it.isEnabled })
        assertEquals(listOf("menu.run.empty", MenuEntry.Separator, "menu.run.stop.all", "menu.run.add"), empty.map { (it as? MenuEntry.Action)?.label ?: it })
        assertFalse(empty.action("menu.run.empty").isEnabled)
        assertTrue(empty.action("menu.run.add").isEnabled)
    }

    @Test
    fun `native accelerators exist only for primary-modifier shortcuts without alt or ctrl`() {
        val close = AppShortcut.CLOSE_AGENT_TAB.awtMenuShortcut()
        val reopen = AppShortcut.REOPEN_CLOSED_AGENT_TAB.awtMenuShortcut()

        assertEquals(KeyEvent.VK_W, close?.key)
        assertEquals(false, close?.usesShiftModifier())
        assertEquals(true, reopen?.usesShiftModifier())
        assertNull(AppShortcut.FIND_USAGES.awtMenuShortcut())
        assertNull(AppShortcut.FORMAT_DOCUMENT.awtMenuShortcut())
        assertNull(AppShortcut.NEXT_AGENT_TAB.awtMenuShortcut())
        assertNull(AppShortcut.REVEAL_OPEN_AGENT_FILE.awtMenuShortcut())
    }

    @Test
    fun `menu signature ignores click handlers but tracks enabled and checked states`() {
        val state = AgentMenuState(hasWorkspace = true)
        val other = AgentMenuActions(onCommand = {}, onOpenWorkspace = {})

        assertEquals(
            agentViewMenuEntries(state, actions) { it }.signature(),
            agentViewMenuEntries(state, other) { it }.signature(),
        )
        assertNotEquals(
            agentViewMenuEntries(state, actions) { it }.signature(),
            agentViewMenuEntries(state.copy(isFilesPanelVisible = false), actions) { it }.signature(),
        )
    }
}
