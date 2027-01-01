/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.core.agent.domain.Workspace
import io.askimo.ui.agent.quickrun.model.QuickRunMenuState
import java.io.File

/** A recent workspace in File > Switch Workspace; [isMissing] when its folder is gone. */
data class AgentMenuWorkspace(
    val name: String,
    val path: String,
    val isMissing: Boolean,
)

/**
 * What one host's Agent view offers right now, used to enable and check its menu items. [hasGitRepository] when the
 * workspace is, sits inside or holds a Git repository. [canFormatDocument] when the text editor shows a file that has a
 * formatter. [runTargetLabel] names what Run at Caret runs in the text editor, such as `Run "App"`, and is null when
 * there is nothing to run there. [debugTargetLabel] does the same for Debug at Caret, and is null when the target's
 * language can't be debugged. [canViewBreakpoints] when the workspace's breakpoints have loaded, so the breakpoints
 * dialog can open. [quickRuns] enables Run-menu actions; hosts without Quick Runs have no Run menu.
 */
data class AgentMenuState(
    val hasWorkspace: Boolean = false,
    val recentWorkspaces: List<AgentMenuWorkspace> = emptyList(),
    val hasActiveTab: Boolean = false,
    val hasClosedTab: Boolean = false,
    val canSwitchTab: Boolean = false,
    val isEditorFindAvailable: Boolean = false,
    val hasEditorSelection: Boolean = false,
    val canFormatDocument: Boolean = false,
    val canToggleMarkdownPreview: Boolean = false,
    val isFilesPanelVisible: Boolean = true,
    val isAgentPanelVisible: Boolean = true,
    val hasGitRepository: Boolean = false,
    val runTargetLabel: String? = null,
    val debugTargetLabel: String? = null,
    val canViewBreakpoints: Boolean = false,
    val quickRuns: QuickRunMenuState = QuickRunMenuState(),
)

/** How many recent workspaces the header switcher and File > Switch Workspace list. */
const val MAX_RECENT_WORKSPACES = 5

/**
 * The most recently used workspaces other than [currentId], newest first. Names that clash get their
 * parent folder, as Agent window titles do.
 */
internal fun recentAgentMenuWorkspaces(
    workspaces: List<Workspace>,
    currentId: String?,
    isDirectory: (String) -> Boolean,
    limit: Int = MAX_RECENT_WORKSPACES,
): List<AgentMenuWorkspace> = workspaces
    .asSequence()
    .filterNot { it.id == currentId }
    .sortedByDescending { it.lastUsedAt }
    .take(limit)
    .map { workspace ->
        AgentMenuWorkspace(
            name = workspaceDisplayName(workspace, workspaces),
            path = workspace.path,
            isMissing = !isDirectory(workspace.path),
        )
    }
    .toList()

/** [workspace]'s name, with its parent folder appended when another of [others] has the same name. */
internal fun workspaceDisplayName(workspace: Workspace, others: Collection<Workspace>): String {
    val isAmbiguous = others.any { it.name == workspace.name && it.path != workspace.path }
    val parent = File(workspace.path).parentFile?.name?.takeIf(String::isNotBlank)
    return if (isAmbiguous && parent != null) "${workspace.name} ($parent)" else workspace.name
}
