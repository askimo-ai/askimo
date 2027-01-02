/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.changes.domain.AgentFileChange
import io.askimo.core.agent.changes.domain.AgentFileChangeKind
import io.askimo.core.agent.changes.domain.UntrackedArea
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.core.vcs.diff.UnifiedLineDiff
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

enum class AgentChangeStatus {
    /** Waiting for the user to accept or deny it. */
    PENDING,

    /** Accepted by Autopilot; can be undone until the next turn starts. */
    AUTO_ACCEPTED,
}

/**
 * A file the agent changed, in the review.
 *
 * @property change What changed, with the content from before the agent's first change to it.
 * @property status Whether the user still has to decide, or Autopilot accepted it.
 * @property isUnexpected The change came from a turn whose mode doesn't allow changes (Ask or Plan).
 * @property keptHunks Parts of the change the user kept in the editor; they are no longer shown there.
 */
data class AgentChangeEntry(
    val change: AgentFileChange,
    val status: AgentChangeStatus,
    val isUnexpected: Boolean = false,
    val keptHunks: Set<AgentHunkKey> = emptySet(),
) {
    val path: String get() = change.path
    val kind: AgentFileChangeKind get() = change.kind
}

/** One part of an agent's change by content, so it is still recognized when lines above it move. */
data class AgentHunkKey(val removedLines: List<String>, val addedLines: List<String>) {
    companion object {
        /** The key of [hunk], a part of the change that turned a file into [text]. */
        fun of(hunk: LineHunk, text: String): AgentHunkKey {
            val lines = text.split('\n')
            val added = (hunk.change.startLine until hunk.change.endLine).map { lines.getOrElse(it) { "" }.removeSuffix("\r") }
            return AgentHunkKey(hunk.removedLines, added)
        }
    }
}

/** Why the last Accept, Deny or Undo did not go through. */
sealed interface AgentChangeProblem {
    val path: String

    /** The file's open editor has unsaved edits. */
    data class UnsavedEdits(override val path: String) : AgentChangeProblem

    /** The file changed after the review recorded it; denying again overwrites it. */
    data class ChangedSinceReview(override val path: String) : AgentChangeProblem

    data class RestoreFailed(override val path: String, val message: String) : AgentChangeProblem
}

/**
 * The files agents changed in a workspace that the user has not accepted or denied yet.
 *
 * @property entries The changed files, sorted by path.
 * @property untrackedAreas Parts of the workspace the last turn's changes could not be tracked in.
 * @property isTrackingUnavailable The last turn ran without a baseline, so none of its changes are listed.
 * @property isTurnRunning An agent turn is running in the workspace.
 * @property busyPaths Files being restored.
 * @property denyAfterTurn Files to put back as soon as the running turn ends (Stop & deny on a row).
 * @property isDenyAllAfterTurn Every listed file is put back as soon as the running turn ends (Stop & deny all).
 * @property problem Why the last Accept, Deny or Undo did not go through.
 */
data class AgentChangeReviewState(
    val entries: List<AgentChangeEntry> = emptyList(),
    val untrackedAreas: List<UntrackedArea> = emptyList(),
    val isTrackingUnavailable: Boolean = false,
    val isTurnRunning: Boolean = false,
    val busyPaths: Set<String> = emptySet(),
    val denyAfterTurn: Set<String> = emptySet(),
    val isDenyAllAfterTurn: Boolean = false,
    val problem: AgentChangeProblem? = null,
) {
    val pendingCount: Int get() = entries.count { it.status == AgentChangeStatus.PENDING }

    /** Deny is blocked while the agent may still write the same file. */
    val canDeny: Boolean get() = !isTurnRunning

    /** [path] is being put back now or once the running turn ends. */
    fun isDenying(path: String): Boolean = path in busyPaths || path in denyAfterTurn || isDenyAllAfterTurn

    fun entry(path: String): AgentChangeEntry? = entries.firstOrNull { it.path == path }
}

/** The diff of one reviewed file, from its content before the agent changed it to its content now. */
sealed interface AgentChangeDiff {
    data class Ready(val diff: UnifiedLineDiff) : AgentChangeDiff

    data object NoChanges : AgentChangeDiff

    data object Binary : AgentChangeDiff

    data object TooLarge : AgentChangeDiff

    /** The file is no longer in the review, or its earlier content can't be read. */
    data object Unavailable : AgentChangeDiff
}

/** The agent's change to one reviewed file as line hunks, for the editor's markers and the change counts. */
sealed interface AgentInlineDiff {
    data class Ready(val hunks: List<LineHunk>) : AgentInlineDiff {
        val added: Int get() = hunks.sumOf { it.addedCount }
        val removed: Int get() = hunks.sumOf { it.removedLines.size }
    }

    data object Binary : AgentInlineDiff

    /** Over the diff limits; the diff dialog shows such a change. */
    data object TooLarge : AgentInlineDiff

    /** The file is no longer in the review, or its earlier content can't be read. */
    data object Unavailable : AgentInlineDiff
}

/** [bytes] as text, or `null` when they are binary or not UTF-8. */
fun decodeAgentChangeText(bytes: ByteArray): String? {
    if (bytes.any { it == 0.toByte() }) return null
    return try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
}

/**
 * Adds a turn's [changes] to [existing]. A file already in the review keeps its oldest baseline and its
 * status, and takes the new content; [isBackToBaseline] drops it when the agent put it back as it was.
 * Files the user saved during the turn with the content they have now ([userFingerprints], by
 * workspace-relative path) are left out.
 */
suspend fun mergeAgentChanges(
    existing: List<AgentChangeEntry>,
    changes: List<AgentFileChange>,
    status: AgentChangeStatus,
    isUnexpected: Boolean,
    userFingerprints: Map<String, String>,
    isBackToBaseline: suspend (AgentFileChange) -> Boolean,
): List<AgentChangeEntry> {
    val byPath = existing.associateByTo(LinkedHashMap()) { it.path }
    for (change in changes) {
        val previous = byPath[change.path]
        if (previous == null) {
            val isUserWrite = change.currentDigest != null && userFingerprints[change.path] == change.currentDigest
            if (!isUserWrite) byPath[change.path] = AgentChangeEntry(change, status, isUnexpected)
            continue
        }
        val merged = previous.change.copy(currentDigest = change.currentDigest)
        val isGone = merged.baseline == null && merged.currentDigest == null
        if (isGone || (merged.baseline != null && merged.currentDigest != null && isBackToBaseline(merged))) {
            byPath.remove(change.path)
        } else {
            byPath[change.path] = previous.copy(change = merged, isUnexpected = previous.isUnexpected || isUnexpected)
        }
    }
    return byPath.values.sortedBy { it.path }
}
