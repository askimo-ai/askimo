/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.core.search.workspace.WorkspaceSearcher
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.model.AgentEditorRevealOrigin
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.git.state.AgentGitRepoDialogController
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.AgentMenuWorkspace
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.agent.run.model.MAX_AGENT_ATTACHMENTS
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.search.state.WorkspaceSearchControllerTest.MemoryWorkspaceSearchHistory
import io.askimo.ui.agent.state.AgentWorkspaceTabStore
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

@AskimoTestHome
class AgentViewSupportTest {

    @TempDir
    lateinit var tempDir: Path

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tabScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterEach
    fun tearDown() {
        AgentWorkspaceDocumentSessions.removeAtOrBelow(tempDir.toString())
        scope.cancel()
        tabScope.cancel()
    }

    @Test
    fun `a narrow window keeps the editor's minimum by shrinking the agent panel before the files panel`() {
        val widths = agentPanelWidths(1200.dp, isWorkspaceExpanded = true, workspacePanelWidth = 900.dp, isChatPanelExpanded = true, chatPanelWidth = 900.dp)

        assertEquals(MIN_CHAT_PANEL_WIDTH, widths.chat)
        assertEquals(160.dp, 1200.dp - widths.workspace - PANEL_RESIZE_HANDLE_WIDTH - widths.chat, "the editor keeps its minimum")
        assertEquals(widths.chat, widths.maxChatDrag)
    }

    @Test
    fun `collapsed panels take the collapsed width and the minimums win in a tiny window`() {
        val collapsed = agentPanelWidths(1000.dp, isWorkspaceExpanded = false, workspacePanelWidth = 300.dp, isChatPanelExpanded = false, chatPanelWidth = 300.dp)
        assertEquals(COLLAPSED_PANEL_WIDTH, collapsed.workspace)
        assertEquals(COLLAPSED_PANEL_WIDTH, collapsed.chat)
        assertEquals(1000.dp - COLLAPSED_PANEL_WIDTH - 160.dp, collapsed.maxWorkspaceDrag)

        val tiny = agentPanelWidths(100.dp, isWorkspaceExpanded = true, workspacePanelWidth = 1.dp, isChatPanelExpanded = true, chatPanelWidth = 1.dp)
        assertEquals(MIN_WORKSPACE_PANEL_WIDTH, tiny.workspace)
        assertEquals(MIN_CHAT_PANEL_WIDTH, tiny.chat)
    }

    @Test
    fun `dragging resizes the files panel rightward and the agent panel leftward within their limits`() {
        val panels = AgentPanelLayout(true, true, workspacePanelWidth = 300.dp, chatPanelWidth = 900.dp)

        panels.resizeWorkspace(50.dp, maxWidth = 1000.dp)
        assertEquals(350.dp, panels.workspacePanelWidth)
        panels.resizeWorkspace(500.dp, maxWidth = 400.dp)
        assertEquals(400.dp, panels.workspacePanelWidth)
        panels.resizeWorkspace((-10_000).dp, maxWidth = 1000.dp)
        assertEquals(MIN_WORKSPACE_PANEL_WIDTH, panels.workspacePanelWidth)

        // A panel wider than the window allows moves from its visible width, not its saved one.
        panels.resizeChat(10.dp, maxWidth = 500.dp)
        assertEquals(490.dp, panels.chatPanelWidth)
        panels.resizeChat((-20).dp, maxWidth = 1000.dp)
        assertEquals(510.dp, panels.chatPanelWidth)
    }

    @Test
    fun `opening and closing a panel is saved as a preference`() {
        val panels = AgentPanelLayout(false, true, 300.dp, 300.dp)

        panels.expandWorkspace()
        panels.updateChatPanelExpanded(false)

        assertTrue(panels.isWorkspaceExpanded)
        assertTrue(PanelLayoutPreferences.getAgentWorkspacePanelExpanded())
        assertFalse(panels.isChatPanelExpanded)
        assertFalse(PanelLayoutPreferences.getAgentChatPanelExpanded())
    }

