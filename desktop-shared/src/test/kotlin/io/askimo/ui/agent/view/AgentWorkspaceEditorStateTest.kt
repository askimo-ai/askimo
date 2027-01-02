/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.config.AppConfig
import io.askimo.core.config.EditorConfig
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.diff.UnifiedLineDiff
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.git.model.AgentGitFileDiff
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.git.model.gitFileHistoryCommand
import io.askimo.ui.agent.git.model.gitShowCommand
import io.askimo.ui.agent.git.state.AgentGitChangesSnapshot
import io.askimo.ui.agent.git.state.AgentGitDialogRequest
import io.askimo.ui.agent.git.state.AgentGitDialogView
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

@AskimoTestHome
class AgentWorkspaceEditorStateTest {

    @TempDir
    lateinit var tempDir: Path

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val removedStates = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        // Neither autosave nor the poll for external changes runs during a test: only an explicit save writes a file.
        AppConfig.updateField("editor.autosaveDelayMillis", EditorConfig.MAX_AUTOSAVE_DELAY_MILLIS)
        AppConfig.updateField("editor.externalChangePollMillis", EditorConfig.MAX_EXTERNAL_CHANGE_POLL_MILLIS)
    }

    @AfterEach
    fun tearDown() {
        AgentWorkspaceDocumentSessions.removeAtOrBelow(tempDir.toString())
        scope.cancel()
    }

    @Test
    fun `closing from a tab closes that tab, the others, the tabs on one side, or all of them`() {
        val tabs = AgentWorkspaceTabs(paths = listOf("/w/a", "/w/b", "/w/c", "/w/d"), activePath = "/w/b")

        assertEquals(listOf("/w/b"), tabs.pathsToClose(AgentTabCloseScope.TAB, "/w/b"))
        assertEquals(listOf("/w/a", "/w/c", "/w/d"), tabs.pathsToClose(AgentTabCloseScope.OTHERS, "/w/b"))
        assertEquals(listOf("/w/a"), tabs.pathsToClose(AgentTabCloseScope.LEFT, "/w/b"))
        assertEquals(listOf("/w/c", "/w/d"), tabs.pathsToClose(AgentTabCloseScope.RIGHT, "/w/b"))
        assertEquals(tabs.paths, tabs.pathsToClose(AgentTabCloseScope.ALL, "/w/b"))
        assertEquals(emptyList<String>(), tabs.pathsToClose(AgentTabCloseScope.LEFT, "/w/closed"))
        assertEquals(emptyList<String>(), tabs.pathsToClose(AgentTabCloseScope.RIGHT, "/w/closed"))
    }

    @Test
    fun `the tab menu enables closing others or one side only when there are tabs there`() {
        val tabs = AgentWorkspaceTabs(paths = listOf("/w/a", "/w/b", "/w/c"), activePath = "/w/a")
        val single = AgentWorkspaceTabs(paths = listOf("/w/a"), activePath = "/w/a")

        assertTrue(tabs.canClose(AgentTabCloseScope.OTHERS, "/w/a"))
        assertFalse(single.canClose(AgentTabCloseScope.OTHERS, "/w/a"))
        assertFalse(tabs.canClose(AgentTabCloseScope.LEFT, "/w/a"))
        assertTrue(tabs.canClose(AgentTabCloseScope.LEFT, "/w/b"))
        assertTrue(tabs.canClose(AgentTabCloseScope.RIGHT, "/w/b"))
        assertFalse(tabs.canClose(AgentTabCloseScope.RIGHT, "/w/c"))
        assertTrue(single.canClose(AgentTabCloseScope.TAB, "/w/a"))
        assertTrue(single.canClose(AgentTabCloseScope.ALL, "/w/a"))
    }

    @Test
    fun `a tab title adds the folder name only when another open tab has the same file name`() {
        val paths = listOf("/w/app/Main.kt", "/w/lib/Main.kt", "/w/app/Util.kt")

        assertEquals("Main.kt — app", editorTabTitle("/w/app/Main.kt", paths))
        assertEquals("Main.kt — lib", editorTabTitle("/w/lib/Main.kt", paths))
        assertEquals("Util.kt", editorTabTitle("/w/app/Util.kt", paths))
    }

    @Test
    fun `the open tabs menu matches the file name or the workspace path, ignoring case`() {
        val workDir = tempDir.toFile()
        val main = File(workDir, "app/src/Main.kt").path
        val readme = File(workDir, "docs/README.md").path
        val paths = listOf(main, readme)

        assertEquals(paths, openTabsMatching(paths, workDir, "  "))
        assertEquals(listOf(main), openTabsMatching(paths, workDir, "main"))
        assertEquals(listOf(readme), openTabsMatching(paths, workDir, "DOCS/"))
        assertEquals(listOf(main), openTabsMatching(paths, workDir, "app/src"))
        assertEquals(emptyList<String>(), openTabsMatching(paths, workDir, "missing"))
    }

    @Test
    fun `the tab strip arrows scroll one tab at a time and stop at either end`() {
        assertEquals(1, tabStripScrollTarget(firstVisible = 2, direction = -1, itemCount = 5))
        assertEquals(0, tabStripScrollTarget(firstVisible = 0, direction = -1, itemCount = 5))
        assertEquals(3, tabStripScrollTarget(firstVisible = 2, direction = 1, itemCount = 5))
        assertEquals(4, tabStripScrollTarget(firstVisible = 4, direction = 1, itemCount = 5))
    }

    @Test
    fun `a Markdown tab toggles between its source and preview while other files cannot toggle`() {
        val state = newState()

        assertEquals(AgentDocumentEditorMode.EDIT, state.modeOf("/w/README.md", MarkdownEditor))
        assertTrue(state.toggleMode("/w/README.md", MarkdownEditor))
        assertEquals(AgentDocumentEditorMode.PREVIEW, state.modeOf("/w/README.md", MarkdownEditor))
        assertTrue(state.toggleMode("/w/README.md", MarkdownEditor))
        assertEquals(AgentDocumentEditorMode.EDIT, state.modeOf("/w/README.md", MarkdownEditor))

        assertFalse(state.toggleMode("/w/Main.kt", StandardDocumentEditor))
        assertFalse(state.toggleMode(null, MarkdownEditor))
        assertFalse(state.toggleMode("/w/README.md", null))
        assertEquals(setOf("/w/README.md"), state.editorModes.keys)
    }

    @Test
    fun `find switches a preview to the source and belongs to the tab it was asked for`() {
        val state = newState()
        state.selectMode("/w/README.md", AgentDocumentEditorMode.PREVIEW)

        state.requestSearch("/w/README.md", AgentEditorSearchRequest.REPLACE)

        assertEquals(AgentDocumentEditorMode.EDIT, state.modeOf("/w/README.md", MarkdownEditor))
        assertEquals(AgentEditorSearchRequest.REPLACE, state.searchRequestFor("/w/README.md"))
        assertNull(state.searchRequestFor("/w/Main.kt"))
        state.onActivePathChanged("/w/README.md")
        assertEquals(AgentEditorSearchRequest.REPLACE, state.searchRequestFor("/w/README.md"))
        state.onSearchRequestHandled()
        assertNull(state.searchRequestFor("/w/README.md"))

        // A request the editor has not taken is dropped once another tab becomes active, even when the first returns.
        state.requestSearch("/w/README.md", AgentEditorSearchRequest.FIND)
        state.onActivePathChanged("/w/Main.kt")
        state.onActivePathChanged("/w/README.md")
        assertNull(state.searchRequestFor("/w/README.md"))
    }

    @Test
    fun `a line to reveal switches a Markdown preview to its source`() {
        val state = newState()
        state.selectMode("/w/README.md", AgentDocumentEditorMode.PREVIEW)

        state.showTextEditorFor("/w/README.md", MarkdownEditor)
        state.showTextEditorFor("/w/Main.kt", StandardDocumentEditor)
        state.showTextEditorFor("/w/other.md", null)

        assertEquals(AgentDocumentEditorMode.EDIT, state.modeOf("/w/README.md", MarkdownEditor))
        assertEquals(setOf("/w/README.md"), state.editorModes.keys)
    }

    @Test
    fun `closed tabs lose their saved editor state, their mode and their Git blame`() {
        val state = newState(initialTabs = listOf("/w/a.md", "/w/b.md"))
        state.selectMode("/w/a.md", AgentDocumentEditorMode.PREVIEW)
        state.selectMode("/w/b.md", AgentDocumentEditorMode.PREVIEW)
        state.toggleGitBlame("/w/a.md")
        state.toggleGitBlame("/w/b.md")

        state.forgetClosedTabs(listOf("/w/b.md", "/w/c.md"))

        assertEquals(listOf("/w/a.md"), removedStates)
        assertEquals(setOf("/w/b.md"), state.editorModes.keys)
        assertFalse(state.isGitBlameEnabled("/w/a.md"))
        assertTrue(state.isGitBlameEnabled("/w/b.md"))

        state.toggleGitBlame("/w/b.md")
        state.forgetClosedTabs(emptyList())
        assertEquals(listOf("/w/a.md", "/w/b.md", "/w/c.md"), removedStates)
        assertFalse(state.isGitBlameEnabled("/w/b.md"))
    }

    @Test
    fun `a line opened from the Git dialog wins over the caller's and is handled without the caller`() {
        val state = newState()
        val callerRequest = AgentEditorRevealRequest(id = 7, path = "/w/a.kt", line = 1, startColumn = 0, endColumn = 0, matchedText = "")
        val callerHandled = mutableListOf<Pair<Long, Boolean>>()
        state.gitDialog.open(dialogRequest("/w/a.kt"))

        state.gitDialog.openLine(12)
        val dialogLine = state.revealRequest(callerRequest)
        assertNotNull(dialogLine)
        assertEquals(12, dialogLine!!.line)
        assertTrue(dialogLine.id < 0)

        state.onRevealHandled(dialogLine.id, true) { id, isRevealed -> callerHandled += id to isRevealed }
        assertEquals(emptyList<Pair<Long, Boolean>>(), callerHandled)
        assertSame(callerRequest, state.revealRequest(callerRequest))

        state.onRevealHandled(callerRequest.id, false) { id, isRevealed -> callerHandled += id to isRevealed }
        assertEquals(listOf(7L to false), callerHandled)
    }

    @Test
    fun `an agent's first change is revealed once per open tab and is handled without the caller`() {
        val state = newState()
        val callerHandled = mutableListOf<Long>()

        state.revealFirstAgentChangeOnce("/w/a.kt", 12)
        val first = state.revealRequest(null)
        assertEquals(12, first?.line)
        state.onRevealHandled(first!!.id, true) { id, _ -> callerHandled += id }
        assertNull(state.revealRequest(null))

        state.revealFirstAgentChangeOnce("/w/a.kt", 12)
        assertNull(state.revealRequest(null), "a later visit keeps the caret where the user left it")

        state.forgetClosedTabs(emptyList())
        state.revealFirstAgentChangeOnce("/w/a.kt", 3)
        assertEquals(3, state.revealRequest(null)?.line)
        assertEquals(emptyList<Long>(), callerHandled)
    }

    @Test
    fun `closing saved tabs removes their documents and saved state before telling the caller`() {
        val state = newState()
        val first = file("first.txt", "one\n")
        val second = file("second.txt", "two\n")
        val firstSession = loaded(first)
        loaded(second)
        val selected = mutableListOf<String>()
        var closedCount = 0

        state.closeTabs(listOf(first.path, second.path, first.path), { selected += it }) { closedCount++ }
        awaitIdle()

        assertEquals(1, closedCount)
        assertEquals(emptyList<String>(), selected)
        assertEquals(listOf(first.path, second.path, first.path), removedStates)
        assertNull(AgentWorkspaceDocumentSessions.find(second.path))
        assertNotSame(firstSession, AgentWorkspaceDocumentSessions.get(first.path))
    }

    @Test
    fun `a tab that cannot be saved stays open and becomes active instead of closing`() {
        val state = newState()
        val saved = file("saved.txt", "saved\n")
        val unsaved = file("unsaved.txt", "unsaved\n")
        loaded(saved)
        val unsavedSession = conflicted(unsaved)
        state.contextMenuPath = saved.path
        val selected = mutableListOf<String>()
        var closedCount = 0

        state.closeTabs(listOf(saved.path, unsaved.path), { selected += it }) { closedCount++ }
        awaitIdle()

        assertEquals(listOf(unsaved.path), selected)
        assertEquals(0, closedCount)
        assertEquals(emptyList<String>(), removedStates)
        assertNull(state.contextMenuPath)
        assertSame(unsavedSession, AgentWorkspaceDocumentSessions.find(unsaved.path))
    }

    @Test
    fun `switching tabs saves the active file first and stays on it when it cannot be saved`() {
        val state = newState()
        val saved = file("saved.txt", "saved\n")
        val unsaved = file("unsaved.txt", "unsaved\n")
        loaded(saved)
        conflicted(unsaved)
        val selected = mutableListOf<String>()

        state.selectTab(unsaved.path, saved.path) { selected += it }
        awaitIdle()
        assertEquals(emptyList<String>(), selected)

        state.selectTab(saved.path, unsaved.path) { selected += it }
        awaitIdle()
        state.selectTab(null, saved.path) { selected += it }
        awaitIdle()
        state.selectTab(unsaved.path, unsaved.path) { selected += it }
        awaitIdle()
        assertEquals(listOf(unsaved.path, saved.path, unsaved.path), selected)
    }

    @Test
    fun `a confirmed revert restores HEAD unless the file changed, and a refused one stays open as a conflict`() {
        val state = newState()
        val clean = loaded(file("clean.txt", "edited\n"))

        state.requestRevert("clean.txt", clean, baseline = "head\n")
        state.confirmRevert(state.pendingRevert!!, isConflict = true)
        assertNull(state.pendingRevert)
        assertEquals("edited\n", clean.state.value.text)

        state.requestRevert("clean.txt", clean, baseline = "head\n")
        state.confirmRevert(state.pendingRevert!!, isConflict = false)
        assertNull(state.pendingRevert)
        assertEquals("head\n", clean.state.value.text)

        val changedOnDisk = conflicted(file("changed.txt", "original\n"))
        state.requestRevert("changed.txt", changedOnDisk, baseline = "head\n")
        val request = state.pendingRevert!!
        state.confirmRevert(request, isConflict = false)
        assertEquals(request.copy(isConflicted = true), state.pendingRevert)

        state.dismissRevert()
        assertNull(state.pendingRevert)
    }

    @Test
    fun `the Git dialog's actions close it before adding the diff, reverting or opening a terminal`() {
        val state = newState()
        val session = loaded(file("src/Main.kt", "edited\n"))
        val dialog = dialogRequest(File(tempDir.toFile(), "src/Main.kt").path, displayPath = "src/Main.kt")
        val changes = AgentGitChangesSnapshot(UnifiedLineDiff(emptyList(), "the patch"), "head\n", session)
        val added = mutableListOf<AgentAttachment>()
        val terminals = mutableListOf<Triple<File, String, String>>()
        val runInTerminal = { directory: File, command: String, title: String -> terminals += Triple(directory, command, title) }

        state.gitDialog.open(dialog)
        assertFalse(state.addDialogChangesToAgent(dialog, changes, null))
        assertFalse(
            state.addDialogChangesToAgent(dialog, changes) {
                added += it
                false
            },
        )
        assertNotNull(state.gitDialog.request)
        assertTrue(
            state.addDialogChangesToAgent(dialog, changes) {
                added += it
                true
            },
        )
        assertNull(state.gitDialog.request)
        assertEquals(listOf("the patch", "the patch"), added.map { it.patchContent })
        assertEquals("src/Main.kt", added.last().relativePath)

        state.gitDialog.open(dialog)
        state.requestRevertFromDialog(dialog, changes)
        assertNull(state.gitDialog.request)
        assertEquals(AgentGitRevertRequest("src/Main.kt", session, "head\n"), state.pendingRevert)

        state.gitDialog.open(dialog)
        state.openCommitInTerminal(tempDir, commit("0123456789abcdef0123456789abcdef01234567"), runInTerminal)
        assertNull(state.gitDialog.request)
        state.gitDialog.open(dialog)
        state.openHistoryInTerminal(dialog, runInTerminal)
        assertNull(state.gitDialog.request)

        assertEquals(tempDir.toFile(), terminals[0].first)
        assertEquals(gitShowCommand("0123456789abcdef0123456789abcdef01234567"), terminals[0].second)
        assertEquals(File(tempDir.toFile(), "src"), terminals[1].first)
        assertEquals(gitFileHistoryCommand("Main.kt"), terminals[1].second)
        assertTrue(terminals.all { it.third.isNotBlank() })
    }

    @Test
    fun `the editor's Git actions open the dialog views and Revert only when there is a diff or history`() {
        val state = newState()
        val session = loaded(file("Main.kt", "edited\n"))
        val ready = AgentGitFileDiff.Ready("head\n", "edited\n", UnifiedLineDiff(emptyList(), "the patch"))
        val repoRoot = tempDir
        val added = mutableListOf<AgentAttachment>()
        val git = AgentEditorGitActions("/w/Main.kt", "Main.kt", session, ready, historyRepoRoot = repoRoot, state = state)

        assertEquals("head\n", git.changes?.baseline)
        git.compareWithHead!!()
        assertEquals(AgentGitDialogView.Changes, state.gitDialog.request?.view)
        assertEquals(repoRoot, state.gitDialog.request?.repoRoot)
        assertSame(session, state.gitDialog.request?.changes?.session)

        git.showHistory!!()
        assertEquals(AgentGitDialogView.History(), state.gitDialog.request?.view)

        git.revertToHead!!()
        assertEquals(AgentGitRevertRequest("Main.kt", session, "head\n"), state.pendingRevert)

        assertNull(git.addDiffToAgent(null))
        git.addDiffToAgent {
            added += it
            true
        }!!()
        assertEquals("the patch", added.single().patchContent)

        // Without a diff or history, only a blame commit can open the dialog, in the commit's repository.
        val otherRepo = tempDir.resolve("other")
        val ref = GitCommitRef(otherRepo, "abc", "Main.kt", previousCommitId = null, previousPath = null)
        listOf(
            AgentGitFileDiff.Ready("same\n", "same\n", UnifiedLineDiff(emptyList(), "")),
            AgentGitFileDiff.NoChanges,
        ).forEach { diff ->
            state.gitDialog.close()
            val noDiff = AgentEditorGitActions("/w/Main.kt", "Main.kt", session, diff, historyRepoRoot = null, state = state)
            assertNull(noDiff.readyDiff)
            assertNull(noDiff.changes)
            assertNull(noDiff.showHistory)
            assertNull(noDiff.compareWithHead)
            assertNull(noDiff.revertToHead)
            assertNull(noDiff.addDiffToAgent { true })
            noDiff.openChanges()
            assertNull(state.gitDialog.request)

            noDiff.openCommit(ref)
            assertEquals(AgentGitDialogView.History(initialCommit = ref), state.gitDialog.request?.view)
            assertEquals(otherRepo, state.gitDialog.request?.repoRoot)
            assertNull(state.gitDialog.request?.changes)
        }
    }

    @Test
    fun `the tab actions close the chosen tabs after saving and tell the caller which close it was`() {
        val state = newState()
        val paths = listOf("a.txt", "b.txt", "c.txt").map { file(it, "$it\n").also(::loaded).path }
        val tabs = AgentWorkspaceTabs(paths = paths, activePath = paths[1])
        val calls = mutableListOf<String>()
        val actions = AgentEditorTabActions(
            state = state,
            tabs = tabs,
            onSelectTab = { calls += "select ${File(it).name}" },
            onCloseTab = { calls += "close ${File(it).name}" },
            onCloseOthers = { calls += "others ${File(it).name}" },
            onCloseToLeft = { calls += "left ${File(it).name}" },
            onCloseToRight = { calls += "right ${File(it).name}" },
            onCloseAll = { calls += "all" },
        )

        actions.openContextMenu(paths[1])
        assertEquals(paths[1], state.contextMenuPath)
        actions.closeFromContextMenu(AgentTabCloseScope.LEFT, paths[1])
        assertNull(state.contextMenuPath)
        awaitIdle()
        AgentTabCloseScope.entries.forEach { closeScope ->
            actions.close(closeScope, paths[1])
            awaitIdle()
        }
        assertEquals(
            listOf("left b.txt", "close b.txt", "others b.txt", "left b.txt", "right b.txt", "all"),
            calls,
        )
        assertFalse(actions.canClose(AgentTabCloseScope.RIGHT, paths[2]))

        state.showOpenTabsMenu()
        actions.selectFromOpenTabsMenu(paths[0])
        awaitIdle()
        assertFalse(state.isOpenTabsMenuExpanded)
        assertEquals("select a.txt", calls.last())
    }

    @Test
    fun `opening the open tabs menu clears its previous filter`() {
        val state = newState()
        state.openTabsFilter = "main"

        state.showOpenTabsMenu()

        assertTrue(state.isOpenTabsMenuExpanded)
        assertEquals("", state.openTabsFilter)
        state.dismissOpenTabsMenu()
        assertFalse(state.isOpenTabsMenuExpanded)
    }

    private fun newState(initialTabs: List<String> = emptyList()) = AgentWorkspaceEditorState(scope, { removedStates += it }, initialTabs)

    private fun file(name: String, text: String): File = File(tempDir.toFile(), name).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun loaded(file: File): AgentWorkspaceDocumentSession = runBlocking {
        val session = AgentWorkspaceDocumentSessions.get(file.path)
        withTimeout(5_000.milliseconds) { session.state.first { it.isLoaded } }
        session
    }

    /** A session with an edit it cannot save, because its file changed on disk meanwhile. */
    private fun conflicted(file: File): AgentWorkspaceDocumentSession = runBlocking {
        val session = loaded(file)
        session.updateText("edited in the editor\n")
        file.writeText("changed on disk by another program\n")
        assertEquals(AgentWorkspaceSaveResult.CONFLICT, session.saveNow())
        session
    }

    private fun awaitIdle() = runBlocking {
        withTimeout(5_000.milliseconds) {
            while (true) {
                val running = scope.coroutineContext.job.children.toList()
                if (running.none { it.isActive }) break
                running.joinAll()
            }
        }
    }

    private fun dialogRequest(path: String, displayPath: String = File(path).name) = AgentGitDialogRequest(
        path = path,
        displayPath = displayPath,
        view = AgentGitDialogView.Changes,
        changes = null,
        repoRoot = null,
    )

    private fun commit(id: String) = VcsCommit(
        id = id,
        parentIds = emptyList(),
        author = "Test Author",
        authorEmail = "test@example.com",
        authorTime = 0,
        subject = "subject",
        body = "",
        path = "src/Main.kt",
    )
}
