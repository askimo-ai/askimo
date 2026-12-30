/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs

import io.askimo.core.config.GitDiffConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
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

    /** The deepest repository in this snapshot that contains [path], an absolute and normalized path, or null. */
    fun repoContaining(path: Path): VcsRepoInfo? = repos.values
        .filter { path.startsWith(it.root) }
        .maxByOrNull { it.root.nameCount }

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
    val isUncommitted: Boolean,
    /** The file's path in [commitId], relative to the repository root. */
    val path: String? = null,
    /** The commit the line came from before [commitId]; null for a root or shallow-boundary commit. */
    val previousCommitId: String? = null,
    /** The file's path in [previousCommitId]; differs from [path] when [commitId] renamed the file. */
    val previousPath: String? = null,
)

/** Result of annotating the current editor contents with Git blame. */
sealed interface VcsBlame {
    data class Lines(val repoRoot: Path, val lines: List<VcsBlameLine>) : VcsBlame

    data object NotTracked : VcsBlame

    data object TooLarge : VcsBlame

    data object Unavailable : VcsBlame
}

/** One commit in a file's history. Paths are repository-relative with `/` separators. */
data class VcsCommit(
    val id: String,
    val parentIds: List<String>,
    val author: String,
    val authorEmail: String,
    /** Seconds since the epoch. */
    val authorTime: Long,
    val subject: String,
    val body: String,
    /** The file's path in this commit. */
    val path: String,
    /** Set when this commit renamed or copied the file from another path. */
    val previousPath: String? = null,
)

/**
 * Where a history walk continues. Plain data, so Load more and Retry can resume in a new stream.
 *
 * The walk lists one path at a time (a segment) and follows renames itself; see
 * `GitWorkspaceStatusProvider.fileHistory`.
 */
data class VcsHistoryCursor(
    val repoRoot: Path,
    /** The walk is pinned to this commit, so a moving `HEAD` cannot shift the list. */
    val headOid: String,
    /**
     * The commit that renamed [path] to the newer name, or null in the first segment. Every segment walks from
     * [headOid]; this commit and the later commits that touched [path] are left out.
     */
    val renamedIn: String?,
    /** The file's path in this segment. */
    val path: String,
    /** Git records of this segment already read, including left-out ones, so `--skip` resumes at the right place. */
    val skip: Int,
    /** Renames followed so far. */
    val hops: Int,
)

sealed interface VcsHistoryEvent {
    /** A batch of commits. [cursor] continues after the last one; null when no older commit exists. */
    data class Commits(val commits: List<VcsCommit>, val cursor: VcsHistoryCursor?) : VcsHistoryEvent

    /** The last event of a stream. [cursor] is where Load more or Retry continues; null when [reason] is final. */
    data class End(val reason: VcsHistoryEnd, val cursor: VcsHistoryCursor?, val isShallow: Boolean = false) : VcsHistoryEvent
}

enum class VcsHistoryEnd {
    COMPLETE,

    /** The requested number of commits arrived; more may follow from the cursor. */
    LIMIT,

    /** Git sent nothing for a while; Retry continues from the cursor. */
    IDLE_TIMEOUT,

    NOT_TRACKED,

    /** No repository, git missing, or git failed. */
    UNAVAILABLE,
}

/** One commit's change to a file, as a unified patch. */
sealed interface VcsCommitPatch {
    /** [added] and [removed] are the full change's totals, set only when the patch was [isTruncated]. */
    data class Text(
        val patch: String,
        val isTruncated: Boolean = false,
        val added: Int? = null,
        val removed: Int? = null,
    ) : VcsCommitPatch

    data object TimedOut : VcsCommitPatch

    data object Unavailable : VcsCommitPatch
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

    /**
     * Commits that changed [file], newest first, following renames and copies. Cold flow: commits arrive in batches
     * while git runs, and cancelling the collector stops git. Starts at [from], or at `HEAD` when null, and ends
     * with [VcsHistoryEvent.End] after [limit] commits at most.
     */
    fun fileHistory(file: Path, from: VcsHistoryCursor? = null, limit: Int = DEFAULT_HISTORY_LIMIT): Flow<VcsHistoryEvent>

    /** One commit's details, without its changed paths; [path] is copied into the result. */
    suspend fun commit(repoRoot: Path, commitId: String, path: String): VcsCommit?

    /**
     * The change [commitId] made to [paths] (repository-relative), compared with [parentId], or with nothing for a
     * root commit. Output over [limits] is cut (see [VcsCommitPatch.Text]).
     */
    suspend fun commitPatch(
        repoRoot: Path,
        commitId: String,
        parentId: String?,
        paths: List<String>,
        limits: GitDiffConfig,
    ): VcsCommitPatch

    /** Repository-level reads for the Repository dialog. */
    val repository: WorkspaceVcsRepository get() = NoOpWorkspaceVcsRepository

    /** Re-checks the status of [repoRoot], e.g. after a Git action changed it. */
    fun markRepoStale(repoRoot: Path) = Unit

    override fun close()

    companion object {
        const val DEFAULT_HISTORY_LIMIT = 100
    }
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

    override fun fileHistory(file: Path, from: VcsHistoryCursor?, limit: Int): Flow<VcsHistoryEvent> = flowOf(VcsHistoryEvent.End(VcsHistoryEnd.UNAVAILABLE, null))

    override suspend fun commit(repoRoot: Path, commitId: String, path: String): VcsCommit? = null

    override suspend fun commitPatch(
        repoRoot: Path,
        commitId: String,
        parentId: String?,
        paths: List<String>,
        limits: GitDiffConfig,
    ): VcsCommitPatch = VcsCommitPatch.Unavailable

    override fun close() = Unit
}
