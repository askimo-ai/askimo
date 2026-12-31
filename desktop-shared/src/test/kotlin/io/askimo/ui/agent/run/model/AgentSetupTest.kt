/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentAuthenticationRequiredException
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ClaudeAgent
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.user.AgentFailureOperation
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentSetupTest {

    private val goose = SetupAgent("goose", command = "goose configure", hint = "Run goose configure")
    private val manual = SetupAgent("manual", command = null, hint = "Sign in manually")

    @Test
    fun `a failure that is not about signing in still offers the setup command`() {
        val event = agentFailureEvent(
            agent = goose,
            operation = AgentFailureOperation.RUN,
            error = IllegalStateException("Please check your account with your provider to add more credits"),
            workspaceId = "w1",
        )

        assertFalse(event.isAuthenticationRequired)
        assertEquals("goose configure", event.configurationCommand)
        assertNull(event.configurationHint)
        assertEquals("w1", event.workspaceId)
    }

    @Test
    fun `a sign-in failure offers the setup command and its hint`() {
        val event = agentFailureEvent(goose, AgentFailureOperation.SLASH_DISCOVERY, AgentAuthenticationRequiredException("auth"), "w1")

        assertTrue(event.isAuthenticationRequired)
        assertEquals("goose configure", event.configurationCommand)
        assertEquals("Run goose configure", event.configurationHint)
    }

    @Test
    fun `Claude Code offers terminal sign-in when credentials are missing`() {
        val agent = ClaudeAgent()
        val error = IllegalStateException("Not logged in · Please run /login")
        val event = agentFailureEvent(agent, AgentFailureOperation.RUN, error, "w1")

        assertTrue(event.isAuthenticationRequired)
        val run = assertIs<RunCodeEvent>(event.toastContent.action?.event)
        assertEquals("claude", run.setupAgentId)
        assertEquals("claude auth login", run.code)
        assertTrue(run.canExecute)
        assertTrue(event.getDetails().contains("claude auth login"))
    }

    @Test
    fun `an agent without a setup command offers no setup even when sign-in is needed`() {
        val event = agentFailureEvent(manual, AgentFailureOperation.RUN, AgentAuthenticationRequiredException("auth"), "w1")

        assertNull(event.configurationCommand)
        assertEquals("Sign in manually", event.configurationHint)
    }

    @Test
    fun `an agent that turns setup off offers no setup even with a command`() {
        val disabled = SetupAgent("goose", command = "goose configure", setupSupported = false)

        assertNull(disabled.setupCommand)
        assertNull(agentFailureEvent(disabled, AgentFailureOperation.RUN, IllegalStateException("boom"), null).configurationCommand)
    }

    @Test
    fun `the setup button offers the selected agent once it is installed and supports setup`() {
        assertEquals(goose, selectedAgentSetup(goose, AgentReadiness.READY))
        assertEquals(goose, selectedAgentSetup(goose, AgentReadiness.NEEDS_SETUP))
        assertNull(selectedAgentSetup(goose, AgentReadiness.NOT_INSTALLED))
        assertNull(selectedAgentSetup(goose, null))
        assertNull(selectedAgentSetup(manual, AgentReadiness.READY))
        assertNull(selectedAgentSetup(null, AgentReadiness.READY))
    }

    @Test
    fun `setup is offered below the transcript only when the latest reply failed`() {
        val user = turn(isUser = true)
        val failed = turn(isFailed = true)

        assertEquals(goose, failedTurnSetupAgent(listOf(user, failed), goose))
        assertNull(failedTurnSetupAgent(listOf(failed, user), goose))
        assertNull(failedTurnSetupAgent(listOf(user, turn()), goose))
        assertNull(failedTurnSetupAgent(listOf(user, turn(isCancelled = true)), goose))
        assertNull(failedTurnSetupAgent(listOf(user, failed), manual))
        assertNull(failedTurnSetupAgent(listOf(user, failed), null))
        assertNull(failedTurnSetupAgent(emptyList(), goose))
    }

    private fun turn(isUser: Boolean = false, isFailed: Boolean = false, isCancelled: Boolean = false) = AgentTurnMessageDTO(
        id = "m",
        content = "text",
        isUser = isUser,
        timestamp = null,
        isFailed = isFailed,
        isCancelled = isCancelled,
    )

    private class SetupAgent(
        override val id: String,
        command: String?,
        hint: String = "",
        private val setupSupported: Boolean? = null,
    ) : ExternalAgent {
        override val kind = AgentKind.GOOSE
        override val name = id
        override val installUrl = ""
        override val configurationCommand: String? = command
        override val configurationHint: String = hint
        override val isSetupSupported: Boolean get() = setupSupported ?: super.isSetupSupported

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