    @Test
    fun `maximizing chat collapses editor to zero and restores previous panel layout`() {
        val panels = AgentPanelLayout(true, true, workspacePanelWidth = 300.dp, chatPanelWidth = 400.dp)

        panels.toggleChatMaximized()

        val maximized = panels.widths(1200.dp)
        assertFalse(panels.isWorkspaceExpanded)
        assertTrue(panels.isChatPanelExpanded)
        assertEquals(COLLAPSED_PANEL_WIDTH, maximized.workspace)
        assertEquals(maximized.maxChatDrag, maximized.chat)
        assertEquals(0.dp, 1200.dp - maximized.workspace - PANEL_RESIZE_HANDLE_WIDTH - maximized.chat)

        val wider = panels.widths(1600.dp)
        assertEquals(wider.maxChatDrag, wider.chat, "maximized chat should use newly available width")

        panels.resizeChat(300.dp, maxWidth = wider.maxChatDrag)
        val resized = panels.widths(1600.dp)
        assertEquals(300.dp, 1600.dp - resized.workspace - PANEL_RESIZE_HANDLE_WIDTH - resized.chat)

        panels.toggleChatMaximized()

        assertTrue(panels.isWorkspaceExpanded)
        assertTrue(panels.isChatPanelExpanded)
        assertEquals(300.dp, panels.workspacePanelWidth)
        assertEquals(400.dp, panels.chatPanelWidth)
    }

    @Test
    fun `restoring maximized chat preserves previously collapsed panels`() {
        val panels = AgentPanelLayout(false, false, workspacePanelWidth = 300.dp, chatPanelWidth = 400.dp)

        panels.toggleChatMaximized()
        assertFalse(panels.isWorkspaceExpanded)
        assertTrue(panels.isChatPanelExpanded)

        panels.toggleChatMaximized()

        assertFalse(panels.isWorkspaceExpanded)
        assertFalse(panels.isChatPanelExpanded)
    }

    @Test
    fun `opening a history item does not exit maximized chat`() {
        val panels = AgentPanelLayout(true, true, workspacePanelWidth = 300.dp, chatPanelWidth = 400.dp)
        panels.toggleChatMaximized()

        panels.updateChatPanelExpanded(true)

        assertTrue(panels.isChatMaximized)
        assertFalse(panels.isWorkspaceExpanded)
        assertTrue(panels.isChatPanelExpanded)
        val maximized = panels.widths(1200.dp)
        assertEquals(maximized.maxChatDrag, maximized.chat)

        panels.toggleChatMaximized()

        assertTrue(panels.isWorkspaceExpanded)
        assertEquals(300.dp, panels.workspacePanelWidth)
        assertEquals(400.dp, panels.chatPanelWidth)
    }

    @Test
    fun `the tab switcher opens one step from the active tab and wraps around`() {
        val recent = listOf("b", "a", "c")
        val closed = AgentTabSwitcher()

        assertEquals(closed, closed.moved(1, listOf("a"), "a"))
        val forward = closed.moved(1, recent, activePath = "b")
        assertTrue(forward.isVisible)
        assertEquals("a", forward.selectedPath)
        assertEquals("c", closed.moved(-1, recent, activePath = "b").selectedPath)
        assertEquals("a", closed.moved(1, recent, activePath = "gone").selectedPath, "an unknown active tab counts as the first")

        val last = forward.moved(1, recent, "b")
        assertEquals("c", last.selectedPath)
        assertEquals("b", last.moved(1, emptyList(), null).selectedPath, "an open switcher cycles through its own list")
        val empty = AgentTabSwitcher(isVisible = true)
        assertEquals(empty, empty.moved(1, recent, "b"))
    }

    @Test
    fun `the folder picker starts at the open workspace, then the newest recent folder that exists`() {
        val recent = listOf(AgentMenuWorkspace("gone", "/gone", isMissing = true), AgentMenuWorkspace("here", "/here", isMissing = false))

        assertEquals("/open", workspacePickerStartFolder("/open", recent))
        assertEquals("/here", workspacePickerStartFolder(null, recent))
        assertEquals(AskimoHome.skillsWorkspaceDir().toString(), workspacePickerStartFolder(null, recent.take(1)))
    }

