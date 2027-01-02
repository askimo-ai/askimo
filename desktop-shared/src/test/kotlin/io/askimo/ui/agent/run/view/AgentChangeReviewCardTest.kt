/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.changes.service.WorkspaceChangeTracker
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.run.state.AgentChangeReview
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentChangeReviewCardTest {
    @TempDir
    lateinit var temp: Path

    @Test
    fun `lists the agent's changes and Deny all puts them back`() {
        val workspace = temp.resolve("workspace").toFile().apply { mkdirs() }
        workspace.resolve("a.txt").writeText("v1")
        val review = AgentChangeReview(workspace, { WorkspaceChangeTracker.create(it) })
        runBlocking {
            val handle = review.beginTurn()
            workspace.resolve("a.txt").writeText("v2")
            workspace.resolve("b.txt").writeText("new")
            review.finishTurn(handle, AgentMode.AGENT)
        }
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentChangeReviewCard(review, onShowDiff = {}, onOpenFile = {}, onDeny = denyNow(review))
                    }
                }
                onNodeWithText(string("agents.changes.title", 2)).assertExists()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}a.txt").assertExists()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}b.txt").assertExists()
                onNodeWithText(string("agents.changes.collapse")).assertDoesNotExist()

                onNodeWithTag(AGENT_CHANGE_TOGGLE_TAG).performClick()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}a.txt").assertDoesNotExist()
                onNodeWithText(string("agents.changes.acceptAll")).assertExists()
                onNodeWithTag(AGENT_CHANGE_TOGGLE_TAG).performClick()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}a.txt").assertExists()

                onNodeWithText(string("agents.changes.denyAll")).performClick()

                waitUntil(timeoutMillis = 5_000) { review.state.value.entries.isEmpty() }
                waitForIdle()
                onNodeWithTag(AGENT_CHANGE_REVIEW_TAG).assertDoesNotExist()
            }
            assertEquals("v1", workspace.resolve("a.txt").readText())
            assertFalse(workspace.resolve("b.txt").exists())
        } finally {
            review.close()
        }
    }

    @Test
    fun `a row's Accept icon keeps that file and removes only its row`() {
        val workspace = temp.resolve("workspace").toFile().apply { mkdirs() }
        val review = AgentChangeReview(workspace, { WorkspaceChangeTracker.create(it) })
        runBlocking {
            val handle = review.beginTurn()
            workspace.resolve("a.txt").writeText("new")
            workspace.resolve("b.txt").writeText("new")
            review.finishTurn(handle, AgentMode.AGENT)
        }
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentChangeReviewCard(review, onShowDiff = {}, onOpenFile = {}, onDeny = denyNow(review))
                    }
                }
                onNodeWithText(string("agents.changes.accept")).assertDoesNotExist()
                val accept = onNode(
                    hasContentDescription(string("agents.changes.accept")) and
                        hasAnyAncestor(hasTestTag("${AGENT_CHANGE_ROW_TAG_PREFIX}a.txt")),
                )
                // Hover first, as a user does, so the tooltip opens before the press rather than during it.
                accept.performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(1_000)
                accept.performMouseInput { click(center) }

                waitUntil(timeoutMillis = 5_000) { review.state.value.entries.size == 1 }
                waitForIdle()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}a.txt").assertDoesNotExist()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}b.txt").assertExists()
            }
            assertEquals("new", workspace.resolve("a.txt").readText())
        } finally {
            review.close()
        }
    }

    @Test
    fun `while the agent runs Deny all asks to stop it and puts the files back when the turn ends`() {
        val workspace = temp.resolve("workspace").toFile().apply { mkdirs() }
        val review = AgentChangeReview(workspace, { WorkspaceChangeTracker.create(it) })
        val handle = runBlocking {
            review.beginTurn().also {
                workspace.resolve("a.txt").writeText("new")
                review.refresh(it, AgentMode.AGENT)
            }
        }
        val denied = mutableListOf<String?>()
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentChangeReviewCard(review, onShowDiff = {}, onOpenFile = {}, onDeny = { path ->
                            denied += path
                            runBlocking { review.denyAfterTurn(path) }
                        })
                    }
                }
                onNodeWithText(string("agents.changes.title.running", 1)).assertExists()
                onNodeWithTag("${AGENT_CHANGE_ROW_TAG_PREFIX}a.txt").assertExists()
                val denyAll = onNodeWithText(string("agents.changes.denyAll"))
                denyAll.assertIsEnabled()
                // Hover first, as a user does, so the tooltip opens before the press rather than during it.
                denyAll.performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(1_000)
                denyAll.performMouseInput { click(center) }
                waitForIdle()
                assertEquals(listOf<String?>(null), denied)
                denyAll.assertIsNotEnabled()
                onNodeWithText(string("agents.changes.acceptAll")).assertIsNotEnabled()
                assertTrue(workspace.resolve("a.txt").exists(), "nothing is put back while the agent runs")

                runBlocking { review.finishTurn(handle, AgentMode.AGENT) }
                waitForIdle()
                onNodeWithTag(AGENT_CHANGE_REVIEW_TAG).assertDoesNotExist()
            }
            assertFalse(workspace.resolve("a.txt").exists())
        } finally {
            review.close()
        }
    }

    /** Denies at once, as the run view model does when no turn runs. */
    private fun denyNow(review: AgentChangeReview): (String?) -> Unit = { path ->
        CoroutineScope(Dispatchers.Default).launch { if (path == null) review.denyAll() else review.deny(path) }
    }

    private fun string(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)
}
