/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import io.askimo.ui.agent.git.model.AgentEditorChangesRequest
import io.askimo.ui.agent.git.model.AgentGitChangesOutcome
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Wait this long for the diff of a just-opened file; Git status and the `HEAD` version load first. */
private const val CHANGES_REQUEST_TIMEOUT_MILLIS = 5_000L

/**
 * Handles [request] for the active file: calls [onOpen] once its diff is ready, and reports the
 * request handled then, when there is nothing to show, or after a timeout. The file stays open either way.
 */
@Composable
internal fun agentEditorChangesRequestEffect(
    request: AgentEditorChangesRequest,
    outcome: AgentGitChangesOutcome,
    onOpen: () -> Unit,
    onHandled: (Long) -> Unit,
) {
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnHandled by rememberUpdatedState(onHandled)
    LaunchedEffect(request.id) {
        delay(CHANGES_REQUEST_TIMEOUT_MILLIS.milliseconds)
        currentOnHandled(request.id)
    }
    LaunchedEffect(request.id, outcome) {
        when (outcome) {
            AgentGitChangesOutcome.OPEN -> {
                currentOnOpen()
                currentOnHandled(request.id)
            }

            AgentGitChangesOutcome.NONE -> currentOnHandled(request.id)

            AgentGitChangesOutcome.WAIT -> Unit
        }
    }
}
