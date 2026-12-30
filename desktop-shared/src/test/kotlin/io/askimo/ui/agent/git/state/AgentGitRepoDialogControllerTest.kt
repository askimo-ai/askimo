/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import io.askimo.core.vcs.VcsCompareTarget
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.model.BASE_OID
import io.askimo.ui.agent.git.model.DETECTED_BASE
import io.askimo.ui.agent.git.model.FakeRepository
import io.askimo.ui.agent.git.model.gitBranchLogCommand
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
class AgentGitRepoDialogControllerTest {

    @Test
    fun `the dialog request belongs to the workspace it opened in`(@TempDir tempDir: Path) {
        val first = tempDir.resolve("first")
        val second = tempDir.resolve("second")
        val controller = AgentGitRepoDialogController()

        controller.open(AgentGitRepoDialogRequest(first), workspaceRoot = first)
        controller.onWorkspaceChanged(first)
        assertEquals(AgentGitRepoDialogRequest(first), controller.visibleRequest(first))
        assertNull(controller.visibleRequest(second))

        controller.onWorkspaceChanged(second)
        assertNull(controller.request)
    }

    @Test
    fun `the last repository the dialog opened on is remembered per workspace`(@TempDir tempDir: Path) {
        val first = tempDir.resolve("first")
        val second = tempDir.resolve("second")
        val controller = AgentGitRepoDialogController()

        controller.open(AgentGitRepoDialogRequest(first.resolve("app")), workspaceRoot = first)
        controller.open(AgentGitRepoDialogRequest(first.resolve("lib"), view = AgentGitRepoView.HISTORY), workspaceRoot = first)
        controller.close()
        controller.open(AgentGitRepoDialogRequest(second.resolve("api")), workspaceRoot = second.resolve("."))
        controller.onWorkspaceChanged(first)

        assertEquals(first.resolve("lib"), controller.lastOpenedRepo(first))
        assertEquals(second.resolve("api"), controller.lastOpenedRepo(second))
        assertNull(controller.lastOpenedRepo(tempDir))
    }

    @Test
    fun `Show Branch Log runs git log from the merge base, and opens the dialog without one`(@TempDir tempDir: Path) = runBlocking {
        val repository = FakeRepository(tempDir)
        val controller = AgentGitRepoDialogController()
        val commands = CopyOnWriteArrayList<String>()

        coroutineScope {
            controller.showBranchLog(tempDir, tempDir, repository, savedBase = null, scope = this) { command, _ -> commands += command }
        }
        assertEquals(listOf("git log --oneline --decorate $BASE_OID..HEAD"), commands)
        assertNull(controller.request)

        repository.mergeBase = null
        coroutineScope {
            controller.showBranchLog(tempDir, tempDir, repository, savedBase = null, scope = this) { command, _ -> commands += command }
        }
        assertEquals(1, commands.size)
        assertEquals(AgentGitRepoDialogRequest(tempDir), controller.request)

        val summary = (repository.summary(tempDir) as VcsRepoResult.Ok).value
        val target = VcsCompareTarget(DETECTED_BASE, VcsCompareTarget.Source.REMOTE_HEAD, BASE_OID, ahead = 2, behind = 1)
        assertNull(gitBranchLogCommand(summary.copy(target = target, headOid = "HEAD; rm -rf ~")))
        assertNull(gitBranchLogCommand(summary.copy(target = target.copy(mergeBase = "--output=log.txt"))))
    }
}
