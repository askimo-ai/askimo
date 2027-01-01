/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.service.WorkspaceFileOperations
import io.askimo.core.agent.service.WorkspaceWatcher
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.util.suspendRunCatching
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

/** Where the "new file" or "new folder" dialog creates its item. */
internal data class WorkspaceNewItemTarget(val parentDir: File, val isFolder: Boolean)

/**
 * Everything the workspace tree remembers about one workspace: what is expanded, selected, renamed,
 * waiting for a delete confirmation or being created, plus the operations that change it. The panel
 * and its rows only render this state and forward user intents to it.
 *
 * Renaming or deleting a file also moves or drops any selection that points at it, so the preview and
 * the highlighted row never refer to a file that is gone.
 */
@Stable
internal class WorkspaceFilesState(
    val workDir: File,
    val watcher: WorkspaceWatcher,
    private val currentVcs: () -> WorkspaceVcsStatusProvider,
) {
    val rootNode = WorkspaceFolderNode(workDir)
    val rootPath: String = rootNode.file.absolutePath
    val normalizedWorkDirPath: Path = normalizedWorkspacePath(workDir.path)

    val expandedPaths = mutableStateMapOf(rootPath to true)
    var rootChildren by mutableStateOf<List<WorkspaceNode>>(emptyList())
        private set
    var isLoading by mutableStateOf(true)
        private set

    /** Whether a listing has arrived. Later reloads keep the rows on screen, so an open menu or rename survives them. */
    var hasLoaded by mutableStateOf(false)
        private set

    /** Bumped by every reload request, so the tree is rebuilt even when the root listing is unchanged. */
    var reloadCount by mutableIntStateOf(0)
        private set

    val selectedPaths = mutableStateMapOf<String, Boolean>()
    var lastSelectedPath by mutableStateOf<String?>(null)
        private set

    /** The row the user last pressed; it wins over the open editor file for the row highlight until the editor file changes. */
    var selectedRowPath by mutableStateOf<String?>(null)

    /** The file shown in the built-in preview, used only when the caller has no editor of its own. */
    var selectedFile by mutableStateOf<File?>(null)
        private set

    var renamingPath by mutableStateOf<String?>(null)
        private set

    /** The inline rename field's text, held here so that confirming reads every keystroke typed before it. */
    val renameField = TextFieldState()
    var renameText: String
        get() = renameField.text.toString()
        set(value) = renameField.setTextAndPlaceCursorAtEnd(value)
    var deleteConfirmNodes by mutableStateOf<List<WorkspaceNode>?>(null)
    var newItemTarget by mutableStateOf<WorkspaceNewItemTarget?>(null)
        private set
    var newItemNameValue by mutableStateOf(TextFieldValue())
    val newItemName: String get() = newItemNameValue.text

    private var lastRevealedRequestKey by mutableIntStateOf(0)

    val selectedCount: Int get() = selectedPaths.values.count { it }

    // ── Loading ───────────────────────────────────────────────────────────────

    suspend fun reload() {
        isLoading = true
        rootChildren = withContext(Dispatchers.IO) { loadWorkspaceChildren(workDir) }
        isLoading = false
        hasLoaded = true
    }

    /**
     * Forgets selections whose files no longer exist. Files renamed or deleted outside the tree, or deep
     * inside a collapsed folder, would otherwise keep inflating [selectedCount] and let a bulk delete
     * filter down to an empty list, which the confirmation dialog cannot show.
     */
    suspend fun reconcileSelection() {
        val stalePaths = withContext(Dispatchers.IO) { selectedPaths.keys.filterNot { File(it).exists() } }
        stalePaths.forEach { selectedPaths.remove(it) }
        if (lastSelectedPath.isMissingOnDisk()) lastSelectedPath = null
        if (selectedFile?.exists() == false) selectedFile = null
        if (selectedRowPath.isMissingOnDisk()) selectedRowPath = null
    }

    private fun String?.isMissingOnDisk(): Boolean = this != null && !File(this).exists()

    fun refresh() {
        currentVcs().invalidateVisible()
        reloadCount++
    }

    /** The files in [changed] were modified on disk: the git status is stale and the tree needs a reload. */
    fun onFilesChanged(changed: Set<Path>) {
        currentVcs().markStale(changed)
        reloadCount++
    }

    // ── Expansion ─────────────────────────────────────────────────────────────

    fun toggleExpand(path: String) {
        val isExpanding = expandedPaths[path] != true
        expandedPaths[path] = isExpanding
        val nioPath = File(path).toPath()
        if (isExpanding) {
            watcher.register(nioPath)
        } else if (path != rootPath) {
            watcher.unregister(nioPath)
        }
    }

    // ── Selection ─────────────────────────────────────────────────────────────

    fun pressNode(node: WorkspaceNode) {
        selectedRowPath = node.file.absolutePath
        selectedPaths.clear()
    }

    /** A file opens in the caller's editor when [onOpenFile] is given, otherwise in the built-in preview. */
    fun selectNode(
        node: WorkspaceNode,
        kind: WorkspaceClickKind,
        renderItems: List<WorkspaceRenderItem>,
        onOpenFile: ((File) -> Unit)?,
    ) {
        if (kind == WorkspaceClickKind.SINGLE) selectedRowPath = node.file.absolutePath
        handleWorkspaceClick(
            node = node,
            kind = kind,
            renderItems = renderItems,
            selectedPaths = selectedPaths,
            lastSelectedPath = lastSelectedPath,
            onLastSelectedPathChange = { lastSelectedPath = it },
            onSelectSingleFile = { file ->
                if (file != null && onOpenFile != null) onOpenFile(file) else selectedFile = file
            },
        )
        selectedPaths.remove(rootPath)
    }

    fun clearSelection() {
        selectedPaths.clear()
        lastSelectedPath = null
    }

    fun closePreview() {
        selectedFile = null
    }

    /** Whether [node] gets the selection highlight: the pressed row, else the editor's open file, else the previewed one. */
    fun isRowSelected(node: WorkspaceNode, openFilePath: String?): Boolean {
        val path = node.file.absolutePath
        val pressedRow = selectedRowPath
        if (pressedRow != null) return pressedRow == path
        val highlightedFile = openFilePath?.let { File(it).absoluteFile.normalize().path } ?: selectedFile?.absolutePath
        return node is WorkspaceFileNode && highlightedFile == File(path).absoluteFile.normalize().path
    }

    // ── Rename ────────────────────────────────────────────────────────────────

    fun startRename(node: WorkspaceNode) {
        renamingPath = node.file.absolutePath
        renameField.edit {
            replace(0, length, node.displayName)
            placeCursorBeforeCharAt(0)
        }
    }

    fun confirmRename(node: WorkspaceNode, onFileRenamed: ((File, File) -> Unit)?) {
        val trimmed = renameText.trim()
        if (trimmed.isNotBlank() && trimmed != node.displayName) {
            WorkspaceFileOperations.rename(node.file, trimmed)?.let { dest ->
                if (selectedFile?.absolutePath == node.file.absolutePath) selectedFile = dest
                if (selectedRowPath == node.file.absolutePath) selectedRowPath = dest.absolutePath
                onFileRenamed?.invoke(node.file, dest)
            }
        }
        renamingPath = null
        refresh()
    }

    fun cancelRename() {
        renamingPath = null
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    /**
     * Asks to delete [node], or every selected row when [node] is part of a multi-selection. Selected rows
     * are taken in tree order.
     */
    fun requestDelete(node: WorkspaceNode, renderItems: List<WorkspaceRenderItem>) {
        val isPartOfSelection = selectedPaths[node.file.absolutePath] == true && selectedCount > 1
        deleteConfirmNodes = if (isPartOfSelection) {
            renderItems.filter { selectedPaths[it.node.file.absolutePath] == true }
                .map { it.node }
                .takeIf { it.isNotEmpty() }
                ?: listOf(node)
        } else {
            listOf(node)
        }
    }

    /** Asks to delete every selected row except the workspace folder itself. */
    fun requestDeleteSelection() {
        deleteConfirmNodes = buildWorkspaceTree(rootNode, rootChildren, expandedPaths)
            .map { it.node }
            .filter { it != rootNode && selectedPaths[it.file.absolutePath] == true }
            .takeIf { it.isNotEmpty() }
    }

    fun dismissDelete() {
        deleteConfirmNodes = null
    }

    fun deleteNodes(nodes: List<WorkspaceNode>, onFileDeleted: ((File) -> Unit)?) {
        nodes.filterNot { it.file.absolutePath == rootPath }.forEach { node ->
            val path = node.file.absolutePath
            if (selectedFile?.absolutePath.isSameOrInside(path)) selectedFile = null
            if (selectedRowPath.isSameOrInside(path)) selectedRowPath = null
            val wasDeleted = WorkspaceFileOperations.delete(node.file)
            if (wasDeleted) onFileDeleted?.invoke(node.file)
            selectedPaths.remove(path)
        }
        refresh()
    }

    // ── Create and duplicate ──────────────────────────────────────────────────

    fun duplicate(file: File) {
        WorkspaceFileOperations.duplicate(file)
        refresh()
    }

    fun requestNewItem(parentDir: File, isFolder: Boolean) {
        newItemTarget = WorkspaceNewItemTarget(parentDir, isFolder)
        newItemNameValue = TextFieldValue()
    }

    fun dismissNewItem() {
        newItemTarget = null
        newItemNameValue = TextFieldValue()
    }

    fun submitNewItem(target: WorkspaceNewItemTarget) {
        WorkspaceFileOperations.create(target.parentDir, newItemName.trim(), target.isFolder)
        refresh()
        dismissNewItem()
    }

    // ── Reveal ────────────────────────────────────────────────────────────────

    /**
     * Expands the folders above [target] when a reveal is pending: [requestKey] is a new request, the
     * tree has finished loading and [target] is an existing file inside the workspace. Returns whether it
     * expanded them; the caller then waits for a frame so the tree is rebuilt, and calls [completeReveal].
     */
    fun expandForReveal(requestKey: Int, target: Path?): Boolean {
        val isRevealPending = requestKey != 0 && requestKey != lastRevealedRequestKey && !isLoading
        if (!isRevealPending || target == null || !canRevealWorkspaceFile(normalizedWorkDirPath, target)) return false
        expandedPaths[rootPath] = true
        val folders = workspaceRevealFolders(normalizedWorkDirPath, target) ?: return false
        folders.forEach { directory ->
            expandedPaths[directory.absolutePath] = true
            watcher.register(directory.toPath())
        }
        return true
    }

    /** The row index of [target] in the rebuilt tree to scroll to, or -1 when it is not shown. A shown file settles [requestKey]. */
    fun completeReveal(requestKey: Int, target: Path): Int {
        val index = buildWorkspaceTree(rootNode, rootChildren, expandedPaths).indexOfFirst { item ->
            item.node is WorkspaceFileNode && normalizedWorkspacePath(item.node.file.path) == target
        }
        if (index >= 0) lastRevealedRequestKey = requestKey
        return index
    }
}

/**
 * Calls [onChanges] with the paths reported by [watch], waiting out a burst of events (for example an
 * agent writing many files at once) and delivering it as one union. Runs until cancelled and then stops
 * the watcher.
 */
internal suspend fun collectWorkspaceChanges(
    watch: ((List<Path>) -> Unit) -> Unit,
    onChanges: (Set<Path>) -> Unit,
) = coroutineScope {
    val changeEvents = Channel<List<Path>>(Channel.UNLIMITED)
    val watcherJob = launch(Dispatchers.IO) {
        suspendRunCatching {
            runInterruptible(Dispatchers.IO) { watch { paths -> changeEvents.trySend(paths) } }
        }.onFailure { log.warn("Workspace watcher stopped, the file tree no longer refreshes on its own", it) }
    }
    try {
        for (first in changeEvents) {
            delay(400.milliseconds)
            val changed = LinkedHashSet(first)
            while (true) {
                changed += changeEvents.tryReceive().getOrNull() ?: break
            }
            onChanges(changed)
        }
    } finally {
        watcherJob.cancel()
    }
}