    @Test
    fun `without a workspace only Open Workspace and Clone Repository run`() {
        val calls = mutableListOf<String>()
        val actions = AgentHostActions({ calls += "select" }, { calls += "conversation" }, { calls += "picker" }, { calls += "clone" })

        actions.runWithoutWorkspace(AgentShellCommand.FIND)
        actions.runWithoutWorkspace(AgentShellCommand.OPEN_WORKSPACE)
        actions.runWithoutWorkspace(AgentShellCommand.CLONE_REPOSITORY)
        actions.runWithoutWorkspace(AgentShellCommand.CLOSE_TAB)

        assertEquals(listOf("picker", "clone"), calls)
    }

    @Test
    fun `menu commands request editor searches, navigation, formatting and preview toggles with new ids`() {
        val fixture = fixture()
        val controller = fixture.controller

        controller.runShellCommand(AgentShellCommand.FIND)
        assertEquals(AgentEditorSearchRequest.FIND, fixture.view.editorSearchCommand?.request)
        controller.runShellCommand(AgentShellCommand.REPLACE)
        val replace = fixture.view.editorSearchCommand!!
        assertEquals(AgentEditorSearchRequest.REPLACE, replace.request)
        assertEquals(2L, replace.id)
        controller.onSearchCommandHandled(1L)
        assertNotNull(fixture.view.editorSearchCommand, "a stale id leaves the newer command")
        controller.onSearchCommandHandled(replace.id)
        assertNull(fixture.view.editorSearchCommand)

        controller.runShellCommand(AgentShellCommand.FIND_USAGES)
        assertEquals(AgentEditorNavigationAction.FIND_USAGES, fixture.view.editorNavigationCommand?.action)
        controller.onNavigationCommandHandled(fixture.view.editorNavigationCommand!!.id)
        assertNull(fixture.view.editorNavigationCommand)

        controller.runShellCommand(AgentShellCommand.FORMAT_DOCUMENT)
        controller.runShellCommand(AgentShellCommand.TOGGLE_MARKDOWN_PREVIEW)
        assertEquals(1L, fixture.host.editorFormatRequest)
        assertEquals(1L, fixture.host.markdownPreviewToggleRequest)
        controller.onFormatRequestHandled(1L)
        controller.onMarkdownPreviewToggleHandled(1L)
        assertNull(fixture.host.editorFormatRequest)
        assertNull(fixture.host.markdownPreviewToggleRequest)
    }

    @Test
    fun `menu commands toggle panels, open breakpoints once loaded and reach the host`() {
        val fixture = fixture()
        val controller = fixture.controller

        controller.runShellCommand(AgentShellCommand.TOGGLE_FILES_PANEL)
        controller.runShellCommand(AgentShellCommand.TOGGLE_AGENT_PANEL)
        assertTrue(fixture.panels.isWorkspaceExpanded)
        assertTrue(fixture.panels.isChatPanelExpanded)

        controller.runShellCommand(AgentShellCommand.VIEW_BREAKPOINTS)
        assertFalse(fixture.view.isBreakpointsDialogVisible)
        controller.areBreakpointsReady = true
        controller.runShellCommand(AgentShellCommand.VIEW_BREAKPOINTS)
        assertTrue(fixture.view.isBreakpointsDialogVisible)

        controller.runShellCommand(AgentShellCommand.OPEN_WORKSPACE)
        controller.runShellCommand(AgentShellCommand.CLONE_REPOSITORY)
        controller.runShellCommand(AgentShellCommand.SHOW_ALL_WORKSPACES)
        assertEquals(listOf("picker", "clone"), fixture.hostCalls)
        assertEquals(1, fixture.host.showAllWorkspacesRequestKey)
    }

    @Test
    fun `Find in Files opens the files panel on the search, prefilled with the editor selection`() {
        val fixture = fixture()
        val file = fixture.file("Main.kt", "val needle = 1\n")
        fixture.tabs.open(file)
        fixture.host.editorCursor = AgentEditorCursor(file.path, 1, 4, AgentEditorSelection(file.path, 1, 1, "needle"))

        fixture.controller.runShellCommand(AgentShellCommand.REPLACE_IN_FILES)

        assertTrue(fixture.panels.isWorkspaceExpanded)
        assertTrue(fixture.search.isVisible)
        assertTrue(fixture.search.isReplaceMode)
        assertEquals("needle", fixture.search.query)

        val folder = Files.createDirectories(fixture.root.resolve("src")).toFile()
        fixture.controller.findInFolder(folder)
        assertEquals(folder.toPath().toAbsolutePath().normalize(), fixture.search.scopeFolder)
    }

