/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.vcs.VcsCloneBlock
import io.askimo.core.vcs.VcsCloneResult
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.action.GitCloneRun
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentGitCloneDialogTest {

    @Test
    fun `Clone waits for a valid address, names the folder after it, and clones into the chosen folder`(@TempDir tempDir: Path) {
        val requests = CopyOnWriteArrayList<List<Any>>()
        val cloned = CopyOnWriteArrayList<File>()
        val clone: GitCloneRun = { url, parent, name, _ ->
            requests += listOf(url, parent, name)
            VcsCloneResult.Done(parent.resolve(name))
        }

        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { agentGitCloneDialog(tempDir.toString(), clone, { cloned += it }, {}) } }

            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsNotEnabled()

            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextInput("not a repository")
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsNotEnabled()
            onNodeWithText("Enter an https, ssh or git address", substring = true).assertExists()

            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextReplacement(" https://github.com/owner/askimo.git ")
            onNodeWithTag(GIT_CLONE_NAME_TEST_TAG).assertTextContains("askimo")
            onNodeWithText("Clones to ${File(tempDir.toFile(), "askimo").path}").assertExists()
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsEnabled()

            onNodeWithTag(GIT_CLONE_NAME_TEST_TAG).performTextReplacement("my-askimo")
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).performClick()
            waitUntil(timeoutMillis = 5_000) { cloned.isNotEmpty() }
        }

        assertEquals(listOf(listOf("https://github.com/owner/askimo.git", tempDir, "my-askimo")), requests.toList())
        assertEquals(listOf(tempDir.resolve("my-askimo").toFile()), cloned.toList())
    }

    @Test
    fun `the HTTPS and SSH chips rewrite the address, and a pasted address moves the chips`(@TempDir tempDir: Path) {
        val requests = CopyOnWriteArrayList<String>()
        val clone: GitCloneRun = { url, parent, name, _ ->
            requests += url
            VcsCloneResult.Done(parent.resolve(name))
        }

        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { agentGitCloneDialog(tempDir.toString(), clone, {}, {}) } }
            val https = onNodeWithTag("$GIT_CLONE_TRANSPORT_TEST_TAG-HTTPS")
            val ssh = onNodeWithTag("$GIT_CLONE_TRANSPORT_TEST_TAG-SSH")

            https.assertIsSelected()
            ssh.assertIsNotSelected()

            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextInput("https://github.com/owner/askimo.git")
            ssh.performClick()
            ssh.assertIsSelected()
            https.assertIsNotSelected()
            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).assertTextContains("git@github.com:owner/askimo.git")
            onNodeWithTag(GIT_CLONE_NAME_TEST_TAG).assertTextContains("askimo")

            https.performClick()
            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).assertTextContains("https://github.com/owner/askimo.git")

            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextReplacement("git@gitlab.com:group/project.git")
            ssh.assertIsSelected()
            https.assertIsNotSelected()
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsEnabled()

            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextReplacement("https://gitlab.com/group/project.git")
            https.assertIsSelected()

            ssh.performClick()
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).performClick()
            waitUntil(timeoutMillis = 5_000) { requests.isNotEmpty() }
        }

        assertEquals(listOf("git@gitlab.com:group/project.git"), requests.toList())
    }

    @Test
    fun `a folder name that is not one folder disables Clone`(@TempDir tempDir: Path) {
        val clone: GitCloneRun = { _, parent, name, _ -> VcsCloneResult.Done(parent.resolve(name)) }

        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { agentGitCloneDialog(tempDir.toString(), clone, {}, {}) } }

            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextInput("git@github.com:owner/askimo.git")
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsEnabled()

            onNodeWithTag(GIT_CLONE_NAME_TEST_TAG).performTextReplacement("a/b")
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsNotEnabled()
            onNodeWithText("Use one folder name", substring = true).assertExists()
        }
    }

    @Test
    fun `a clone that fails shows git's message and stays open, so the address can be fixed`(@TempDir tempDir: Path) {
        var results = listOf<VcsCloneResult>(VcsCloneResult.Failed("fatal: repository 'x' not found"), VcsCloneResult.Blocked(VcsCloneBlock.FOLDER_EXISTS))
        val cloned = CopyOnWriteArrayList<File>()
        var dismissed = false
        val clone: GitCloneRun = { _, _, _, _ ->
            results.first().also { results = results.drop(1) }
        }

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentGitCloneDialog(tempDir.toString(), clone, { cloned += it }, { dismissed = true })
                }
            }
            onNodeWithTag(GIT_CLONE_URL_TEST_TAG).performTextInput("https://github.com/owner/askimo.git")
            onAllNodesWithTag(GIT_CLONE_FAILURE_TEST_TAG).assertCountEquals(0)

            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(GIT_CLONE_FAILURE_TEST_TAG).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Clone failed").assertExists()
            onNodeWithText("fatal: repository 'x' not found", substring = true, useUnmergedTree = true).assertExists()
            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).assertIsEnabled()

            onNodeWithTag(GIT_CLONE_CONFIRM_TEST_TAG).performClick()
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithText("A folder named askimo already exists there.").fetchSemanticsNodes().isNotEmpty()
            }
        }

        assertTrue(cloned.isEmpty())
        assertFalse(dismissed)
    }
}
