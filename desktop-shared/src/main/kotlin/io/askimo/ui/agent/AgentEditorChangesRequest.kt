/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Wait this long for the diff of a just-opened file; Git status and the `HEAD` version load first. */
private const val CHANGES_REQUEST_TIMEOUT_MILLIS = 5_000L

/** Asks the editor to show the Git Changes view of the file at [path] once it is the active tab. */
internal data class AgentEditorChangesRequest(
    val id: Long,
    val path: String,
)

internal enum class AgentGitChangesOutcome {
    /** The diff may still turn up: the file or its Git status is loading, or the diff is for older text. */
    WAIT,

    /** The diff of the current text is ready and not empty. */
    OPEN,

    /** There is nothing to compare with `HEAD`: a new file, no repository, or a file too large or binary. */
    NONE,
}

/**
 * Whether the Changes view can open for a document with [text]. [AgentGitFileDiff.NoChanges] waits
 * too: it is also what a file shows before its Git status is known, as for a tab just opened.
 */
internal fun agentGitChangesOutcome(diff: AgentGitFileDiff, isLoaded: Boolean, text: String): AgentGitChangesOutcome = when {
    !isLoaded -> AgentGitChangesOutcome.WAIT

    diff is AgentGitFileDiff.Ready -> when {
        diff.current != text -> AgentGitChangesOutcome.WAIT
        diff.result.patch.isEmpty() -> AgentGitChangesOutcome.NONE
        else -> AgentGitChangesOutcome.OPEN
    }

    diff is AgentGitFileDiff.Loading || diff is AgentGitFileDiff.NoChanges -> AgentGitChangesOutcome.WAIT

    else -> AgentGitChangesOutcome.NONE
}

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
