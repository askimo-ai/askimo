/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.agent.model.AgentShellCommand
import java.nio.file.Path

private val GIT_MENU_VIEWS = mapOf(
    AgentShellCommand.GIT_BRANCH_COMMITS to AgentGitRepoView.COMMITS,
    AgentShellCommand.GIT_COMPARE to AgentGitRepoView.COMPARE,
    AgentShellCommand.GIT_UNCOMMITTED to AgentGitRepoView.CHANGES,
    AgentShellCommand.GIT_HISTORY to AgentGitRepoView.HISTORY,
)

private val GIT_MENU_ACTIONS = mapOf(
    AgentShellCommand.GIT_FETCH to AgentGitRepoAction.FETCH,
    AgentShellCommand.GIT_PULL to AgentGitRepoAction.PULL,
    AgentShellCommand.GIT_PUSH to AgentGitRepoAction.PUSH,
    AgentShellCommand.GIT_SWITCH_BRANCH to AgentGitRepoAction.SWITCH_BRANCH,
    AgentShellCommand.GIT_STASH to AgentGitRepoAction.STASH,
    AgentShellCommand.GIT_COMMIT to AgentGitRepoAction.COMMIT,
)

/**
 * The Repository dialog request a Git menu [command] opens on [repoRoot]: the same as the folder's `Git ▸` menu, for the
 * whole repository. Null when [command] is not a Git menu command.
 */
internal fun gitMenuRequest(command: AgentShellCommand, repoRoot: Path): AgentGitRepoDialogRequest? {
    val view = GIT_MENU_VIEWS[command]
    val action = GIT_MENU_ACTIONS[command]
    val isGitMenuCommand = command == AgentShellCommand.GIT_REPOSITORY || view != null || action != null
    return if (isGitMenuCommand) AgentGitRepoDialogRequest(repoRoot, view = view, action = action) else null
}
