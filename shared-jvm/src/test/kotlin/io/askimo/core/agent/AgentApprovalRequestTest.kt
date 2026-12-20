/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class AgentApprovalRequestTest {

    @Test
    fun `resolves one advertised action only once`() {
        val selected = mutableListOf<String>()
        val request = AgentApprovalRequest(
            requestId = "request-1",
            agentName = "Test agent",
            toolName = "shell",
            detail = "git push",
            actions = listOf(
                AgentApprovalAction("grant", "approval.allow", AgentApprovalEffect.ALLOW),
                AgentApprovalAction("reject", "approval.deny", AgentApprovalEffect.DENY),
                AgentApprovalAction("inspect", "approval.inspect", AgentApprovalEffect.OTHER),
            ),
            onResolve = selected::add,
        )

        assertFalse(request.resolve("unknown"))
        assertTrue(request.resolve("inspect"))
        assertFalse(request.resolve("grant"))
        assertEquals(listOf("inspect"), selected)
        assertTrue(request.isResolved)
    }

    @Test
    fun `requires a deny action for fail-safe resolution`() {
        val error = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            AgentApprovalRequest(
                requestId = "request-1",
                agentName = "Test agent",
                toolName = "shell",
                detail = null,
                actions = listOf(AgentApprovalAction("grant", "approval.allow", AgentApprovalEffect.ALLOW)),
                onResolve = {},
            )
        }

        assertTrue(error.message.orEmpty().contains("deny action"))
    }

    @Test
    fun `non Copilot agents can publish generic actions through runTracked`() {
        var selectedAction: String? = null
        val result = FakeExternalAgent().runTracked(
            systemPrompt = "",
            userInput = "goal",
            onApprovalRequest = { request ->
                assertEquals("Fake CLI", request.agentName)
                assertEquals("shell", request.toolName)
                selectedAction = request.actions.first { it.effect == AgentApprovalEffect.ALLOW }.id
                request.resolve(checkNotNull(selectedAction))
            },
        )

        assertTrue(result.isSuccess)
        assertEquals("allow-native-choice", selectedAction)
    }

    private class FakeExternalAgent : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Fake CLI"
        override val installUrl = "https://example.test"
        override val supportedModes = AgentMode.entries.toSet()

        override fun isBinaryAvailable(): Boolean = true

        override fun run(
            systemPrompt: String,
            userInput: String,
            workDir: File?,
            resumeSessionId: String?,
            onToken: (String) -> Unit,
            onToolCall: (toolName: String, detail: String?) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
            options: AgentRunOptions,
            onModeChanged: (AgentMode, String?) -> Unit,
        ): Result<String> {
            onApprovalRequest?.invoke(
                AgentApprovalRequest(
                    requestId = "fake-request",
                    agentName = name,
                    toolName = "shell",
                    detail = "run a harmless command",
                    actions = listOf(
                        AgentApprovalAction("allow-native-choice", "test.allow", AgentApprovalEffect.ALLOW),
                        AgentApprovalAction("deny-native-choice", "test.deny", AgentApprovalEffect.DENY),
                    ),
                    onResolve = {},
                ),
            )
            return Result.success("completed")
        }
    }
}
