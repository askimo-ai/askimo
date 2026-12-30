/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId
import kotlinx.coroutines.flow.filterIsInstance
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentSetupButtonTest {

    @Test
    fun `the setup button runs the agent's setup command in this window`() = runComposeUiTest {
        val runCodes = CopyOnWriteArrayList<RunCodeEvent>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                LaunchedEffect(Unit) {
                    EventBus.internalEvents.filterIsInstance<RunCodeEvent>().collect { runCodes += it }
                }
                CompositionLocalProvider(LocalAskimoWindowId provides AskimoWindowId.Agent("agent-3")) {
                    agentSetupIconButton(GooseLike)
                }
            }
        }
        waitForIdle()

        onNodeWithContentDescription(LocalizationManager.getString("agents.setup.action", "Goose")).performClick()
        waitUntil(timeoutMillis = 5_000) { runCodes.isNotEmpty() }

        val run = runCodes.single()
        assertEquals("goose configure", run.code)
        assertEquals(true, run.canExecute)
        assertEquals("agent-3", run.windowId)
        assertEquals(LocalizationManager.getString("agents.setup.terminal.title", "Goose"), run.terminalTitle)
    }

    private object GooseLike : ExternalAgent {
        override val kind = AgentKind.GOOSE
        override val name = "Goose"
        override val installUrl = ""
        override val configurationCommand = "goose configure"

        override fun isBinaryAvailable() = true

        override fun run(
            systemPrompt: String,
            userInput: String,
            workDir: File?,
            resumeSessionId: String?,
            onToken: (String) -> Unit,
            onToolCall: (AgentToolCall) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
            options: AgentRunOptions,
            onModeChanged: (AgentMode, String?) -> Unit,
        ): Result<String> = Result.success("")
    }
}
