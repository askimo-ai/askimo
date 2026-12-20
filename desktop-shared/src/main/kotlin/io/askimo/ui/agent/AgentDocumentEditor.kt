/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Edit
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
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem
import java.io.File
import java.nio.file.Path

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
    val searchRequestId: Int,
    val onSearchRequestHandled: () -> Unit,
    val onOpenSearch: () -> Unit,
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
): () -> List<ContextMenuItem> {
    val addFileLabel = stringResource("agents.attach.file.add")
    val openTerminalLabel = stringResource("agents.view.workspace.open.terminal")
    val currentOnAddFileToAgent by rememberUpdatedState(onAddFileToAgent)
    val currentOnOpenTerminal by rememberUpdatedState(onOpenTerminal)
    return remember(addFileLabel, openTerminalLabel) {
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
            }
        }
    }
}

internal object AgentDocumentEditorRegistry {
    private val editors = listOf(MarkdownEditor, StandardDocumentEditor)

    fun forFile(file: File): AgentDocumentEditor = editors.first { it.supports(file) }
}
