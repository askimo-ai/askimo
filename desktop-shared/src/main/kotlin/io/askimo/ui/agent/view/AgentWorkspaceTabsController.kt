/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import io.askimo.core.agent.domain.Workspace
import io.askimo.core.config.AppConfig
import io.askimo.core.debug.Breakpoint
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.logging.logger
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.ui.agent.common.model.AgentEditorRevealOrigin
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.git.model.AgentEditorChangesRequest
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.model.editorFileFor
import io.askimo.ui.agent.model.isEditorReadable
import io.askimo.ui.agent.model.workspaceFileFor
import io.askimo.ui.agent.state.AgentWorkspaceTabSessions
import io.askimo.ui.agent.state.AgentWorkspaceTabStore
import io.askimo.ui.util.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path

/**
 * The editor tabs of one workspace: opening, switching, closing and revealing a line. Tab
 * changes that leave a file save it first and keep the tab when saving fails. [tabStore] keeps
 * the tabs for the next time the workspace opens.
 */
internal class AgentWorkspaceTabsController(
    val workspace: Workspace,
    val workDir: File,
    val view: AgentWorkspaceViewState,
    val host: AgentEditorHostState,
    val panels: AgentPanelLayout,
    private val scope: CoroutineScope,
    private val tabStore: AgentWorkspaceTabStore = AgentWorkspaceTabSessions,
    private val openExternally: (File) -> Unit = Platform::openWithDefaultApp,
) {
    private val log = logger<AgentWorkspaceTabsController>()

    val tabs: AgentWorkspaceTabs get() = view.tabs

    /** The saved tabs, which may be newer than [tabs] while a change is being composed. */
    private fun savedTabs(): AgentWorkspaceTabs = tabStore.get(workspace.id, workspace.path)

    fun update(updated: AgentWorkspaceTabs) {
        view.tabs = updated
        tabStore.set(workspace.id, workspace.path, updated)
    }

    fun open(file: File) = update(view.tabs.open(file))

    fun selectTab(path: String) {
        scope.launch {
            val activePath = savedTabs().activePath
            if (activePath == null || activePath == path || isSaved(activePath)) {
                update(savedTabs().select(path))
            }
        }
    }

    fun closeActiveTab() {
        val path = view.tabs.activePath ?: return
        scope.launch {
            if (isSaved(path)) {
                AgentWorkspaceDocumentSessions.remove(path)
                update(savedTabs().close(path))
            }
        }
    }

    fun reopenClosedTab() {
        if (view.tabs.closedPaths.isEmpty()) return
        scope.launch {
            val activePath = savedTabs().activePath
            if (activePath == null || isSaved(activePath)) {
                update(savedTabs().reopenLastClosed())
            }
        }
    }

    /** Opens [file] in place of the active tab, as the footer's breadcrumb does. */
    fun replaceActiveTab(file: File) {
        val workspaceFile = workspaceFileFor(workDir, file.path) ?: return
        scope.launch {
            val currentTabs = savedTabs()
            val replacedPath = currentTabs.activePath
            if (replacedPath == null || isSaved(replacedPath)) {
                val updatedTabs = currentTabs.replaceActive(workspaceFile)
                if (replacedPath != null && replacedPath !in updatedTabs.paths) {
                    AgentWorkspaceDocumentSessions.remove(replacedPath)
                }
                update(updatedTabs)
            }
        }
    }

    private suspend fun isSaved(path: String): Boolean = AgentWorkspaceDocumentSessions.get(path).saveNow() == AgentWorkspaceSaveResult.SAVED

    /** Selects the active file in the files panel, opening the panel first. */
    fun revealActiveFile(): Boolean {
        if (view.tabs.activePath == null) return false
        panels.expandWorkspace()
        view.revealOpenFileRequestKey++
        return true
    }

    fun renameFile(oldFile: File, newFile: File) {
        scope.launch {
            AgentWorkspaceDocumentSessions.rename(oldFile.path, newFile.path)
            update(view.tabs.rename(oldFile.path, newFile))
        }
    }

    fun deleteFile(file: File) {
        AgentWorkspaceDocumentSessions.removeAtOrBelow(file.path)
        update(view.tabs.closeAtOrBelow(file.path))
    }

    /** After a Git write under [repoRoot], closes the tabs whose files it removed. Open documents were already saved. */
    fun closeMissingFiles(repoRoot: Path) {
        val current = savedTabs()
        val missing = current.missingAtOrBelow(repoRoot.toString())
        if (missing.isNotEmpty()) {
            missing.forEach(AgentWorkspaceDocumentSessions::remove)
            update(missing.fold(current) { updated, path -> updated.close(path) })
        }
    }

    /** Steps the Ctrl+Tab switcher, opening it first; false when there is nothing to switch to. */
    fun moveTabSwitcher(direction: Int): Boolean {
        val moved = view.tabSwitcher.moved(direction, view.tabs.recentFirstPaths(), view.tabs.activePath)
        view.tabSwitcher = moved
        return moved.isVisible
    }

    fun commitTabSwitcher() {
        val selectedPath = view.tabSwitcher.selectedPath
        dismissTabSwitcher()
        if (selectedPath != null) selectTab(selectedPath)
    }

    fun dismissTabSwitcher() {
        view.tabSwitcher = view.tabSwitcher.copy(isVisible = false)
    }

    /** Opens and commits the switcher one step along, as a quick press and release of Ctrl+Tab does. */
    fun switchTab(direction: Int) {
        if (moveTabSwitcher(direction)) commitTabSwitcher()
    }

    fun openSearchMatch(result: WorkspaceSearchFileResult, match: SearchMatch) {
        openMatch(result.path, match, AgentEditorRevealOrigin.SEARCH)
    }

    fun openUsage(result: WorkspaceSearchFileResult, match: SearchMatch) {
        openMatch(result.path, match, AgentEditorRevealOrigin.CODE_NAVIGATION)
    }

    fun openLocation(location: CodeLocation) {
        openMatch(location.file.toString(), location.match, AgentEditorRevealOrigin.CODE_NAVIGATION)
    }

    private fun openMatch(path: String, match: SearchMatch, origin: AgentEditorRevealOrigin) {
        val file = File(path).absoluteFile.normalize()
        open(file)
        view.editorRevealRequest = AgentEditorRevealRequest(
            id = ++host.lastRevealRequestId,
            path = file.path,
            line = match.line,
            startColumn = match.startColumn,
            endColumn = match.endColumn,
            matchedText = match.matchedText,
            origin = origin,
        )
    }

    fun openExecutionPoint(point: ExecutionPoint) {
        openAtLine(point.file.toFile(), point.line, AgentEditorRevealOrigin.DEBUGGER)
    }

    fun openBreakpoint(breakpoint: Breakpoint) {
        openAtLine(breakpoint.path.toFile(), breakpoint.line, AgentEditorRevealOrigin.GO_TO_LINE)
    }

    private fun openAtLine(file: File, line: Int, origin: AgentEditorRevealOrigin) {
        val normalized = file.absoluteFile.normalize()
        open(normalized)
        revealLine(normalized.path, line, origin)
    }

    fun goToLine(line: Int) {
        val path = view.tabs.activePath ?: return
        revealLine(path, line, AgentEditorRevealOrigin.GO_TO_LINE)
    }

    private fun revealLine(path: String, line: Int, origin: AgentEditorRevealOrigin, endLine: Int? = null) {
        view.editorRevealRequest = AgentEditorRevealRequest(
            id = ++host.lastRevealRequestId,
            path = path,
            line = line,
            startColumn = 0,
            endColumn = 0,
            matchedText = "",
            origin = origin,
            endLine = endLine,
        )
    }

    /**
     * Opens the file a link points at, inside the workspace or not, showing its changes or revealing its lines when
     * asked. A file outside the workspace that the editor can't show (binary, not UTF-8 or too large) opens in its
     * default app instead. A folder or a missing file is ignored.
     */
    suspend fun openLinkedFile(event: OpenFileInEditorEvent) {
        val target = withContext(Dispatchers.IO) {
            val workspaceFile = workspaceFileFor(workDir, event.filePath)
            when {
                workspaceFile != null -> LinkTarget.Editor(workspaceFile)

                else -> editorFileFor(workDir, event.filePath)?.let { file ->
                    if (isEditorReadable(file, AppConfig.editor.maxEditableFileSizeKb * 1024L)) LinkTarget.Editor(file) else LinkTarget.External(file)
                }
            }
        }
        val file = when (target) {
            null -> {
                log.debug("Not opening a linked path that is not a file")
                return
            }

            is LinkTarget.External -> {
                openExternally(target.file)
                return
            }

            is LinkTarget.Editor -> target.file
        }
        val openedTabs = savedTabs().open(file)
        update(openedTabs)
        val path = openedTabs.activePath ?: return
        if (event.shouldShowChanges) {
            view.editorChangesRequest = AgentEditorChangesRequest(id = ++host.lastChangesRequestId, path = path)
        }
        event.line?.let { line -> revealLine(path, line, AgentEditorRevealOrigin.LINK, event.endLine) }
    }

    private sealed interface LinkTarget {
        val file: File

        data class Editor(override val file: File) : LinkTarget

        data class External(override val file: File) : LinkTarget
    }

    fun onChangesRequestHandled(id: Long) {
        if (view.editorChangesRequest?.id == id) view.editorChangesRequest = null
    }

    /** Drops the requests meant for another file, and the active file's exclusion from the agent context, when the active tab changes. */
    fun onActiveTabChanged() {
        val activePath = view.tabs.activePath
        view.excludedActiveFilePath = null
        if (view.editorRevealRequest?.path != activePath) view.editorRevealRequest = null
        if (view.editorChangesRequest?.path != activePath) view.editorChangesRequest = null
    }
}