    @Test
    fun `the editor selection is added to the agent and opens its panel`() {
        val fixture = fixture()
        val file = fixture.file("Main.kt", "one\ntwo\n")
        fixture.tabs.open(file)

        fixture.controller.runShellCommand(AgentShellCommand.ADD_SELECTION_TO_AGENT)
        assertTrue(fixture.view.attachments.isEmpty, "nothing is selected")

        fixture.host.editorCursor = AgentEditorCursor(file.path, 2, 0, AgentEditorSelection(file.path, 1, 2, "one\ntwo"))
        fixture.controller.runShellCommand(AgentShellCommand.ADD_SELECTION_TO_AGENT)

        assertEquals(listOf("Main.kt:1-2"), fixture.view.attachments.items.map { it.displayPath })
        assertTrue(fixture.panels.isChatPanelExpanded)
        assertEquals(1, fixture.host.focusAgentInputRequestKey)
    }

    @Test
    fun `adding a file to the agent skips files outside the workspace and puts the active file back in context`() {
        val fixture = fixture()
        val file = fixture.file("Main.kt", "one\n")
        val outside = Files.writeString(tempDir.resolve("outside.txt"), "x").toFile()
        fixture.tabs.open(file)

        fixture.controller.toggleActiveFileSelection()
        assertFalse(fixture.controller.isActiveFileSelected)
        fixture.controller.addFileToAgent(outside)
        assertTrue(fixture.view.attachments.isEmpty)

        fixture.controller.addFileToAgent(file)
        assertTrue(fixture.view.attachments.contains(file))
        assertTrue(fixture.controller.isActiveFileSelected)
        fixture.controller.toggleActiveFileSelection()
        assertEquals(file.path, fixture.view.excludedActiveFilePath)
    }

    @Test
    fun `a full attachment list only accepts a patch that replaces one already attached`() {
        val fixture = fixture()
        val files = (1 until MAX_AGENT_ATTACHMENTS).map { fixture.file("f$it.txt", "$it") }
        fixture.view.attachments = fixture.view.attachments.addAll(files)
        assertTrue(fixture.controller.addPatchToAgent(AgentAttachment.patch("a.txt", "-old")))
        assertTrue(fixture.view.attachments.isFull)

        assertFalse(fixture.controller.canAddPatchToAgent("b.txt"))
        assertFalse(fixture.controller.addPatchToAgent(AgentAttachment.patch("b.txt", "-b")))
        assertTrue(fixture.controller.canAddPatchToAgent("a.txt"))
        assertTrue(fixture.controller.addPatchToAgent(AgentAttachment.patch("a.txt", "+new")))
        assertEquals("+new", fixture.view.attachments.items.single { it.isPatch }.patchContent)

        val extra = fixture.file("extra.txt", "x")
        fixture.tabs.open(extra)
        assertFalse(fixture.controller.canAddActiveFileToAgent)
        fixture.tabs.open(files.first())
        assertTrue(fixture.controller.canAddActiveFileToAgent, "an attached file can still be toggled")
    }

    @Test
    fun `tab shortcuts open Go to File, reveal the active file and only open the switcher with two tabs`() {
        val fixture = fixture()
        val controller = fixture.controller

        assertFalse(controller.handleTabShortcut(AppShortcut.REVEAL_OPEN_AGENT_FILE, null), "no tab to reveal")
        assertFalse(controller.handleTabShortcut(null, TabSwitcherKey.COMMIT), "the switcher is closed")

        val first = fixture.file("a.txt", "a")
        fixture.tabs.open(first)
        assertFalse(controller.handleTabShortcut(AppShortcut.NEXT_AGENT_TAB, null))
        assertTrue(controller.handleTabShortcut(AppShortcut.REVEAL_OPEN_AGENT_FILE, null))
        assertTrue(fixture.panels.isWorkspaceExpanded)
        assertEquals(1, fixture.view.revealOpenFileRequestKey)

        fixture.tabs.open(fixture.file("b.txt", "b"))
        assertTrue(controller.handleTabShortcut(AppShortcut.NEXT_AGENT_TAB, null))
        assertTrue(controller.isFilePickerVisible)
        assertTrue(controller.handleTabShortcut(AppShortcut.OPEN_AGENT_FILE, null))
        assertFalse(fixture.view.tabSwitcher.isVisible, "Go to File replaces the switcher")
        assertTrue(fixture.view.isQuickFileOpenVisible)

        fixture.view.isQuickFileOpenVisible = false
        assertTrue(controller.handleTabShortcut(AppShortcut.PREVIOUS_AGENT_TAB, null))
        assertTrue(controller.handleTabShortcut(null, TabSwitcherKey.DISMISS))
        assertFalse(controller.isFilePickerVisible)
    }

