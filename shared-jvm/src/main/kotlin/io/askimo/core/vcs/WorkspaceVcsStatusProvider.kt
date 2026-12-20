/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path

/** Version-control state of a single file, collapsed to what the file tree needs to show. */
enum class VcsFileStatus {
    MODIFIED,
    ADDED,
    DELETED,
    RENAMED,
    UNTRACKED,
    CONFLICTED,
}

/** A repository discovered in the workspace, keyed by its root as seen in the file tree. */
data class VcsRepoInfo(
    val root: Path,
    val branch: String?,
    val ahead: Int = 0,
    val behind: Int = 0,
    /** Commit id of `HEAD`; null before the first commit. */
    val headOid: String? = null,
)

/** The committed (`HEAD`) version of a file, used to show line changes in the editor. */
sealed interface VcsBaseline {
    data class Text(val content: String, val commitId: String?) : VcsBaseline

    /** The file is not in `HEAD` (untracked or newly added). */
    data object NotTracked : VcsBaseline

    data object TooLarge : VcsBaseline

    data object Binary : VcsBaseline

    /** No Git repository, feature disabled, git missing, or git failed. */
    data object Unavailable : VcsBaseline
}

/**
 * Immutable view of everything known so far. Paths are absolute and normalized, in the same
 * form the file tree uses, so lookups are plain map reads on the UI thread.
 */
data class VcsStatusSnapshot(
    val files: Map<Path, VcsFileStatus> = emptyMap(),
    val untrackedFolders: Set<Path> = emptySet(),
    val dirtyFolders: Set<Path> = emptySet(),
    val repos: Map<Path, VcsRepoInfo> = emptyMap(),
) {
    /** Status of [path], including files that live inside an untracked folder. */
    fun statusOf(path: Path): VcsFileStatus? {
        files[path]?.let { return it }
        if (untrackedFolders.isEmpty()) return null
        var current: Path? = path
        while (current != null) {
            if (current in untrackedFolders) return VcsFileStatus.UNTRACKED
            current = current.parent
        }
        return null
    }

    /** True when [folder] contains at least one changed or untracked entry. */
    fun isDirtyFolder(folder: Path): Boolean = folder in dirtyFolders || statusOf(folder) == VcsFileStatus.UNTRACKED

    companion object {
        val EMPTY = VcsStatusSnapshot()
    }
}

/** Git blame metadata for a single logical line (line numbers are one-based). */
data class VcsBlameLine(
    val lineNumber: Int,
    val commitId: String?,
    val author: String,
    val authorTime: Long,
    val summary: String,
    val uncommitted: Boolean,
)

/** Result of annotating the current editor contents with Git blame. */
sealed interface VcsBlame {
    data class Lines(val repoRoot: Path, val lines: List<VcsBlameLine>) : VcsBlame

    data object NotTracked : VcsBlame

    data object TooLarge : VcsBlame

    data object Unavailable : VcsBlame
}

/**
 * Supplies version-control status for one workspace. The file tree only talks to this
 * interface, so the whole feature can be swapped for [NoOpWorkspaceVcsStatusProvider]
 * (see [WorkspaceVcsStatus.create]) without touching the UI.
 *
 * All methods are cheap and non-blocking; the actual work runs in the background, in
 * priority order: open files, then visible files, then visible folders. Nothing runs on
 * a timer — callers report what is visible and what changed.
 */
interface WorkspaceVcsStatusProvider : AutoCloseable {
    val snapshot: StateFlow<VcsStatusSnapshot>

    /** Rows currently on screen. Work for rows that scrolled away is dropped. */
    fun setVisible(files: Collection<Path>, folders: Collection<Path>)

    /** Files open in editor tabs; [active] is checked first. */
    fun setOpenFiles(paths: Collection<Path>, active: Path?)

    /** Paths reported by the file watcher. Only visible or open ones are re-checked right away. */
    fun markStale(paths: Collection<Path>)

    /** Marks everything visible as out of date (window focus, agent run finished). */
    fun invalidateVisible()

    /**
     * Loads the `HEAD` version of [file] on a low-priority background thread. Results larger
     * than [maxBytes] are not read into memory. Safe to cancel.
     */
    suspend fun baselineContent(file: Path, maxBytes: Int): VcsBaseline

    /** Blames the supplied live editor contents. Results larger than [maxBytes] are rejected. */
    suspend fun blame(file: Path, contents: String, maxBytes: Int): VcsBlame

    override fun close()
}

/** Used when the feature is disabled: no processes, no watches, always empty. */
object NoOpWorkspaceVcsStatusProvider : WorkspaceVcsStatusProvider {
    private val empty = MutableStateFlow(VcsStatusSnapshot.EMPTY).asStateFlow()

    override val snapshot: StateFlow<VcsStatusSnapshot> = empty

    override fun setVisible(files: Collection<Path>, folders: Collection<Path>) = Unit

    override fun setOpenFiles(paths: Collection<Path>, active: Path?) = Unit

    override fun markStale(paths: Collection<Path>) = Unit

    override fun invalidateVisible() = Unit

    override suspend fun baselineContent(file: Path, maxBytes: Int): VcsBaseline = VcsBaseline.Unavailable

    override suspend fun blame(file: Path, contents: String, maxBytes: Int): VcsBlame = VcsBlame.Unavailable

    override fun close() = Unit
}
