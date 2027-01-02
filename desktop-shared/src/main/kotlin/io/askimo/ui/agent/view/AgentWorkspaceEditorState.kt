/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.setValue
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.vcs.VcsCommit
import io.askimo.ui.agent.common.model.AgentEditorRevealOrigin
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.git.model.AgentGitFileDiff
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.git.model.gitFileHistoryCommand
import io.askimo.ui.agent.git.model.gitShowCommand
import io.askimo.ui.agent.git.state.AgentGitChangesSnapshot
import io.askimo.ui.agent.git.state.AgentGitDialogController
import io.askimo.ui.agent.git.state.AgentGitDialogRequest
import io.askimo.ui.agent.git.state.AgentGitDialogView
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.model.agentEditorDisplayPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Path

/** Which tabs a close action from a tab's context menu closes, and the menu item's label. */
internal enum class AgentTabCloseScope(val labelKey: String) {
    TAB("action.close"),
    OTHERS("agents.editor.tab.close.others"),
    LEFT("agents.editor.tab.close.left"),
    RIGHT("agents.editor.tab.close.right"),
    ALL("agents.editor.tab.close.all"),
}

/** The tabs that closing [scope] from [path]'s tab closes; none to the left or right of a tab that is not open. */
internal fun AgentWorkspaceTabs.pathsToClose(scope: AgentTabCloseScope, path: String): List<String> {
    val index = paths.indexOf(path)
    return when (scope) {
        AgentTabCloseScope.TAB -> listOf(path)
        AgentTabCloseScope.OTHERS -> paths.filterNot { it == path }
        AgentTabCloseScope.LEFT -> if (index >= 0) paths.take(index) else emptyList()
        AgentTabCloseScope.RIGHT -> if (index >= 0) paths.drop(index + 1) else emptyList()
        AgentTabCloseScope.ALL -> paths
    }
}

/** Whether [path]'s context menu enables closing [scope]: only when there is another tab on that side. */
internal fun AgentWorkspaceTabs.canClose(scope: AgentTabCloseScope, path: String): Boolean = when (scope) {
    AgentTabCloseScope.OTHERS -> paths.size > 1
    AgentTabCloseScope.LEFT -> paths.indexOf(path) > 0
    AgentTabCloseScope.RIGHT -> paths.lastIndexOf(path) < paths.lastIndex
    AgentTabCloseScope.TAB, AgentTabCloseScope.ALL -> true
}

/** A tab's title: the file name, followed by its folder's name when another open tab has the same file name. */
internal fun editorTabTitle(path: String, paths: List<String>): String {
    val file = File(path)
    val hasDuplicateName = paths.count { File(it).name == file.name } > 1
    return if (hasDuplicateName) "${file.name} — ${file.parentFile?.name.orEmpty()}" else file.name
}

/** The open tabs whose file name or path relative to [workDir] contains [filter], ignoring case; all of them when it is blank. */
internal fun openTabsMatching(paths: List<String>, workDir: File, filter: String): List<String> {
    if (filter.isBlank()) return paths
    return paths.filter { path ->
        val file = File(path)
        file.name.contains(filter, ignoreCase = true) ||
            agentEditorDisplayPath(file, workDir).contains(filter, ignoreCase = true)
    }
}

/** The item the tab strip scrolls to from [firstVisible]: one tab back ([direction] < 0) or forward, staying in the strip. */
internal fun tabStripScrollTarget(firstVisible: Int, direction: Int, itemCount: Int): Int = if (direction < 0) {
    (firstVisible - 1).coerceAtLeast(0)
} else {
    (firstVisible + 1).coerceAtMost(itemCount - 1)
}

/** A Revert to HEAD waiting for confirmation; [isConflicted] once it failed because the file changed meanwhile. */
internal data class AgentGitRevertRequest(
    val filePath: String,
    val session: AgentWorkspaceDocumentSession,
    val baseline: String,
    val isConflicted: Boolean = false,
)

// Agent-change reveals use ids far below the Git dialog's (which count down from -1) and the caller's (positive).
private const val AGENT_CHANGE_REVEAL_IDS = Long.MIN_VALUE / 2

/**
 * The workspace editor's state across tabs: each tab's editor mode and Git blame toggle, the pending find request, the
 * tab and open-tabs menus, the Git dialog and a pending Revert. Selecting or closing tabs saves first; a file that cannot
 * be saved stays open and becomes the active tab.
 */
