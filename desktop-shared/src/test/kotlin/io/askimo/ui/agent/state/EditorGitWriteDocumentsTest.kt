/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.config.AppConfig
import io.askimo.core.config.EditorConfig
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.WorkspaceVcsStatus
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
class EditorGitWriteDocumentsTest {

    @Test
    fun `Switch Branch saves an open file first, stashes its edit when asked, and shows the branch's version`(@TempDir tempDir: Path) = runBlocking {
        // Neither autosave nor the poll for external changes runs during the test: the switch saves and reloads the file.
        AppConfig.updateField("editor.autosaveDelayMillis", EditorConfig.MAX_AUTOSAVE_DELAY_MILLIS)
        AppConfig.updateField("editor.externalChangePollMillis", EditorConfig.MAX_EXTERNAL_CHANGE_POLL_MILLIS)
        runGit(tempDir, "init", "-q", "-b", "main")
        runGit(tempDir, "config", "user.name", "Test Author")
        runGit(tempDir, "config", "user.email", "test@example.com")
        val shared = Files.writeString(tempDir.resolve("shared.txt"), "on main\n")
        runGit(tempDir, "add", "-A")
        runGit(tempDir, "commit", "-q", "-m", "main")
        runGit(tempDir, "switch", "-q", "-c", "other")
        Files.writeString(shared, "on other\n")
        runGit(tempDir, "commit", "-q", "-am", "other")
        runGit(tempDir, "switch", "-q", "main")
        val vcs = WorkspaceVcsStatus.create(tempDir)
        val session = AgentWorkspaceDocumentSessions.get(shared.toString())
        val changed = CopyOnWriteArrayList<Path>()

        try {
            withTimeout(5_000) { session.state.first { it.isLoaded } }
            session.updateText("edited on main\n")
            coroutineScope {
                val reload = { Job().apply { complete() } }
                val coordinator = GitWriteCoordinator(
                    vcs,
                    tempDir,
                    scope = this,
                    reload = reload,
                    documents = EditorGitWriteDocuments,
                    onWorkingTreeChanged = { changed.add(it) },
                )
                assertTrue(coordinator.needsSwitchConfirmation(VcsRepoResult.Ok(0)))
                coordinator.switchBranch(VcsSwitchTarget.Local("other"), stashFirst = true)?.join()
                assertNull(coordinator.failure)
                assertEquals(true, coordinator.done?.hasStashedChanges)
            }
            assertEquals("other", runGit(tempDir, "branch", "--show-current").trim())
            assertEquals("on other\n", session.state.value.text)
            assertFalse(session.state.value.isDirty)
            assertTrue("+edited on main" in runGit(tempDir, "stash", "show", "-p"))
            assertEquals(listOf(tempDir), changed)
        } finally {
            AgentWorkspaceDocumentSessions.remove(shared.toString())
            vcs.close()
        }
    }
}

/** Runs git in [dir] and returns what it printed; fails the test when git fails. */
private fun runGit(dir: Path, vararg args: String): String {
    val process = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
    return output
}
