/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.diff.LineChange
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

internal object AgentDocumentEditorRegistry {
    private val editors = listOf(MarkdownEditor, StandardDocumentEditor)

    fun forFile(file: File): AgentDocumentEditor = editors.first { it.supports(file) }
}
