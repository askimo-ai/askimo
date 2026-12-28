/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.ui.agent.git.model.gitBranchLogCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.nio.file.Path

/** What the Repository dialog opens on, from the `Git ▸` menu; see [GitRepoBrowserState]. */
internal enum class AgentGitRepoView {
    COMMITS,
    COMPARE,
    CHANGES,
    HISTORY,
}

/**
 * What the Repository dialog shows: the repository at [repoRoot], on [view], or on what it picks itself when null.
 * [folder] filters the commits to those that changed a folder in the repository; null, or the root itself, shows them
 * all. [action] starts once the summary has loaded, unless the write guard (R11) disables it.
 * Opening it again replaces the request.
 */
internal data class AgentGitRepoDialogRequest(
    val repoRoot: Path,
    val folder: Path? = null,
    val view: AgentGitRepoView? = null,
    val action: AgentGitRepoAction? = null,
)

/**
 * The write actions the `Git ▸` menu opens the Repository dialog with. [SWITCH_BRANCH] opens its Branches column,
 * [NEW_BRANCH] asks for the name of a branch to create from the checked-out one, [STASH] opens the Stash dialog,
 * [COMMIT] the Commit dialog, and [PULL] the Pull dialog. [FETCH] and [PUSH] run.
 */
internal enum class AgentGitRepoAction {
    FETCH,
    PULL,
    PUSH,
    SWITCH_BRANCH,
    NEW_BRANCH,
    STASH,
    COMMIT,
}

/**
 * The Repository dialog request, and the summary load behind Show Branch Log in Terminal. Both
 * belong to the workspace they started in, and end when another workspace opens. It also
 * remembers, per workspace and in memory, the repository the dialog last opened on.
 */
internal class AgentGitRepoDialogController {
    var request by mutableStateOf<AgentGitRepoDialogRequest?>(null)
        private set

    private var workspaceRoot: Path? = null
    private var branchLogJob: Job? = null
    private val lastOpenedRepos = mutableMapOf<Path, Path>()

    fun open(request: AgentGitRepoDialogRequest, workspaceRoot: Path) {
        val root = workspaceRoot.toAbsolutePath().normalize()
        this.workspaceRoot = root
        this.request = request
        lastOpenedRepos[root] = request.repoRoot
    }

    /** The repository the dialog last opened on in the workspace at [workspaceRoot], from any entry point. */
    fun lastOpenedRepo(workspaceRoot: Path): Path? = lastOpenedRepos[workspaceRoot.toAbsolutePath().normalize()]

    fun close() {
        request = null
    }

    /** Closes the dialog and stops the branch-log load unless they started in the workspace at [root]. */
    fun onWorkspaceChanged(root: Path) {
        if (workspaceRoot == root.toAbsolutePath().normalize()) return
        request = null
        branchLogJob?.cancel()
        branchLogJob = null
    }

    /** The request to draw while the workspace at [root] is open, so a stale request never shows for one frame. */
    fun visibleRequest(root: Path): AgentGitRepoDialogRequest? = request?.takeIf { workspaceRoot == root.toAbsolutePath().normalize() }

    /**
     * Loads the summary of [repoRoot] with [savedBase] in [scope], then passes the branch-log command
     * and the summary to [onRun]. Without a command (no base, no common history, or the summary
     * failed) it opens the dialog, which says why. A second call restarts the load.
     */
    fun showBranchLog(
        repoRoot: Path,
        workspaceRoot: Path,
        repository: WorkspaceVcsRepository,
        savedBase: String?,
        scope: CoroutineScope,
        onRun: (command: String, summary: VcsRepoSummary) -> Unit,
    ) {
        branchLogJob?.cancel()
        this.workspaceRoot = workspaceRoot.toAbsolutePath().normalize()
        branchLogJob = scope.launch {
            val summary = (repository.summary(repoRoot, savedBase) as? VcsRepoResult.Ok)?.value
            val command = summary?.let(::gitBranchLogCommand)
            if (summary != null && command != null) {
                onRun(command, summary)
            } else {
                open(AgentGitRepoDialogRequest(repoRoot), workspaceRoot)
            }
        }
    }
}
