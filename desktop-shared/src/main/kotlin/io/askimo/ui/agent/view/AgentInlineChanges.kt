/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.ui.agent.run.model.AgentInlineDiff
import io.askimo.ui.agent.run.state.AgentChangeReview
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/** Typing pauses this long before the agent's change is diffed again against the editor's text. */
private val INLINE_DIFF_DELAY = 250.milliseconds

/**
 * The agent's change to [file] while it is in [review], against the editor's [text] (unsaved edits included), or
 * `null` when the file is not in the review or not loaded yet. Follows the review and the text as they change.
 */
@Composable
internal fun rememberAgentInlineDiff(review: AgentChangeReview, file: File, text: String, isLoaded: Boolean): AgentInlineDiff? {
    val state by review.state.collectAsState()
    val path = remember(file) { review.pathOf(file) }
    val entry = path?.let(state::entry)
    var diff by remember(path) { mutableStateOf<AgentInlineDiff?>(null) }
    LaunchedEffect(entry, text, isLoaded) {
        if (entry != null && isLoaded) {
            if (diff != null) delay(INLINE_DIFF_DELAY)
            diff = review.inlineDiff(entry.path, text)
        } else {
            diff = null
        }
    }
    return diff
}

/**
 * What the editor may do with the parts of an agent's change it shows: [onKeep] one, or undo one in the text and then
 * call [onUndone]. [canUndo] is false while the agent runs.
 */
internal class AgentHunkActions(
    val hunks: List<LineHunk>,
    val canUndo: Boolean,
    val onKeep: (LineHunk) -> Unit,
    val onUndone: () -> Unit,
)

/**
 * Keep and Undo for the parts of [file]'s agent change shown in the editor. After an Undo, once the editor has saved
 * the file ([isSaved]), the review catches up with it: the file leaves the review when it is back as it was.
 */
@Composable
internal fun rememberAgentHunkActions(
    review: AgentChangeReview,
    file: File,
    hunks: List<LineHunk>,
    text: String,
    isSaved: Boolean,
): AgentHunkActions? {
    val state by review.state.collectAsState()
    val path = remember(file) { review.pathOf(file) } ?: return null
    val scope = rememberCoroutineScope()
    val currentText by rememberUpdatedState(text)
    var isSettlePending by remember(path) { mutableStateOf(false) }
    LaunchedEffect(isSettlePending, isSaved) {
        if (isSettlePending && isSaved) {
            isSettlePending = false
            review.settle(path)
        }
    }
    return AgentHunkActions(
        hunks = hunks,
        canUndo = !state.isTurnRunning,
        onKeep = { hunk -> scope.launch { review.keepHunk(path, hunk, currentText) } },
        onUndone = { isSettlePending = true },
    )
}
