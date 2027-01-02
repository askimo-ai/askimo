/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.changes.service.WorkspaceChangeTracker
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.run.model.AgentInlineDiff
import io.askimo.ui.agent.run.state.AgentChangeReview
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentPendingChangeBarTest {
    @TempDir
    lateinit var temp: Path

    @Test
    fun `the bar's actions are icons and Accept keeps the agent's change`() {
        val workspace = temp.resolve("workspace").toFile().apply { mkdirs() }
        val file = workspace.resolve("a.txt").apply { writeText("v1") }
        val review = AgentChangeReview(workspace, { WorkspaceChangeTracker.create(it) })
        runBlocking {
            val handle = review.beginTurn()
            file.writeText("v2")
            review.finishTurn(handle, AgentMode.AGENT)
        }
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentPendingChangeBar(review, file, onShowDiff = {})
                    }
                }
                onNodeWithTag(AGENT_PENDING_CHANGE_BAR_TAG).assertExists()
                onNodeWithText(string("agents.changes.accept")).assertDoesNotExist()
                onNode(hasContentDescription(string("agents.changes.deny"))).assertExists()

                val accept = onNode(hasContentDescription(string("agents.changes.accept")))
                // Hover first, as a user does, so the tooltip opens before the press rather than during it.
                accept.performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(1_000)
                accept.performMouseInput { click(center) }

                waitUntil(timeoutMillis = 5_000) { review.state.value.entries.isEmpty() }
                waitForIdle()
                onNodeWithTag(AGENT_PENDING_CHANGE_BAR_TAG).assertDoesNotExist()
            }
            assertEquals("v2", file.readText())
        } finally {
            review.close()
        }
    }

    @Test
    fun `the bar counts the agent's lines and moves between its changes, wrapping around`() {
        val workspace = temp.resolve("workspace").toFile().apply { mkdirs() }
        val file = workspace.resolve("a.txt").apply { writeText("v1") }
        val review = AgentChangeReview(workspace, { WorkspaceChangeTracker.create(it) })
        runBlocking {
            val handle = review.beginTurn()
            file.writeText("v2")
            review.finishTurn(handle, AgentMode.AGENT)
        }
        val diff = AgentInlineDiff.Ready(
            listOf(
                LineHunk(LineChange(LineChangeType.MODIFIED, 4, 6), listOf("old")),
                LineHunk(LineChange(LineChangeType.ADDED, 19, 20), emptyList()),
            ),
        )
        val revealed = mutableListOf<Int>()
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentPendingChangeBar(review, file, onShowDiff = {}, diff = diff, onRevealLine = { revealed += it })
                    }
                }
                onNodeWithText("+3").assertExists()
                onNodeWithText("-1").assertExists()

                val next = onNode(hasContentDescription(string("agents.changes.editor.next")))
                val previous = onNode(hasContentDescription(string("agents.changes.editor.previous")))
                listOf(next, next, next, previous).forEach { button ->
                    // Hover first, as a user does, so the tooltip opens before the press rather than during it.
                    button.performMouseInput { moveTo(center) }
                    mainClock.advanceTimeBy(1_000)
                    button.performMouseInput { click(center) }
                }
                waitForIdle()
                onNodeWithText(LocalizationManager.getString("agents.changes.editor.position", 2, 2)).assertExists()
            }
            assertEquals(listOf(5, 20, 5, 20), revealed)
        } finally {
            review.close()
        }
    }

    private fun string(key: String): String = LocalizationManager.getString(key)
}