    @Test
    fun `committing the switcher and the select-tab shortcuts switch tabs once the active file is saved`() {
        val fixture = fixture()
        val first = fixture.file("a.txt", "a")
        val second = fixture.file("b.txt", "b")
        val third = fixture.file("c.txt", "c")
        listOf(first, second, third).forEach(fixture.tabs::open)

        assertTrue(fixture.controller.handleTabShortcut(AppShortcut.NEXT_AGENT_TAB, null))
        assertTrue(fixture.controller.handleTabShortcut(null, TabSwitcherKey.COMMIT))
        fixture.awaitIdle()
        assertEquals(second.path, fixture.view.tabs.activePath, "the previously used tab")
        assertFalse(fixture.view.tabSwitcher.isVisible)

        assertTrue(fixture.controller.handleTabShortcut(AppShortcut.SELECT_AGENT_TAB_1, null))
        fixture.awaitIdle()
        assertEquals(first.path, fixture.view.tabs.activePath)
        assertTrue(fixture.controller.handleTabShortcut(AppShortcut.SELECT_AGENT_TAB_9, null), "a missing tab still uses the key")
        fixture.awaitIdle()
        assertEquals(first.path, fixture.view.tabs.activePath)
        assertEquals(fixture.view.tabs, fixture.tabStore.get(fixture.workspace.id, fixture.workspace.path))
    }

    @Test
    fun `closing and reopening the active tab go through the saved tabs`() {
        val fixture = fixture()
        val first = fixture.file("a.txt", "a")
        val second = fixture.file("b.txt", "b")
        fixture.tabs.open(first)
        fixture.tabs.open(second)

        fixture.controller.runShellCommand(AgentShellCommand.CLOSE_TAB)
        fixture.awaitIdle()
        assertEquals(listOf(first.path), fixture.view.tabs.paths)

        fixture.controller.runShellCommand(AgentShellCommand.REOPEN_CLOSED_TAB)
        fixture.awaitIdle()
        assertEquals(listOf(first.path, second.path), fixture.view.tabs.paths)
        assertEquals(second.path, fixture.view.tabs.activePath)

        fixture.controller.runShellCommand(AgentShellCommand.PREVIOUS_TAB)
        fixture.awaitIdle()
        assertEquals(first.path, fixture.view.tabs.activePath)
    }

    @Test
    fun `a request to open another workspace switches to it once and leaves the request to the new view`() {
        val fixture = fixture()
        val other = Files.createDirectories(tempDir.resolve("other")).toFile()
        val consumed = mutableListOf<AgentOpenRequest>()
        val request = AgentOpenRequest(id = 7, workspacePath = other.path, conversationId = "c1")

        fixture.controller.handleExternalOpenRequest(request) { consumed.add(it) }
        assertEquals(listOf("select:${other.absoluteFile.normalize().path}"), fixture.hostCalls)
        assertTrue(consumed.isEmpty())

        fixture.controller.handleExternalOpenRequest(request) { consumed.add(it) }
        assertEquals(listOf(request), consumed, "a second delivery is consumed here")
        assertEquals(1, fixture.hostCalls.size, "without switching or opening again")
    }

    @Test
    fun `a request for a missing folder is consumed without switching`() {
        val fixture = fixture()
        val request = AgentOpenRequest(id = 3, workspacePath = tempDir.resolve("missing").toString(), conversationId = "c1")
        var consumed = 0

        fixture.controller.handleExternalOpenRequest(request) {
            consumed++
            true
        }

        assertEquals(1, consumed)
        assertTrue(fixture.hostCalls.isEmpty())
    }

