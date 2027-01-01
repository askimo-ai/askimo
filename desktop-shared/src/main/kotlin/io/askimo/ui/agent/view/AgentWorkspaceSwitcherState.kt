/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.domain.Workspace
import io.askimo.ui.agent.model.MAX_RECENT_WORKSPACES
import io.askimo.ui.agent.model.WorkspaceEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.CoroutineContext

/** Whether a listed workspace can be opened: its agent is running, its folder is gone, or neither. */
internal enum class WorkspaceAvailability { AVAILABLE, RUNNING, MISSING }

/** A running agent wins over a missing folder, as the run keeps the workspace in use. */
internal fun workspaceAvailability(isRunning: Boolean, isDirectory: Boolean): WorkspaceAvailability = when {
    isRunning -> WorkspaceAvailability.RUNNING
    !isDirectory -> WorkspaceAvailability.MISSING
    else -> WorkspaceAvailability.AVAILABLE
}

/** The header menu's recent workspaces: all but the current one, most recently used first, at most [MAX_RECENT_WORKSPACES]. */
internal fun recentWorkspaceEntries(workspaces: List<WorkspaceEntry>, currentWorkspaceId: String): List<WorkspaceEntry> = workspaces
    .filterNot { it.workspace.id == currentWorkspaceId }
    .sortedByDescending { it.workspace.lastUsedAt }
    .take(MAX_RECENT_WORKSPACES)

/**
 * The All workspaces rows: those matching [searchText] in their name or path (ignoring case), only pinned
 * ones with [isShowingPinnedOnly], and with [isSortedByName] pinned first then by name; otherwise in the
 * given order.
 */
internal fun filterWorkspaceEntries(
    workspaces: List<WorkspaceEntry>,
    searchText: String,
    isShowingPinnedOnly: Boolean,
    isSortedByName: Boolean,
): List<WorkspaceEntry> {
    val filtered = workspaces.filter { entry ->
        (!isShowingPinnedOnly || entry.workspace.isPinned) && matchesWorkspaceSearch(entry.workspace, searchText)
    }
    return if (isSortedByName) {
        filtered.sortedWith(
            compareByDescending<WorkspaceEntry> { it.workspace.isPinned }
                .thenBy { it.workspace.name.lowercase() },
        )
    } else {
        filtered
    }
}

private fun matchesWorkspaceSearch(workspace: Workspace, searchText: String): Boolean = searchText.isBlank() ||
    workspace.name.contains(searchText, ignoreCase = true) ||
    workspace.path.contains(searchText, ignoreCase = true)

/**
 * State of the workspace switcher: the known workspaces, which menu or dialog shows, the All workspaces
 * filters and the workspace being renamed or removed. Changing the workspaces bumps [refreshKey], which
 * reloads them.
 */
@Stable
internal class AgentWorkspaceSwitcherState {
    var workspaces by mutableStateOf<List<WorkspaceEntry>>(emptyList())
        private set
    var refreshKey by mutableIntStateOf(0)
        private set
    var isWorkspaceMenuVisible by mutableStateOf(false)
        private set
    var isGalleryVisible by mutableStateOf(false)
        private set
    var isCloneDialogVisible by mutableStateOf(false)
        private set
    var renameTarget by mutableStateOf<Workspace?>(null)
        private set
    var renameText by mutableStateOf("")
    var removeTarget by mutableStateOf<Workspace?>(null)
        private set
    var searchText by mutableStateOf("")
    var isShowingPinnedOnly by mutableStateOf(false)
    var isSortedByName by mutableStateOf(false)
        private set
    var isSortMenuExpanded by mutableStateOf(false)

    val galleryEntries: List<WorkspaceEntry>
        get() = filterWorkspaceEntries(workspaces, searchText, isShowingPinnedOnly, isSortedByName)

    suspend fun loadWorkspaces(findAll: () -> List<Workspace>, context: CoroutineContext = Dispatchers.IO) {
        workspaces = withContext(context) {
            findAll().map { workspace -> WorkspaceEntry(workspace, File(workspace.path).isDirectory) }
        }
    }

    fun refresh() {
        refreshKey++
    }

    fun showWorkspaceMenu() {
        isWorkspaceMenuVisible = true
    }

    fun dismissWorkspaceMenu() {
        isWorkspaceMenuVisible = false
    }

    /** Opens [workspace] unless it is already the current one, and closes the menu and the gallery either way. */
    fun selectWorkspace(workspace: Workspace, currentWorkspaceId: String, onSelectWorkspace: (File) -> Unit) {
        if (workspace.id != currentWorkspaceId) onSelectWorkspace(File(workspace.path))
        isWorkspaceMenuVisible = false
        isGalleryVisible = false
    }

    /** Opens All workspaces with an empty search and every workspace shown; the sort order is kept. */
    fun openGallery() {
        isWorkspaceMenuVisible = false
        searchText = ""
        isShowingPinnedOnly = false
        isGalleryVisible = true
    }

    fun dismissGallery() {
        isGalleryVisible = false
    }

    /** Opens the folder chosen as a new workspace. */
    fun addWorkspace(directory: File, onSelectWorkspace: (File) -> Unit) {
        onSelectWorkspace(directory)
        isGalleryVisible = false
        refresh()
    }

    fun openCloneDialog() {
        isCloneDialogVisible = true
    }

    fun dismissCloneDialog() {
        isCloneDialogVisible = false
    }

    fun onCloned(directory: File, onSelectWorkspace: (File) -> Unit) {
        isCloneDialogVisible = false
        isGalleryVisible = false
        onSelectWorkspace(directory)
        refresh()
    }

    fun selectSort(byName: Boolean) {
        isSortedByName = byName
        isSortMenuExpanded = false
    }

    suspend fun togglePin(
        workspace: Workspace,
        setPinned: (id: String, pinned: Boolean) -> Unit,
        context: CoroutineContext = Dispatchers.IO,
    ) {
        withContext(context) { setPinned(workspace.id, !workspace.isPinned) }
        refresh()
    }

    fun startRename(workspace: Workspace) {
        renameText = workspace.name
        renameTarget = workspace
    }

    fun dismissRename() {
        renameTarget = null
    }

    /** Renames [target] to [newName]; a failed rename throws and keeps the dialog open. */
    suspend fun rename(
        target: Workspace,
        newName: String,
        rename: (id: String, name: String) -> Boolean,
        context: CoroutineContext = Dispatchers.IO,
    ) {
        check(withContext(context) { rename(target.id, newName) }) {
            "Workspace could not be renamed: ${target.id}"
        }
        renameTarget = null
        refresh()
    }

    /** Asks to remove [workspace], closing the header menu it may have been chosen from. */
    fun requestRemove(workspace: Workspace) {
        isWorkspaceMenuVisible = false
        removeTarget = workspace
    }

    fun onRemoved() {
        removeTarget = null
        refresh()
    }

    fun dismissRemove() {
        removeTarget = null
    }
}
