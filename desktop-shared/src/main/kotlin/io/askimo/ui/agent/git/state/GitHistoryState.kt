/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.config.AppConfig
import io.askimo.core.config.GitDiffConfig
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.model.GitCommitRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import java.nio.file.Path

/** Where the History list is. `Paused` covers both Stop and the page limit; Load more continues from the cursor. */
internal enum class GitHistoryStatus { IDLE, SEARCHING, PAUSED, COMPLETE, TIMED_OUT, NOT_TRACKED, UNAVAILABLE }

/**
 * The History view's list, selection and patch for one file. Plain class with Compose state, kept by
 * the Git dialog above its view switch, so switching to Changes and back keeps the list and the
 * running stream. Streams and patch loads run in [scope]; when the dialog closes, the scope is
 * cancelled, which stops git.
 */
@Stable
internal class GitHistoryState(
    private val vcs: WorkspaceVcsStatusProvider,
    private val file: Path,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val pageSize: Int = WorkspaceVcsStatusProvider.DEFAULT_HISTORY_LIMIT,
    private val limits: () -> GitDiffConfig = { AppConfig.gitDiff },
) {
    var commits by mutableStateOf<List<VcsCommit>>(emptyList())
        private set
    var status by mutableStateOf(GitHistoryStatus.IDLE)
        private set

    /** Where Load more or Retry continues; null when no older commit exists. */
    var cursor by mutableStateOf<VcsHistoryCursor?>(null)
        private set
    var isShallow by mutableStateOf(false)
        private set
    var selected by mutableStateOf<VcsCommit?>(null)
        private set

    /** The selected commit's patch; null while it loads. */
    var patch by mutableStateOf<VcsCommitPatch?>(null)
        private set

    /** A commit opened from a blame click while its details load. Selected, so the list does not auto-select. */
    var opening by mutableStateOf<GitCommitRef?>(null)
        private set

    /** True when the details of [opening] could not be loaded. */
    var hasOpenFailed by mutableStateOf(false)
        private set

    /** The selected commit's id, including one still [opening]. The list highlights it when it arrives. */
    val selectedId: String? get() = selected?.id ?: opening?.commitId

    private var head: String? = null
    private var listJob: Job? = null
    private var patchJob: Job? = null
    private var commitJob: Job? = null
    private var lastPatchRequest: PatchRequest? = null
    private var generation = 0
    private val patches = object : LinkedHashMap<String, VcsCommitPatch.Text>(PATCH_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VcsCommitPatch.Text>) = size > PATCH_CACHE_SIZE
    }

    /**
     * Called with the repository's current `HEAD`: starts the first load, and reloads when `HEAD` moves
     * (a new commit or checkout). The selection stays, and is highlighted again when its commit arrives.
     */
    fun onHeadChanged(headOid: String?) {
        val previous = head
        head = headOid
        val wasMoved = headOid != null && headOid != previous &&
            (previous != null || status == GitHistoryStatus.NOT_TRACKED || status == GitHistoryStatus.UNAVAILABLE)
        if (status == GitHistoryStatus.IDLE || wasMoved) refresh()
    }

    fun refresh() = load(from = null)

    /** Stops the running stream. The commits found so far stay, and Load more continues after them. */
    fun stop() {
        if (status != GitHistoryStatus.SEARCHING) return
        generation++
        listJob?.cancel()
        status = if (cursor != null) GitHistoryStatus.PAUSED else GitHistoryStatus.COMPLETE
    }

    /** Load more after Stop or the page limit, and Retry after a timeout or failure. */
    fun loadMore() {
        val from = cursor
        if (from == null) refresh() else load(from)
    }

    private fun load(from: VcsHistoryCursor?) {
        val current = ++generation
        listJob?.cancel()
        if (from == null) {
            commits = emptyList()
            cursor = null
            isShallow = false
        }
        status = GitHistoryStatus.SEARCHING
        listJob = scope.launch {
            var hasEnded = false
            vcs.fileHistory(file, from, pageSize).takeWhile { current == generation }.collect { event ->
                when (event) {
                    is VcsHistoryEvent.Commits -> {
                        commits = commits + event.commits
                        cursor = event.cursor
                        if (selectedId == null) event.commits.firstOrNull()?.let(::select)
                    }

                    is VcsHistoryEvent.End -> {
                        hasEnded = true
                        cursor = event.cursor
                        isShallow = isShallow || event.isShallow
                        status = event.reason.toStatus(hasCommits = commits.isNotEmpty())
                    }
                }
            }
            if (!hasEnded && current == generation) {
                status = if (cursor != null) GitHistoryStatus.PAUSED else GitHistoryStatus.COMPLETE
            }
        }
    }

    fun select(commit: VcsCommit) {
        commitJob?.cancel()
        val shouldKeepPatch = selectedId == commit.id && (patch is VcsCommitPatch.Text || patchJob?.isActive == true)
        opening = null
        hasOpenFailed = false
        selected = commit
        if (!shouldKeepPatch) loadPatch(PatchRequest.of(commit))
    }

    /**
     * Shows the commit a blame click points at without waiting for the list: its details and its
     * patch load in parallel, using the parent and paths from the blame line.
     */
    fun openCommit(ref: GitCommitRef) {
        commitJob?.cancel()
        selected = null
        opening = ref
        hasOpenFailed = false
        loadPatch(PatchRequest(ref.commitId, ref.previousCommitId, listOfNotNull(ref.previousPath, ref.path).distinct()))
        commitJob = scope.launch {
            val commit = vcs.commit(ref.repoRoot, ref.commitId, ref.path)
            if (opening == ref) {
                if (commit == null) {
                    hasOpenFailed = true
                } else {
                    // `commit` does not know the previous path; the blame line does.
                    selected = commit.copy(previousPath = ref.previousPath?.takeIf { it != ref.path })
                    opening = null
                }
            }
        }
    }

    /** Retry after the details of a blame-clicked commit failed to load. */
    fun retryOpen() {
        opening?.let(::openCommit)
    }

    /** Moves the selection [delta] rows up or down the list. */
    fun moveSelection(delta: Int) {
        if (commits.isEmpty()) return
        val index = commits.indexOfFirst { it.id == selectedId }
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, commits.lastIndex)
        if (next != index) select(commits[next])
    }

    fun retryPatch() {
        lastPatchRequest?.let(::loadPatch)
    }

    private fun loadPatch(request: PatchRequest) {
        patchJob?.cancel()
        lastPatchRequest = request
        patches[request.commitId]?.let { cachedPatch ->
            patch = cachedPatch
            return
        }
        patch = null
        patchJob = scope.launch {
            val result = vcs.commitPatch(
                repoRoot = repoRoot,
                commitId = request.commitId,
                parentId = request.parentId,
                paths = request.paths,
                limits = limits(),
            )
            if (result is VcsCommitPatch.Text) patches[request.commitId] = result
            if (selectedId == request.commitId) patch = result
        }
    }

    /** One commit's file-scoped patch: against its first parent from the list, or the blame line's parent. */
    private data class PatchRequest(val commitId: String, val parentId: String?, val paths: List<String>) {
        companion object {
            fun of(commit: VcsCommit) = PatchRequest(commit.id, commit.parentIds.firstOrNull(), listOfNotNull(commit.previousPath, commit.path).distinct())
        }
    }

    private fun VcsHistoryEnd.toStatus(hasCommits: Boolean): GitHistoryStatus = when (this) {
        VcsHistoryEnd.COMPLETE -> GitHistoryStatus.COMPLETE
        VcsHistoryEnd.LIMIT -> GitHistoryStatus.PAUSED
        VcsHistoryEnd.IDLE_TIMEOUT -> GitHistoryStatus.TIMED_OUT
        VcsHistoryEnd.NOT_TRACKED -> if (hasCommits) GitHistoryStatus.COMPLETE else GitHistoryStatus.NOT_TRACKED
        VcsHistoryEnd.UNAVAILABLE -> GitHistoryStatus.UNAVAILABLE
    }

    private companion object {
        const val PATCH_CACHE_SIZE = 20
    }
}