    @Test
    fun `a request for this workspace opens its conversation or starts a new one once consumed`() {
        val fixture = fixture()

        fixture.controller.handleExternalOpenRequest(AgentOpenRequest(id = 1, workspacePath = fixture.workspace.path, conversationId = "c1")) { true }
        assertEquals(listOf("conversation:c1"), fixture.hostCalls)

        fixture.controller.handleExternalOpenRequest(AgentOpenRequest(id = 2, isNewConversation = true)) { false }
        assertEquals(0, fixture.newConversationRequestKey.intValue, "a request another view consumed is ignored")

        fixture.controller.handleExternalOpenRequest(AgentOpenRequest(id = 3, isNewConversation = true)) { true }
        assertEquals(1, fixture.newConversationRequestKey.intValue)
        assertTrue(fixture.panels.isChatPanelExpanded)
    }

    @Test
    fun `a search match opens its file and a reveal that fails marks the search stale`() {
        val fixture = fixture()
        val file = fixture.file("Main.kt", "val needle = 1\n")
        val match = SearchMatch(1, 4, 10, "needle", SearchPreview("val needle = 1", 4, 10, isCutAtStart = false, isCutAtEnd = false))

        fixture.tabs.openSearchMatch(WorkspaceSearchFileResult(file.path, "Main.kt", listOf(match), isFromOpenBuffer = false), match)

        val reveal = fixture.view.editorRevealRequest!!
        assertEquals(file.absoluteFile.normalize().path, fixture.view.tabs.activePath)
        assertEquals(AgentEditorRevealOrigin.SEARCH, reveal.origin)
        assertEquals(1, reveal.line)
        fixture.controller.onRevealHandled(reveal.id + 1, isRevealed = false)
        assertNotNull(fixture.view.editorRevealRequest, "another reveal's answer is ignored")
        fixture.controller.onRevealHandled(reveal.id, isRevealed = false)
        assertNull(fixture.view.editorRevealRequest)
        assertEquals(setOf(reveal.path), fixture.search.stalePaths)
    }

    @Test
    fun `Go to Line reveals a line of the active tab and a tab change drops requests for other files`() {
        val fixture = fixture()
        fixture.tabs.goToLine(3)
        assertNull(fixture.view.editorRevealRequest, "no tab is open")

        val first = fixture.file("a.txt", "a\nb\nc\n")
        fixture.tabs.open(first)
        fixture.tabs.goToLine(3)
        assertEquals(3, fixture.view.editorRevealRequest?.line)
        assertEquals(AgentEditorRevealOrigin.GO_TO_LINE, fixture.view.editorRevealRequest?.origin)

        fixture.controller.toggleActiveFileSelection()
        fixture.tabs.onActiveTabChanged()
        assertNotNull(fixture.view.editorRevealRequest, "the request is for the active file")
        assertNull(fixture.view.excludedActiveFilePath)

        fixture.tabs.open(fixture.file("b.txt", "b"))
        fixture.tabs.onActiveTabChanged()
        assertNull(fixture.view.editorRevealRequest)
    }

    @Test
    fun `a link opens its file, shows its changes and reveals its lines`() = runBlocking {
        val fixture = fixture()
        val file = fixture.file("Main.kt", "a\nb\nc\n")

        fixture.tabs.openLinkedFile(OpenFileInEditorEvent(file.path, line = 2, endLine = 3, shouldShowChanges = true))

        assertEquals(file.path, fixture.view.tabs.activePath)
        val changes = fixture.view.editorChangesRequest!!
        assertEquals(file.path, changes.path)
        val reveal = fixture.view.editorRevealRequest!!
        assertEquals(AgentEditorRevealOrigin.LINK, reveal.origin)
        assertEquals(2 to 3, reveal.line to reveal.endLine)
        fixture.tabs.onChangesRequestHandled(changes.id)
        assertNull(fixture.view.editorChangesRequest)
    }

    @Test
    fun `a link to a text file outside the workspace opens it in the editor`() = runBlocking {
        val fixture = fixture()
        val plan = Files.writeString(Files.createDirectories(tempDir.resolve("session")).resolve("plan.md"), "# Plan\n\nstep\n").toFile()

        fixture.tabs.openLinkedFile(OpenFileInEditorEvent(plan.path, line = 3))

        assertEquals(plan.absoluteFile.normalize().path, fixture.view.tabs.activePath)
        assertEquals(3, fixture.view.editorRevealRequest?.line)
        assertTrue(fixture.externallyOpened.isEmpty())
    }