internal class AgentWorkspaceEditorState(
    private val scope: CoroutineScope,
    private val removeSavedState: (String) -> Unit,
    initialTabPaths: Collection<String>,
) {
    val gitDialog = AgentGitDialogController()

    /** The tab whose context menu is open. */
    var contextMenuPath by mutableStateOf<String?>(null)

    var pendingRevert by mutableStateOf<AgentGitRevertRequest?>(null)
        private set

    var isOpenTabsMenuExpanded by mutableStateOf(false)
        private set

    var openTabsFilter by mutableStateOf("")

    /** The modes chosen per tab; a tab not in it shows its editor's default mode. */
    var editorModes by mutableStateOf<Map<String, AgentDocumentEditorMode>>(emptyMap())
        private set

    private val gitBlameEnabledPaths = mutableStateMapOf<String, Boolean>()
    private var agentChangeReveal by mutableStateOf<AgentEditorRevealRequest?>(null)
    private var lastAgentChangeRevealId = 0L
    private val agentChangeShownPaths = mutableSetOf<String>()
    private var searchRequest by mutableStateOf<Pair<String, AgentEditorSearchRequest>?>(null)
    private var knownTabPaths = initialTabPaths.toSet()

    /** The Git dialog belongs to the active tab, and so does a find request the editor has not taken yet. */
    fun onActivePathChanged(activePath: String?) {
        gitDialog.onActivePathChanged(activePath)
        if (searchRequest?.first != activePath) searchRequest = null
    }

    fun searchRequestFor(path: String): AgentEditorSearchRequest? = searchRequest?.takeIf { it.first == path }?.second

    fun onSearchRequestHandled() {
        searchRequest = null
    }

    fun modeOf(path: String, editor: AgentDocumentEditor): AgentDocumentEditorMode = editorModes[path] ?: editor.defaultMode

    fun selectMode(path: String, mode: AgentDocumentEditorMode) {
        editorModes = editorModes + (path to mode)
    }

    /** Find only works in the text editor, so a Markdown preview switches to Edit. */
    fun requestSearch(path: String, request: AgentEditorSearchRequest) {
        selectMode(path, AgentDocumentEditorMode.EDIT)
        searchRequest = path to request
    }

    /** Switches [path]'s editor to its next mode (Markdown source ↔ preview); false when it has only one. */
    fun toggleMode(path: String?, editor: AgentDocumentEditor?): Boolean {
        if (path == null || editor == null) return false
        val currentMode = modeOf(path, editor)
        val nextMode = editor.modes.firstOrNull { it != currentMode } ?: return false
        selectMode(path, nextMode)
        return true
    }

    /** A line revealed in [path] can only be selected in the text editor, so a Markdown preview switches to Edit. */
    fun showTextEditorFor(path: String, editor: AgentDocumentEditor?) {
        if (editor != null && AgentDocumentEditorMode.EDIT in editor.modes && modeOf(path, editor) != AgentDocumentEditorMode.EDIT) {
            selectMode(path, AgentDocumentEditorMode.EDIT)
        }
    }

    /** Drops what the editor kept for tabs no longer open: their saved editor state, mode and Git blame toggle. */
    fun forgetClosedTabs(tabPaths: Collection<String>) {
        val currentPaths = tabPaths.toSet()
        (knownTabPaths - currentPaths).forEach(removeSavedState)
        editorModes = editorModes.filterKeys { it in currentPaths }
        (gitBlameEnabledPaths.keys - currentPaths).forEach(gitBlameEnabledPaths::remove)
        agentChangeShownPaths.retainAll(currentPaths)
        knownTabPaths = currentPaths
    }

    fun isGitBlameEnabled(path: String): Boolean = gitBlameEnabledPaths[path] == true

    fun toggleGitBlame(path: String) {
        gitBlameEnabledPaths[path] = !isGitBlameEnabled(path)
    }

    /** A line opened from the Git dialog or an agent change is revealed here, without going through the caller. */
    fun revealRequest(callerRequest: AgentEditorRevealRequest?): AgentEditorRevealRequest? = gitDialog.revealRequest ?: agentChangeReveal ?: callerRequest

    fun onRevealHandled(id: Long, isRevealed: Boolean, onCallerRevealHandled: (Long, Boolean) -> Unit) {
        when {
            gitDialog.onRevealHandled(id) -> Unit
            id == agentChangeReveal?.id -> agentChangeReveal = null
            else -> onCallerRevealHandled(id, isRevealed)
        }
    }

    /** Puts the caret on 1-based [line] of [path], for moving between an agent's changes. */
    fun revealAgentChange(path: String, line: Int) {
        agentChangeReveal = AgentEditorRevealRequest(
            id = AGENT_CHANGE_REVEAL_IDS + ++lastAgentChangeRevealId,
            path = path,
            line = line,
            startColumn = 0,
            endColumn = 0,
            matchedText = "",
            origin = AgentEditorRevealOrigin.GO_TO_LINE,
        )
    }

    /**
     * Reveals 1-based [line], the agent's first change in [path], the first time the tab shows that change; later
     * visits keep the caret where the user left it. Closing the tab forgets it.
     */
    fun revealFirstAgentChangeOnce(path: String, line: Int) {
        if (agentChangeShownPaths.add(path)) revealAgentChange(path, line)
    }

    /** Selects [path] once [activePath] is saved; it stays active when it cannot be saved. */
    fun selectTab(activePath: String?, path: String, onSelectTab: (String) -> Unit) {
        scope.launch {
            if (activePath == null || activePath == path || isSaved(activePath)) onSelectTab(path)
        }
    }

    /** Saves [paths] and closes them; the first that cannot be saved is selected instead, and nothing closes. */
    fun closeTabs(paths: List<String>, onSelectTab: (String) -> Unit, onClosed: () -> Unit) {
        scope.launch {
            val unsavedPath = paths.distinct().firstOrNull { !isSaved(it) }
            if (unsavedPath != null) {
                contextMenuPath = null
                onSelectTab(unsavedPath)
            } else {
                paths.forEach { path ->
                    AgentWorkspaceDocumentSessions.remove(path)
                    removeSavedState(path)
                }
                onClosed()
            }
        }
    }

    fun showOpenTabsMenu() {
        isOpenTabsMenuExpanded = true
        openTabsFilter = ""
    }

    fun dismissOpenTabsMenu() {
        isOpenTabsMenuExpanded = false
    }

    fun scrollTabStrip(listState: LazyListState, direction: Int) {
        scope.launch {
            val target = tabStripScrollTarget(listState.firstVisibleItemIndex, direction, listState.layoutInfo.totalItemsCount)
            listState.animateScrollToItem(target)
        }
    }

    fun requestRevert(filePath: String, session: AgentWorkspaceDocumentSession, baseline: String) {
        pendingRevert = AgentGitRevertRequest(filePath, session, baseline)
    }

    /** Reverts unless the file changed meanwhile; a revert the session refuses stays open, now as a conflict. */
    fun confirmRevert(request: AgentGitRevertRequest, isConflict: Boolean) {
        pendingRevert = when {
            isConflict -> null
            request.session.replaceTextFromHead(request.baseline) -> null
            else -> request.copy(isConflicted = true)
        }
    }

    fun dismissRevert() {
        pendingRevert = null
    }

    /** Adds the dialog's diff to the agent, closing the dialog when it was added. */
    fun addDialogChangesToAgent(
        dialog: AgentGitDialogRequest,
        changes: AgentGitChangesSnapshot,
        onAddPatchToAgent: ((AgentAttachment) -> Boolean)?,
    ): Boolean {
        val wasAdded = onAddPatchToAgent?.invoke(AgentAttachment.patch(dialog.displayPath, changes.diff.patch)) == true
        if (wasAdded) gitDialog.close()
        return wasAdded
    }

    fun requestRevertFromDialog(dialog: AgentGitDialogRequest, changes: AgentGitChangesSnapshot) {
        gitDialog.close()
        requestRevert(dialog.displayPath, changes.session, changes.baseline)
    }

    fun openCommitInTerminal(
        repoRoot: Path,
        commit: VcsCommit,
        onRunInTerminal: (directory: File, command: String, title: String) -> Unit,
    ) {
        gitDialog.close()
        onRunInTerminal(
            repoRoot.toFile(),
            gitShowCommand(commit.id),
            LocalizationManager.getString("agents.editor.gitBlame.terminalTitle", commit.id.take(8)),
        )
    }

    fun openHistoryInTerminal(
        dialog: AgentGitDialogRequest,
        onRunInTerminal: (directory: File, command: String, title: String) -> Unit,
    ) {
        val dialogFile = File(dialog.path)
        gitDialog.close()
        onRunInTerminal(
            dialogFile.parentFile ?: dialogFile,
            gitFileHistoryCommand(dialogFile.name),
            LocalizationManager.getString("agents.editor.gitHistory.terminalTitle", dialogFile.name),
        )
    }

    private suspend fun isSaved(path: String): Boolean = AgentWorkspaceDocumentSessions.get(path).saveNow() == AgentWorkspaceSaveResult.SAVED
}

