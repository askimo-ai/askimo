/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.changes.domain

/**
 * A file's content in a workspace snapshot.
 *
 * @property areaId The snapshot area that stores the content; [id] only means something there.
 * @property id     Content id inside the area (a git blob id, or a SHA-256 for copied files).
 * @property isExecutable Whether the file had an execute bit.
 * @property isSymlink Whether the file was a symbolic link; the content is then the link target.
 */
data class SnapshotFile(
    val areaId: String,
    val id: String,
    val isExecutable: Boolean = false,
    val isSymlink: Boolean = false,
)

enum class AgentFileChangeKind {
    ADDED,
    MODIFIED,
    DELETED,
}

/**
 * A file that differs between the start and the end of an agent turn.
 *
 * @property path          Workspace-relative path with `/` separators.
 * @property baseline      Content before the turn, or `null` when the file did not exist.
 * @property currentDigest Digest of the file at the end of the turn (see `FileDigests`), or `null` when it is gone.
 */
data class AgentFileChange(
    val path: String,
    val baseline: SnapshotFile?,
    val currentDigest: String?,
) {
    val kind: AgentFileChangeKind
        get() = when {
            baseline == null -> AgentFileChangeKind.ADDED
            currentDigest == null -> AgentFileChangeKind.DELETED
            else -> AgentFileChangeKind.MODIFIED
        }
}

enum class UntrackedReason {
    /** Over the file-count or size limits of a copied folder, or too many changes to list. */
    TOO_LARGE,

    /** The snapshot did not finish in time. */
    TIMEOUT,

    /** Git failed, or the folder could not be read. */
    FAILED,
}

/** A part of the workspace whose changes could not be tracked for a turn. [path] is workspace-relative; `""` is the whole workspace. */
data class UntrackedArea(val path: String, val reason: UntrackedReason)

data class ChangeTrackingResult(
    val changes: List<AgentFileChange>,
    val untrackedAreas: List<UntrackedArea>,
)

sealed interface RestoreResult {
    data object Restored : RestoreResult

    /** The file no longer has the content the review recorded; nothing was written. */
    data object ChangedSinceReview : RestoreResult

    data class Failed(val message: String) : RestoreResult
}
