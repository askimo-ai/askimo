/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.diff.LineChange
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppContextSubmenuItem
import io.askimo.ui.util.Platform
import kotlinx.coroutines.flow.StateFlow
import java.io.File

internal enum class AgentDocumentEditorMode(
    val labelKey: String,
    val icon: ImageVector,
) {
    EDIT("agents.editor.mode.edit", Icons.Default.Edit),
    PREVIEW("agents.editor.mode.preview", Icons.Default.Visibility),
}

internal data class AgentDocumentEditorContext(
    val path: String,
    val displayName: String,
    val session: AgentWorkspaceDocumentSession,
    val mode: AgentDocumentEditorMode,
    val searchRequest: AgentEditorSearchRequest?,
    val onSearchRequestHandled: () -> Unit,
    val onOpenSearch: (AgentEditorSearchRequest) -> Unit,
    val onCursorChange: (AgentEditorCursor?) -> Unit,
    val onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)? = null,
    val onAddFileToAgent: (() -> Unit)? = null,
    val canAddFileToAgent: Boolean = true,
    val onOpenTerminal: (() -> Unit)? = null,
    val lineChanges: List<LineChange> = emptyList(),
    /** The [lineChanges] are an agent's change under review, so their lines are tinted as well as marked. */
    val shouldHighlightLineChanges: Boolean = false,
    /** Keep and Undo for each part of an agent's change, from its gutter marker; null when none is shown. */
    val agentHunkActions: AgentHunkActions? = null,
    val isGitBlameEnabled: Boolean = false,
    val gitBlame: VcsBlame? = null,
    val onToggleGitBlame: (() -> Unit)? = null,
    val onOpenGitCommit: (GitCommitRef) -> Unit = {},
    val onShowGitHistory: (() -> Unit)? = null,
    val onCompareWithHead: (() -> Unit)? = null,
    val onRevertToHead: (() -> Unit)? = null,
    val onAddDiffToAgent: (() -> Unit)? = null,
    val canAddDiffToAgent: Boolean = true,
    val revealRequest: AgentEditorRevealRequest? = null,
    /** Called with the request id and whether the match was selected. */
    val onRevealHandled: (Long, Boolean) -> Unit = { _, _ -> },
    val navigationCommand: AgentEditorNavigationCommand? = null,
    val onNavigationCommandHandled: (Long) -> Unit = {},
    /** Format Document from the menu bar; ids only go up, so a repeated request still arrives. */
    val formatRequest: Long? = null,
    val onFormatRequestHandled: (Long) -> Unit = {},
    /** Go to Definition or Find Usages at the caret; null where code navigation isn't offered. */
    val onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)? = null,
    /** What Go to Definition would find, for the ⌘/Ctrl-hover tooltip; null shows no preview. */
    val onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)? = null,
    /** Runs the target at an offset in a file (null: its primary target); null where Run isn't offered. */
    val onRunTarget: ((File, Int?) -> Unit)? = null,
    /** Starts the target at an offset in a file with a debugger attached; null where Debug isn't offered. */
    val onDebugTarget: ((File, Int?) -> Unit)? = null,
    /** The workspace's breakpoints, toggled in the gutter of files whose language can debug; null where debugging isn't offered. */
    val breakpoints: BreakpointStore? = null,
    /** Where a debugged program is stopped; the editor marks that line when it is in the file. */
    val executionPoint: StateFlow<ExecutionPoint?>? = null,
)

internal interface AgentDocumentEditor {
    val modes: List<AgentDocumentEditorMode>
    val defaultMode: AgentDocumentEditorMode

    fun supports(file: File): Boolean

    @Composable
    fun content(
        context: AgentDocumentEditorContext,
        modifier: Modifier = Modifier,
    )
}

internal const val AGENT_CONTEXT_MENU_GROUP = "agent"

/**
 * The editor's file items: Add to Chat, then, as in the workspace panel's menu, the `Open In ▸` submenu (Default App,
 * Finder/Explorer/File Manager, Terminal) and Copy Path, then the `Git ▸` submenu. Copy Path and the first two Open In
 * items show when [file] is set; Default App opens the saved file, so unsaved edits are not in it.
 */
