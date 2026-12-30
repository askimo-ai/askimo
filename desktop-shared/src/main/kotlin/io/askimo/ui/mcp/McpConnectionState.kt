/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.ui.common.components.DialogState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val CONNECT_FAILURE_MESSAGE = "Failed to connect to MCP server. Check your configuration."

/** The two buttons that connect to the server, with the message shown if they fail unexpectedly. */
internal enum class McpDialogAction(val unexpectedFailureMessage: String) {
    TEST("Connection test failed"),
    SAVE("Failed to save MCP instance"),
}

private class ConnectedServer(val serverId: String, val tools: List<ToolSpecification>)

/**
 * Connection test state of the MCP instance dialog: which action is in flight, how the last test
 * ended and which tools the server offered.
 */
internal class McpConnectionState(private val gateway: McpConnectionGateway) {
    /** The action in flight, so only its button shows a busy state while the other stays idle. */
    var activeAction by mutableStateOf<McpDialogAction?>(null)
        private set

    /** `null` until a test finished. */
    var isTestSuccessful by mutableStateOf<Boolean?>(null)
        private set

    var availableTools by mutableStateOf<List<ToolSpecification>>(emptyList())
        private set

    val isTesting: Boolean get() = activeAction != null

    /**
     * Clears the previous outcome and error, then tests the connection built from [form] in the
     * background. The state is reset before this returns, so the buttons are disabled at once.
     *
     * A new instance is tested under a fresh `global-` id whose stored definition is removed again;
     * an existing one keeps [existingServerId]. [onConnected] runs with the server id once the test
     * succeeded and a failure in it is reported like a failed test.
     */
    fun start(
        scope: CoroutineScope,
        action: McpDialogAction,
        dialogState: DialogState,
        form: McpInstanceFormState,
        existingServerId: String?,
        onConnected: (serverId: String) -> Unit,
    ) {
        dialogState.clearError()
        isTestSuccessful = null
        availableTools = emptyList()
        activeAction = action
        scope.launch {
            try {
                testConnection(form, existingServerId)
                    .onSuccess { connected ->
                        availableTools = connected.tools
                        isTestSuccessful = true
                        onConnected(connected.serverId)
                    }
                    .onFailure { markFailed(dialogState, it, CONNECT_FAILURE_MESSAGE) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                markFailed(dialogState, e, action.unexpectedFailureMessage)
            } finally {
                activeAction = null
            }
        }
    }

    private fun markFailed(dialogState: DialogState, error: Throwable, fallbackMessage: String) {
        isTestSuccessful = false
        availableTools = emptyList()
        dialogState.setError(error, fallbackMessage)
    }

    private suspend fun testConnection(form: McpInstanceFormState, existingServerId: String?): Result<ConnectedServer> = withContext(Dispatchers.IO) {
        try {
            val serverId = existingServerId ?: "global-${UUID.randomUUID()}"
            gateway.listTools(
                serverId = serverId,
                serverDef = form.buildServerDefinition(serverId),
                instanceName = form.instanceName,
                isTemporary = existingServerId == null,
            ).map { ConnectedServer(serverId, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
