/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.agent.model.AgentShellCommand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.file.Path

class AgentGitMenuCommandsTest {
    private val root = Path.of("/w/app")

    @Test
    fun `each Git menu command opens the whole repository on its view or with its action`() {
        val requests = AgentShellCommand.entries.associateWith { gitMenuRequest(it, root) }.filterValues { it != null }

        assertEquals(
            mapOf(
                AgentShellCommand.GIT_REPOSITORY to AgentGitRepoDialogRequest(root),
                AgentShellCommand.GIT_BRANCH_COMMITS to AgentGitRepoDialogRequest(root, view = AgentGitRepoView.COMMITS),
                AgentShellCommand.GIT_COMPARE to AgentGitRepoDialogRequest(root, view = AgentGitRepoView.COMPARE),
                AgentShellCommand.GIT_UNCOMMITTED to AgentGitRepoDialogRequest(root, view = AgentGitRepoView.CHANGES),
                AgentShellCommand.GIT_HISTORY to AgentGitRepoDialogRequest(root, view = AgentGitRepoView.HISTORY),
                AgentShellCommand.GIT_FETCH to AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.FETCH),
                AgentShellCommand.GIT_PULL to AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.PULL),
                AgentShellCommand.GIT_PUSH to AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.PUSH),
                AgentShellCommand.GIT_SWITCH_BRANCH to AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.SWITCH_BRANCH),
                AgentShellCommand.GIT_STASH to AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.STASH),
                AgentShellCommand.GIT_COMMIT to AgentGitRepoDialogRequest(root, action = AgentGitRepoAction.COMMIT),
            ),
            requests,
        )
        assertNull(gitMenuRequest(AgentShellCommand.FIND, root))
    }
}