@Composable
internal fun rememberAgentWorkspaceEditorState(
    stateHolder: SaveableStateHolder,
    tabPaths: List<String>,
): AgentWorkspaceEditorState {
    val scope = rememberCoroutineScope()
    return remember { AgentWorkspaceEditorState(scope, stateHolder::removeState, tabPaths) }
}

/**
 * The tab strip's select and close actions. Closing saves first and tells the caller only once every tab to close was
 * saved; closing from the context menu also closes the menu.
 */
internal class AgentEditorTabActions(
    private val state: AgentWorkspaceEditorState,
    private val tabs: AgentWorkspaceTabs,
    private val onSelectTab: (String) -> Unit,
    private val onCloseTab: (String) -> Unit,
    private val onCloseOthers: (String) -> Unit,
    private val onCloseToLeft: (String) -> Unit,
    private val onCloseToRight: (String) -> Unit,
    private val onCloseAll: () -> Unit,
) {
    fun select(path: String) = state.selectTab(tabs.activePath, path, onSelectTab)

    fun selectFromOpenTabsMenu(path: String) {
        state.dismissOpenTabsMenu()
        select(path)
    }

    fun openContextMenu(path: String) {
        state.contextMenuPath = path
    }

    fun dismissContextMenu() {
        state.contextMenuPath = null
    }

    fun canClose(scope: AgentTabCloseScope, path: String): Boolean = tabs.canClose(scope, path)

    fun closeFromContextMenu(scope: AgentTabCloseScope, path: String) {
        dismissContextMenu()
        close(scope, path)
    }

    fun close(scope: AgentTabCloseScope, path: String) {
        val onClosed: () -> Unit = when (scope) {
            AgentTabCloseScope.TAB -> {
                { onCloseTab(path) }
            }

            AgentTabCloseScope.OTHERS -> {
                { onCloseOthers(path) }
            }

            AgentTabCloseScope.LEFT -> {
                { onCloseToLeft(path) }
            }

            AgentTabCloseScope.RIGHT -> {
                { onCloseToRight(path) }
            }

            AgentTabCloseScope.ALL -> onCloseAll
        }
        state.closeTabs(tabs.pathsToClose(scope, path), onSelectTab, onClosed)
    }
}

