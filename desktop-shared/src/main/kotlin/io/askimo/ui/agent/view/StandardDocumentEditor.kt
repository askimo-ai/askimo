/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.io.File

internal object StandardDocumentEditor : AgentDocumentEditor {
    override val modes = listOf(AgentDocumentEditorMode.EDIT)
    override val defaultMode = AgentDocumentEditorMode.EDIT

    override fun supports(file: File): Boolean = true

    @Composable
    override fun content(
        context: AgentDocumentEditorContext,
        modifier: Modifier,
    ) {
        agentCodeEditor(
            path = context.path,
            displayName = context.displayName,
            session = context.session,
            openSearchRequest = context.searchRequest,
            onSearchRequestHandled = context.onSearchRequestHandled,
            onCursorChange = context.onCursorChange,
            onAddSelectionToAgent = context.onAddSelectionToAgent,
            onAddFileToAgent = context.onAddFileToAgent,
            canAddFileToAgent = context.canAddFileToAgent,
            onOpenTerminal = context.onOpenTerminal,
            lineChanges = context.lineChanges,
            shouldHighlightLineChanges = context.shouldHighlightLineChanges,
            agentHunkActions = context.agentHunkActions,
            gitBlameEnabled = context.isGitBlameEnabled,
            gitBlame = context.gitBlame,
            onToggleGitBlame = context.onToggleGitBlame,
            onOpenGitCommit = context.onOpenGitCommit,
            onShowGitHistory = context.onShowGitHistory,
            onCompareWithHead = context.onCompareWithHead,
            onRevertToHead = context.onRevertToHead,
            onAddDiffToAgent = context.onAddDiffToAgent,
            canAddDiffToAgent = context.canAddDiffToAgent,
            revealRequest = context.revealRequest,
            onRevealHandled = context.onRevealHandled,
            navigationCommand = context.navigationCommand,
            onNavigationCommandHandled = context.onNavigationCommandHandled,
            formatRequest = context.formatRequest,
            onFormatRequestHandled = context.onFormatRequestHandled,
            onNavigate = context.onNavigate,
            onPreviewDefinition = context.onPreviewDefinition,
            onRunTarget = context.onRunTarget,
            onDebugTarget = context.onDebugTarget,
            breakpointStore = context.breakpoints,
            executionPoint = context.executionPoint,
            modifier = modifier,
        )
    }
}
