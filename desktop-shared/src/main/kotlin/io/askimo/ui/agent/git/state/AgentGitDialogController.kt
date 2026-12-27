/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.vcs.diff.UnifiedLineDiff
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.git.model.GitCommitRef
import java.nio.file.Path

internal sealed interface AgentGitDialogView {
    data object Changes : AgentGitDialogView

    /** [initialCommit] comes from a blame click. */
    data class History(val initialCommit: GitCommitRef? = null) : AgentGitDialogView
}

/** What the Git dialog shows, for the active file at [path]. Opening it again replaces the request. */
internal data class AgentGitDialogRequest(
    val path: String,
    val displayPath: String,
    val view: AgentGitDialogView,
    /** Taken when the dialog opens; null unless the working-tree diff was ready. Enables the Changes view. */
    val changes: AgentGitChangesSnapshot?,
    /** The file's repository when its history can be shown (a committed file in a repository with commits). Enables the History view. */
    val repoRoot: Path?,
)

/** The ready working-tree diff when the dialog opened, plus what Revert needs. */
internal data class AgentGitChangesSnapshot(
    val diff: UnifiedLineDiff,
    val baseline: String,
    val session: AgentWorkspaceDocumentSession,
)

/**
 * The Git dialog request for the editor, and the reveal request a line opened from it sends back to
 * the editor. The dialog belongs to the active tab: it closes when another tab becomes active.
 */
internal class AgentGitDialogController {
    var request by mutableStateOf<AgentGitDialogRequest?>(null)
        private set

    /** A line opened from the dialog. Its ID is negative, so it never clashes with the caller's requests. */
    var revealRequest by mutableStateOf<AgentEditorRevealRequest?>(null)
        private set

    private var lastRevealId = 0L

    fun open(request: AgentGitDialogRequest) {
        this.request = request
    }

    fun close() {
        request = null
    }

    fun onActivePathChanged(activePath: String?) {
        if (request?.path != activePath) request = null
    }

    /** The request to draw while [activePath] is active, so a stale request never shows for one frame. */
    fun visibleRequest(activePath: String?): AgentGitDialogRequest? = request?.takeIf { it.path == activePath }

    /** Closes the dialog and asks the editor to put the caret on 1-based [line] of the dialog's file. */
    fun openLine(line: Int) {
        val current = request ?: return
        request = null
        revealRequest = AgentEditorRevealRequest(
            id = --lastRevealId,
            path = current.path,
            line = line,
            startColumn = 0,
            endColumn = 0,
            matchedText = "",
        )
    }

    /** Clears the reveal request with [id] and returns true, or returns false when [id] is not this controller's. */
    fun onRevealHandled(id: Long): Boolean {
        if (id != revealRequest?.id) return false
        revealRequest = null
        return true
    }
}