@Composable
internal fun rememberAgentFileContextMenuItems(
    onAddFileToAgent: (() -> Unit)?,
    canAddFileToAgent: Boolean,
    onOpenTerminal: (() -> Unit)?,
    file: File? = null,
    onShowGitHistory: (() -> Unit)? = null,
    gitBlameEnabled: Boolean = false,
    onToggleGitBlame: (() -> Unit)? = null,
    onCompareWithHead: (() -> Unit)? = null,
    onRevertToHead: (() -> Unit)? = null,
    onAddDiffToAgent: (() -> Unit)? = null,
    canAddDiffToAgent: Boolean = true,
): () -> List<ContextMenuItem> {
    val addFileLabel = stringResource("agents.attach.file.add")
    val openInLabel = stringResource("agents.view.workspace.open.in")
    val defaultAppLabel = stringResource("agents.view.workspace.open.in.defaultApp")
    val fileManagerLabel = stringResource(fileManagerLabelKey())
    val terminalLabel = stringResource("agents.view.workspace.open.in.terminal")
    val copyPathLabel = stringResource("agents.view.workspace.copy.path")
    val gitMenuLabel = stringResource("agents.editor.git.menu")
    val annotateBlameLabel = stringResource("agents.editor.gitBlame.annotate")
    val hideBlameLabel = stringResource("agents.editor.gitBlame.hide")
    val showHistoryLabel = stringResource("agents.editor.gitHistory.show")
    val compareWithHeadLabel = stringResource("agents.editor.gitDiff.compare")
    val revertToHeadLabel = stringResource("agents.editor.gitDiff.revert")
    val addDiffToAgentLabel = stringResource("agents.editor.gitDiff.addToAgent")
    val currentOnAddFileToAgent by rememberUpdatedState(onAddFileToAgent)
    val currentOnOpenTerminal by rememberUpdatedState(onOpenTerminal)
    val currentFile by rememberUpdatedState(file)
    val currentOnShowGitHistory by rememberUpdatedState(onShowGitHistory)
    val currentOnToggleGitBlame by rememberUpdatedState(onToggleGitBlame)
    val isCurrentGitBlameEnabled by rememberUpdatedState(gitBlameEnabled)
    val currentOnCompareWithHead by rememberUpdatedState(onCompareWithHead)
    val currentOnRevertToHead by rememberUpdatedState(onRevertToHead)
    val currentOnAddDiffToAgent by rememberUpdatedState(onAddDiffToAgent)
    val canCurrentlyAddDiffToAgent by rememberUpdatedState(canAddDiffToAgent)
    return remember(
        addFileLabel,
        openInLabel,
        defaultAppLabel,
        fileManagerLabel,
        terminalLabel,
        copyPathLabel,
        gitMenuLabel,
        annotateBlameLabel,
        hideBlameLabel,
        showHistoryLabel,
        compareWithHeadLabel,
        revertToHeadLabel,
        addDiffToAgentLabel,
    ) {
        {
            buildList {
                currentOnAddFileToAgent?.let { onClick ->
                    add(
                        AppContextMenuItem(
                            label = addFileLabel,
                            icon = Icons.Default.AttachFile,
                            group = AGENT_CONTEXT_MENU_GROUP,
                            enabled = canAddFileToAgent,
                            onClick = onClick,
                        ),
                    )
                }
                val shownFile = currentFile?.absoluteFile
                val openInItems = openInContextMenuItems(
                    file = shownFile,
                    onOpenTerminal = currentOnOpenTerminal,
                    defaultAppLabel = defaultAppLabel,
                    fileManagerLabel = fileManagerLabel,
                    terminalLabel = terminalLabel,
                )
                if (openInItems.isNotEmpty()) {
                    add(
                        AppContextSubmenuItem(
                            label = openInLabel,
                            items = openInItems,
                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                            group = "file",
                        ),
                    )
                }
                if (shownFile != null) {
                    add(
                        AppContextMenuItem(
                            label = copyPathLabel,
                            icon = Icons.Default.ContentCopy,
                            group = "file",
                            onClick = { workspaceCopyToClipboard(shownFile.path) },
                        ),
                    )
                }
                val gitItems = buildList {
                    currentOnCompareWithHead?.let { onClick ->
                        add(
                            AppContextMenuItem(
                                label = compareWithHeadLabel,
                                icon = Icons.Default.Visibility,
                                onClick = onClick,
                            ),
                        )
                    }
                    currentOnRevertToHead?.let { onClick ->
                        add(
                            AppContextMenuItem(
                                label = revertToHeadLabel,
                                icon = Icons.Default.History,
                                onClick = onClick,
                            ),
                        )
                    }
                    currentOnAddDiffToAgent?.let { onClick ->
                        add(
                            AppContextMenuItem(
                                label = addDiffToAgentLabel,
                                icon = Icons.Default.AttachFile,
                                enabled = canCurrentlyAddDiffToAgent,
                                onClick = onClick,
                            ),
                        )
                    }
                    currentOnShowGitHistory?.let { onClick ->
                        add(
                            AppContextMenuItem(
                                label = showHistoryLabel,
                                icon = Icons.Default.History,
                                onClick = onClick,
                            ),
                        )
                    }
                    currentOnToggleGitBlame?.let { onClick ->
                        add(
                            AppContextMenuItem(
                                label = if (isCurrentGitBlameEnabled) hideBlameLabel else annotateBlameLabel,
                                icon = Icons.AutoMirrored.Filled.CallSplit,
                                onClick = onClick,
                            ),
                        )
                    }
                }
                if (gitItems.isNotEmpty()) {
                    add(
                        AppContextSubmenuItem(
                            label = gitMenuLabel,
                            items = gitItems,
                            icon = Icons.AutoMirrored.Filled.CallSplit,
                            group = "file",
                        ),
                    )
                }
            }
        }
    }
}

/** The `Open In ▸` items: Default App and the file manager while there is a [file], and Terminal with [onOpenTerminal]. */
private fun openInContextMenuItems(
    file: File?,
    onOpenTerminal: (() -> Unit)?,
    defaultAppLabel: String,
    fileManagerLabel: String,
    terminalLabel: String,
): List<AppContextMenuItem> = buildList {
    if (file != null) {
        add(
            AppContextMenuItem(
                label = defaultAppLabel,
                icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                onClick = { Platform.openWithDefaultApp(file) },
            ),
        )
        add(
            AppContextMenuItem(
                label = fileManagerLabel,
                icon = Icons.Default.FolderOpen,
                onClick = { Platform.openInFileManager(file) },
            ),
        )
    }
    onOpenTerminal?.let { onClick ->
        add(AppContextMenuItem(label = terminalLabel, icon = Icons.Default.Terminal, onClick = onClick))
    }
}

internal object AgentDocumentEditorRegistry {
    private val editors = listOf(MarkdownEditor, StandardDocumentEditor)

    fun forFile(file: File): AgentDocumentEditor = editors.first { it.supports(file) }
}