/**
 * The active file's Git actions for its editor: the ready working-tree diff, and the Git dialog views and Revert it
 * opens. Each action is null when it is not available.
 */
internal class AgentEditorGitActions(
    private val path: String,
    private val displayPath: String,
    private val session: AgentWorkspaceDocumentSession,
    gitDiff: AgentGitFileDiff,
    /** The file's repository when its history can be shown. */
    private val historyRepoRoot: Path?,
    private val state: AgentWorkspaceEditorState,
) {
    /** The working-tree diff when it is ready and not empty. */
    val readyDiff: AgentGitFileDiff.Ready? = (gitDiff as? AgentGitFileDiff.Ready)?.takeIf { it.result.patch.isNotEmpty() }

    val changes: AgentGitChangesSnapshot? = readyDiff?.let { AgentGitChangesSnapshot(it.result, it.baseline, session) }

    val showHistory: (() -> Unit)? = historyRepoRoot?.let { repoRoot ->
        { open(AgentGitDialogView.History(), repoRoot) }
    }

    val compareWithHead: (() -> Unit)? = changes?.let { { openChanges() } }

    val revertToHead: (() -> Unit)? = readyDiff?.let { diff ->
        { state.requestRevert(displayPath, session, diff.baseline) }
    }

    /** Opens the Changes view; nothing without a ready diff. */
    fun openChanges() {
        if (changes != null) open(AgentGitDialogView.Changes, historyRepoRoot)
    }

    fun openCommit(ref: GitCommitRef) = open(AgentGitDialogView.History(initialCommit = ref), historyRepoRoot ?: ref.repoRoot)

    fun addDiffToAgent(onAddPatchToAgent: ((AgentAttachment) -> Boolean)?): (() -> Unit)? {
        val diff = readyDiff ?: return null
        if (onAddPatchToAgent == null) return null
        return { onAddPatchToAgent(AgentAttachment.patch(displayPath, diff.result.patch)) }
    }

    private fun open(view: AgentGitDialogView, repoRoot: Path?) {
        state.gitDialog.open(
            AgentGitDialogRequest(
                path = path,
                displayPath = displayPath,
                view = view,
                changes = changes,
                repoRoot = repoRoot,
            ),
        )
    }
}