    @Test
    fun `a link outside the workspace the editor can't show opens in the default app, and a folder is ignored`() = runBlocking {
        val fixture = fixture()
        val image = Files.write(tempDir.resolve("image.png"), byteArrayOf(0x89.toByte(), 0, 1)).toFile()

        fixture.tabs.openLinkedFile(OpenFileInEditorEvent(image.path))
        fixture.tabs.openLinkedFile(OpenFileInEditorEvent(tempDir.toString()))

        assertEquals(listOf(image.absoluteFile.normalize()), fixture.externallyOpened)
        assertTrue(fixture.view.tabs.paths.isEmpty())
    }

    @Test
    fun `deleting a folder closes the tabs below it`() {
        val fixture = fixture()
        val nested = Files.createDirectories(fixture.root.resolve("src"))
        val inside = Files.writeString(nested.resolve("a.txt"), "a").toFile()
        val outside = fixture.file("b.txt", "b")
        fixture.tabs.open(inside)
        fixture.tabs.open(outside)

        fixture.tabs.deleteFile(nested.toFile())

        assertEquals(listOf(outside.path), fixture.view.tabs.paths)
        assertEquals(fixture.view.tabs, fixture.tabStore.get(fixture.workspace.id, fixture.workspace.path))
    }

    private fun fixture(): Fixture = Fixture(Files.createDirectories(tempDir.resolve("workspace")), scope, tabScope)

    /** Tab changes run on [tabScope], apart from the search's jobs, so that a test can wait for them. */
    private class Fixture(val root: Path, scope: CoroutineScope, private val tabScope: CoroutineScope) {
        val workspace = Workspace(name = "workspace", path = root.toString())
        val view = AgentWorkspaceViewState(AgentWorkspaceTabs(), AgentAttachmentSet(root.toFile()))
        val host = AgentEditorHostState()
        val panels = AgentPanelLayout(false, false, 300.dp, 300.dp)
        val tabStore = MemoryTabStore()
        val externallyOpened = mutableListOf<File>()
        val tabs = AgentWorkspaceTabsController(workspace, root.toFile(), view, host, panels, tabScope, tabStore) { externallyOpened += it }
        val search = WorkspaceSearchController(root.toFile(), scope, NoSearcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory())
        val newConversationRequestKey = mutableIntStateOf(0)
        val hostCalls = mutableListOf<String>()
        val controller = AgentViewController(
            tabs = tabs,
            searchController = search,
            navigationController = CodeNavigationController(root.toFile(), scope),
            repoDialog = AgentGitRepoDialogController(),
            newConversationRequestKey = newConversationRequestKey,
            hostActions = AgentHostActions(
                selectWorkspace = { hostCalls += "select:${it.path}" },
                openConversation = { hostCalls += "conversation:$it" },
                openWorkspaceFromPicker = { hostCalls += "picker" },
                showCloneDialog = { hostCalls += "clone" },
            ),
        )

        fun file(name: String, text: String): File = Files.writeString(root.resolve(name), text).toFile()

        /** Waits for the tab changes launched so far, which save the active file first. */
        fun awaitIdle() = runBlocking {
            withTimeout(5_000) {
                while (true) {
                    val running = tabScope.coroutineContext.job.children.toList()
                    if (running.none { it.isActive }) break
                    running.forEach { it.join() }
                }
            }
        }
    }

    private class MemoryTabStore : AgentWorkspaceTabStore {
        private val tabs = ConcurrentHashMap<String, AgentWorkspaceTabs>()

        override fun get(workspaceId: String, workspaceRoot: String): AgentWorkspaceTabs = tabs[workspaceId] ?: AgentWorkspaceTabs()

        override fun set(workspaceId: String, workspaceRoot: String, tabs: AgentWorkspaceTabs) {
            this.tabs[workspaceId] = tabs
        }
    }

    private object NoSearcher : WorkspaceSearcher {
        override fun search(request: WorkspaceSearchRequest, openBuffers: List<OpenBufferSnapshot>): Flow<WorkspaceSearchEvent> = flowOf(WorkspaceSearchEvent.Completed(0, 0, isTruncated = false))
    }
}
