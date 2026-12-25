/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Edit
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
import io.askimo.ui.agent.navigation.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.DefinitionPreview
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppContextSubmenuItem
import java.io.File
import java.nio.file.Path

internal enum class AgentDocumentEditorMode(
    val labelKey: String,
    val icon: ImageVector,
) {
    EDIT("agents.editor.mode.edit", Icons.Default.Edit),
    PREVIEW("agents.editor.mode.preview", Icons.Default.Visibility),
}

/** Opens the editor's find bar, with the replace row ([REPLACE]) or without it ([FIND]). */
internal enum class AgentEditorSearchRequest {
    FIND,
    REPLACE,
}

/** A Find or Replace from the menu bar for the active tab; [id] lets a repeated command through. */
internal data class AgentEditorSearchCommand(
    val id: Long,
    val request: AgentEditorSearchRequest,
)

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
    val gitBlameEnabled: Boolean = false,
    val gitBlame: VcsBlame? = null,
    val onToggleGitBlame: (() -> Unit)? = null,
    val onOpenGitCommit: (Path, String) -> Unit = { _, _ -> },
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
    /** Go to Definition or Find Usages at the caret; null where code navigation isn't offered. */
    val onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)? = null,
    /** What Go to Definition would find, for the ⌘/Ctrl-hover tooltip; null shows no preview. */
    val onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)? = null,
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

@Composable
internal fun rememberAgentFileContextMenuItems(
    onAddFileToAgent: (() -> Unit)?,
    canAddFileToAgent: Boolean,
    onOpenTerminal: (() -> Unit)?,
    onShowGitHistory: (() -> Unit)? = null,
    gitBlameEnabled: Boolean = false,
    onToggleGitBlame: (() -> Unit)? = null,
    onCompareWithHead: (() -> Unit)? = null,
    onRevertToHead: (() -> Unit)? = null,
    onAddDiffToAgent: (() -> Unit)? = null,
    canAddDiffToAgent: Boolean = true,
): () -> List<ContextMenuItem> {
    val addFileLabel = stringResource("agents.attach.file.add")
    val openTerminalLabel = stringResource("agents.view.workspace.open.terminal")
    val gitMenuLabel = stringResource("agents.editor.git.menu")
    val annotateBlameLabel = stringResource("agents.editor.gitBlame.annotate")
    val hideBlameLabel = stringResource("agents.editor.gitBlame.hide")
    val showHistoryLabel = stringResource("agents.editor.gitHistory.show")
    val compareWithHeadLabel = stringResource("agents.editor.gitDiff.compare")
    val revertToHeadLabel = stringResource("agents.editor.gitDiff.revert")
    val addDiffToAgentLabel = stringResource("agents.editor.gitDiff.addToAgent")
    val currentOnAddFileToAgent by rememberUpdatedState(onAddFileToAgent)
    val currentOnOpenTerminal by rememberUpdatedState(onOpenTerminal)
    val currentOnShowGitHistory by rememberUpdatedState(onShowGitHistory)
    val currentOnToggleGitBlame by rememberUpdatedState(onToggleGitBlame)
    val currentGitBlameEnabled by rememberUpdatedState(gitBlameEnabled)
    val currentOnCompareWithHead by rememberUpdatedState(onCompareWithHead)
    val currentOnRevertToHead by rememberUpdatedState(onRevertToHead)
    val currentOnAddDiffToAgent by rememberUpdatedState(onAddDiffToAgent)
    val currentCanAddDiffToAgent by rememberUpdatedState(canAddDiffToAgent)
    return remember(
        addFileLabel,
        openTerminalLabel,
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
                currentOnOpenTerminal?.let { onClick ->
                    add(
                        AppContextMenuItem(
                            label = openTerminalLabel,
                            icon = Icons.Default.Terminal,
                            group = "file",
                            onClick = onClick,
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
                                enabled = currentCanAddDiffToAgent,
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
                                label = if (currentGitBlameEnabled) hideBlameLabel else annotateBlameLabel,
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

internal object AgentDocumentEditorRegistry {
    private val editors = listOf(MarkdownEditor, StandardDocumentEditor)

    fun forFile(file: File): AgentDocumentEditor = editors.first { it.supports(file) }
}
