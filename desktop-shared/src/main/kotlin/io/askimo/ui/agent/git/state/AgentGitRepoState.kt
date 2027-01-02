/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.AgentAttachmentPrompt
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.service.AgentWorkspaceFileIO
import io.askimo.core.config.AppConfig
import io.askimo.core.config.GitDiffConfig
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsDiffSide
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsLogEvent
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.VcsTag
import io.askimo.core.vcs.VcsWorktreeEntry
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.model.GIT_BRANCH_DIFF_MAX_COMMITS
import io.askimo.ui.agent.git.model.GitBranchDiffContext
import io.askimo.ui.agent.git.model.GitBranchDiffProblem
import io.askimo.ui.agent.git.model.GitChangeGroup
import io.askimo.ui.agent.git.model.GitChangeRow
import io.askimo.ui.agent.git.model.GitRepoCompareRange
import io.askimo.ui.agent.git.model.gitBranchDiffAttachment
import io.askimo.ui.agent.git.model.gitChangeRows
import io.askimo.ui.agent.git.model.untrackedFilePatch
import io.askimo.ui.common.preferences.ApplicationPreferences
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Repository dialog's summary, uncommitted count, branch, tag and stash lists for [repoRoot]. Plain class with
 * Compose state, like [GitHistoryState]. The summary and the count load in parallel, because counting
 * can take seconds in a large repository. Loads run in [scope]; when the dialog closes, the scope is
 * cancelled, which stops git.
 */
@Stable
internal class AgentGitRepoState(
    private val repository: WorkspaceVcsRepository,
    val repoRoot: Path,
    private val scope: CoroutineScope,
) {
    /** The last summary; null until the first load ends. A reload keeps it until the new one arrives. */
    var summary by mutableStateOf<VcsRepoResult<VcsRepoSummary>?>(null)
        private set

    /** Counts summary loads, so views reload after Refresh even when the new summary equals the old one. */
    var summaryVersion by mutableStateOf(0)
        private set
    var isSummaryLoading by mutableStateOf(false)
        private set

    /** The number of uncommitted paths; null while it loads. */
    var uncommitted by mutableStateOf<VcsRepoResult<Int>?>(null)
        private set

    /**
     * The branches for the base picker and the Branches column; null until one first needs them, and while they load.
     * Once asked for, they reload with each [refresh].
     */
    var branches by mutableStateOf<VcsRepoResult<List<VcsBranch>>?>(null)
        private set

    /** The tags for the Branches column, sorted by ref name; null until first load and while loading. */
    var tags by mutableStateOf<VcsRepoResult<List<VcsTag>>?>(null)
        private set

    /** The remote the tag actions use, loaded with [tags]; null without one, or when it could not be read. */
    var tagRemote by mutableStateOf<String?>(null)
        private set

    /** The stashes for the Branches column, newest first; null until it first needs them, and while they load. Once asked for, they reload with each [refresh]. */
    var stashes by mutableStateOf<VcsRepoResult<List<VcsStash>>?>(null)
        private set

    /** The saved base, a full ref; null when the base is detected. */
    var savedBase by mutableStateOf<String?>(null)
        private set

    /** A saved base the summary no longer found. It is removed; the note stays until the base changes or the dialog closes. */
    var missingSavedBase by mutableStateOf<String?>(null)
        private set

    private var isStarted = false
    private var seenHead: String? = null
    private var summaryJob: Job? = null
    private var countJob: Job? = null
    private var branchesJob: Job? = null
    private var tagsJob: Job? = null
    private var stashesJob: Job? = null
    private var areBranchesWanted = false
    private var areTagsWanted = false
    private var areStashesWanted = false

    /** The jobs [refresh] returned; the next summary load that ends completes them. */
    private val summaryWaiters = mutableListOf<CompletableJob>()

    /**
     * Called with the repository's `HEAD` from the status snapshot: starts the first load, and reloads
     * when `HEAD` moves to a commit the loaded summary does not show. Null means the snapshot does not
     * know the repository, which is not a change.
     */
    fun onHeadChanged(headOid: String?) {
        val previous = seenHead
        seenHead = headOid
        val loadedHead = (summary as? VcsRepoResult.Ok)?.run { value.headOid }
        if (!isStarted || (headOid != null && headOid != previous && headOid != loadedHead)) refresh()
    }

    /**
     * Reloads the summary and the count, and the branch and stash lists once something has asked for them. The lists
     * reload here rather than when a view sees them go back to null: two refreshes close together, such as a write's
     * reload and the one after `HEAD` moved, can set a list to null, load it and set it to null again between two
     * frames, and a view keyed on the list would then see no change and never ask again. A loaded list stays shown
     * until its new one arrives, so the Branches column keeps its rows and its scroll position. Returns a job that
     * completes when a summary load ends, so a write action can show its result with the new summary. A load started
     * later, such as the one after `HEAD` moved, cancels this one; the job then waits for that load.
     */
    fun refresh(): Job {
        isStarted = true
        branchesJob?.cancel()
        if (branches !is VcsRepoResult.Ok) branches = null
        if (areBranchesWanted) branchesJob = scope.launch { branches = repository.branches(repoRoot) }
        tagsJob?.cancel()
        if (tags !is VcsRepoResult.Ok) tags = null
        if (areTagsWanted) tagsJob = scope.launch { readTags() }
        stashesJob?.cancel()
        if (stashes !is VcsRepoResult.Ok) stashes = null
        if (areStashesWanted) stashesJob = scope.launch { stashes = repository.stashes(repoRoot) }
        val loaded = Job(scope.coroutineContext[Job])
        synchronized(summaryWaiters) { summaryWaiters += loaded }
        loadSummary()
        loadCount()
        return loaded
    }

    /** Loads the branch list unless it is loaded or loading; after a failure, loads it again. Each [refresh] reloads it from now on. */
    fun loadBranches() {
        areBranchesWanted = true
        if (branches is VcsRepoResult.Ok || branchesJob?.isActive == true) return
        branches = null
        branchesJob = scope.launch { branches = repository.branches(repoRoot) }
    }

    /** Loads the tag list and [tagRemote] unless they are loaded or loading; after a failure, loads it again. Each [refresh] reloads it from now on. */
    fun loadTags() {
        areTagsWanted = true
        if (tags is VcsRepoResult.Ok || tagsJob?.isActive == true) return
        tags = null
        tagsJob = scope.launch { readTags() }
    }

    private suspend fun readTags() {
        tagRemote = (repository.tagRemote(repoRoot) as? VcsRepoResult.Ok)?.value
        tags = repository.tags(repoRoot)
    }

    /** Loads the stash list unless it is loaded or loading; after a failure, loads it again. Each [refresh] reloads it from now on. */
    fun loadStashList() {
        areStashesWanted = true
        if (stashes is VcsRepoResult.Ok || stashesJob?.isActive == true) return
        stashes = null
        stashesJob = scope.launch { stashes = repository.stashes(repoRoot) }
    }

    /**
     * Reads the stash list, newest first, for the Stash dialog, which reads it each time it opens and drops it when it
     * closes, so a stash made or used in a terminal shows the next time.
     */
    suspend fun loadStashes(): VcsRepoResult<List<VcsStash>> = repository.stashes(repoRoot)

    /**
     * Reads the uncommitted changes for the Commit dialog, which reads them when it opens and after each summary load,
     * like the stash list, so its list is fresh whatever the dialog behind it shows.
     */
    suspend fun loadWorktree(): VcsRepoResult<List<VcsWorktreeEntry>> = repository.worktreeStatus(repoRoot)

    /** Saves [fullRef] as the base of this repository and reloads the summary. */
    fun chooseBase(fullRef: String) = changeBase(fullRef)

    /** Removes the saved base, so the summary uses the detected one again. */
    fun resetBase() = changeBase(null)

    private fun changeBase(fullRef: String?) {
        ApplicationPreferences.setGitBaseRef(repoRoot, fullRef)
        missingSavedBase = null
        loadSummary()
    }

    private fun loadSummary() {
        summaryJob?.cancel()
        val base = ApplicationPreferences.getGitBaseRef(repoRoot)
        savedBase = base
        isSummaryLoading = true
        summaryJob = scope.launch {
            val result = repository.summary(repoRoot, base)
            if (base != null && result is VcsRepoResult.Ok && VcsSummaryNote.SAVED_BASE_MISSING in result.value.notes) {
                if (ApplicationPreferences.getGitBaseRef(repoRoot) == base) ApplicationPreferences.setGitBaseRef(repoRoot, null)
                savedBase = null
                missingSavedBase = base
            }
            summary = result
            summaryVersion++
            isSummaryLoading = false
            val waiters = synchronized(summaryWaiters) { summaryWaiters.toList().also { summaryWaiters.clear() } }
            waiters.forEach { it.complete() }
        }
    }

    private fun loadCount() {
        countJob?.cancel()
        uncommitted = null
        countJob = scope.launch { uncommitted = repository.uncommittedCount(repoRoot) }
    }
}

/**
 * A commit list of the Repository dialog: the commits of a [VcsLogQuery], the selected commit's changed files, and
 * the selected file's diff. With a folder in the query (History), the files are those in the folder until
 * [showAllFiles]. Plain class with Compose state, kept by the dialog above its view switch, so switching
 * views keeps the list and the running stream. Loads run in [scope]; when the dialog closes, the scope is cancelled,
 * which stops git.
 */
@Stable
internal class GitRepoLogState(
    private val vcs: WorkspaceVcsStatusProvider,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val pageSize: Int = WorkspaceVcsStatusProvider.DEFAULT_HISTORY_LIMIT,
    private val limits: () -> GitDiffConfig = { AppConfig.gitDiff },
) {
    /** The list shown; null until the first [show]. */
    var query by mutableStateOf<VcsLogQuery?>(null)
        private set
    var commits by mutableStateOf<List<VcsCommit>>(emptyList())
        private set
    var status by mutableStateOf(GitHistoryStatus.IDLE)
        private set
    var selected by mutableStateOf<VcsCommit?>(null)
        private set

    /** The selected commit's changed files; null while they load. */
    var files by mutableStateOf<VcsRepoResult<List<VcsChangedFile>>?>(null)
        private set

    /** Whether [files] has every file the selected commit changed, not only those in the query's folder. */
    var isShowingAllFiles by mutableStateOf(false)
        private set
    var selectedFile by mutableStateOf<VcsChangedFile?>(null)
        private set

    /** The selected file's change in the selected commit; null while it loads. */
    var patch by mutableStateOf<VcsCommitPatch?>(null)
        private set

    private var version: Int? = null
    private var nextSkip: Int? = null
    private var generation = 0

    /** The ids in [commits]. The list's keys must be unique, so a commit is never listed twice. */
    private val listed = HashSet<String>()

    /** The file the user chose last. Moving to another commit selects it again when that commit changed it. */
    private var preferredPath: String? = null
    private var listJob: Job? = null
    private var filesJob: Job? = null
    private var patchJob: Job? = null
    private val fileLists = LruCache<List<VcsChangedFile>>(FILES_CACHE_SIZE)
    private val patches = LruCache<VcsCommitPatch.Text>(PATCH_CACHE_SIZE)

    /**
     * Shows the commits of [query]. The dialog calls it after every summary load with the summary's [version], so the
     * list reloads on Refresh and when `HEAD` moves, but not when the view is shown again. A selected commit stays
     * selected when the reloaded list still has it; a new folder lists its files again, only those in the folder.
     */
    fun show(query: VcsLogQuery, version: Int) {
        if (query == this.query && version == this.version) return
        val isNewFolder = this.query != null && query.folder != this.query?.folder
        this.query = query
        this.version = version
        refresh()
        val commit = selected
        if (isNewFolder && commit != null) {
            isShowingAllFiles = false
            selectedFile?.let { preferredPath = it.path }
            loadFiles(commit)
        }
    }

    fun refresh() = load(skip = 0)

    /** Stops the running stream. The commits found so far stay, and Load more continues after them. */
    fun stop() {
        if (status != GitHistoryStatus.SEARCHING) return
        generation++
        listJob?.cancel()
        // An empty list is not known to be complete; Load more starts it again.
        status = if (nextSkip != null || commits.isEmpty()) GitHistoryStatus.PAUSED else GitHistoryStatus.COMPLETE
        settleSelection()
    }

    /** Load more after Stop or the page limit, and Retry after a timeout or failure. */
    fun loadMore() {
        val skip = nextSkip
        if (skip == null) refresh() else load(skip)
    }

    private fun load(skip: Int) {
        val query = query ?: return
        val current = ++generation
        listJob?.cancel()
        if (skip == 0) {
            commits = emptyList()
            listed.clear()
            nextSkip = null
        }
        status = GitHistoryStatus.SEARCHING
        listJob = scope.launch {
            var hasEnded = false
            vcs.repository.log(query, skip, pageSize).takeWhile { current == generation }.collect { event ->
                when (event) {
                    is VcsLogEvent.Commits -> {
                        val added = event.commits.filter { listed.add(it.id) }
                        commits = commits + added
                        nextSkip = event.nextSkip
                        if (selected == null) added.firstOrNull()?.let(::select)
                    }

                    is VcsLogEvent.End -> {
                        hasEnded = true
                        nextSkip = event.nextSkip
                        status = event.reason.toStatus()
                    }
                }
            }
            if (current == generation) {
                if (!hasEnded) status = if (nextSkip != null) GitHistoryStatus.PAUSED else GitHistoryStatus.COMPLETE
                settleSelection()
            }
        }
    }

    /** After a reload, a selected commit that is no longer listed gives way to the first one. */
    private fun settleSelection() {
        val current = selected
        if (current != null && current.id in listed) return
        val first = commits.firstOrNull()
        if (first != null) select(first) else clearSelection()
    }

    private fun clearSelection() {
        filesJob?.cancel()
        patchJob?.cancel()
        selected = null
        files = null
        isShowingAllFiles = false
        selectedFile = null
        patch = null
    }

    /**
     * Selects [commit] and loads its files, only those in the query's folder; selecting it again after a failure loads
     * them again.
     */
    fun select(commit: VcsCommit) {
        val isSame = selected?.id == commit.id
        selected = commit
        if (!isSame) isShowingAllFiles = false
        if (!isSame || (files !is VcsRepoResult.Ok && filesJob?.isActive != true)) loadFiles(commit)
    }

    /**
     * Lists every file the selected commit changed when [all] is true, or only those in the query's folder. The file
     * shown stays selected while the other list has it.
     */
    fun showAllFiles(all: Boolean) {
        val commit = selected ?: return
        if (all == isShowingAllFiles) return
        isShowingAllFiles = all
        selectedFile?.let { preferredPath = it.path }
        loadFiles(commit)
    }

    /** Moves the selection [delta] rows up or down the list. */
    fun moveSelection(delta: Int) {
        if (commits.isEmpty()) return
        val index = commits.indexOfFirst { it.id == selected?.id }
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, commits.lastIndex)
        if (next != index) select(commits[next])
    }

    fun retryFiles() {
        selected?.let(::loadFiles)
    }

    /** Shows the diff of [file] in the selected commit; choosing it again after a failure loads it again. */
    fun selectFile(file: VcsChangedFile) {
        val commit = selected ?: return
        preferredPath = file.path
        val isSame = selectedFile == file
        selectedFile = file
        if (!isSame || (patch !is VcsCommitPatch.Text && patchJob?.isActive != true)) loadPatch(commit, file)
    }

    /** Moves the file selection [delta] rows up or down the selected commit's files. */
    fun moveFileSelection(delta: Int) {
        val list = (files as? VcsRepoResult.Ok)?.value.orEmpty()
        if (list.isEmpty()) return
        val index = list.indexOf(selectedFile)
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, list.lastIndex)
        if (next != index) selectFile(list[next])
    }

    fun retryPatch() {
        val commit = selected ?: return
        selectedFile?.let { loadPatch(commit, it) }
    }

    private fun loadFiles(commit: VcsCommit) {
        filesJob?.cancel()
        patchJob?.cancel()
        selectedFile = null
        patch = null
        val isAll = isShowingAllFiles
        val folder = if (isAll) null else query?.folder
        val key = commit.id + KEY_SEPARATOR + folder.orEmpty()
        val cached = fileLists[key]
        if (cached != null) {
            showFiles(commit, VcsRepoResult.Ok(cached))
            return
        }
        files = null
        filesJob = scope.launch {
            val result = vcs.repository.commitFiles(repoRoot, commit.id, commit.parentIds.firstOrNull(), folder)
            if (result is VcsRepoResult.Ok) fileLists[key] = result.value
            if (selected?.id == commit.id && isShowingAllFiles == isAll) showFiles(commit, result)
        }
    }

    /** Shows [result] and the diff of the file the user chose last, or of the first file. */
    private fun showFiles(commit: VcsCommit, result: VcsRepoResult<List<VcsChangedFile>>) {
        files = result
        val list = (result as? VcsRepoResult.Ok)?.value.orEmpty()
        if (list.isEmpty()) return
        val file = list.firstOrNull { it.path == preferredPath } ?: list.first()
        selectedFile = file
        loadPatch(commit, file)
    }

    private fun loadPatch(commit: VcsCommit, file: VcsChangedFile) {
        patchJob?.cancel()
        // A file moved into the folder is added in the folder's list but renamed in the full one, with another diff.
        val key = commit.id + KEY_SEPARATOR + file.previousPath.orEmpty() + KEY_SEPARATOR + file.path
        val cached = patches[key]
        if (cached != null) {
            patch = cached
            return
        }
        patch = null
        patchJob = scope.launch {
            val result = vcs.commitPatch(
                repoRoot = repoRoot,
                commitId = commit.id,
                parentId = commit.parentIds.firstOrNull(),
                paths = listOfNotNull(file.previousPath, file.path).distinct(),
                limits = limits(),
            )
            if (result is VcsCommitPatch.Text) patches[key] = result
            if (selected?.id == commit.id && selectedFile == file) patch = result
        }
    }

    private fun VcsHistoryEnd.toStatus(): GitHistoryStatus = when (this) {
        VcsHistoryEnd.COMPLETE, VcsHistoryEnd.NOT_TRACKED -> GitHistoryStatus.COMPLETE
        VcsHistoryEnd.LIMIT -> GitHistoryStatus.PAUSED
        VcsHistoryEnd.IDLE_TIMEOUT -> GitHistoryStatus.TIMED_OUT
        VcsHistoryEnd.UNAVAILABLE -> GitHistoryStatus.UNAVAILABLE
    }

    private companion object {
        const val FILES_CACHE_SIZE = 10
    }
}

/**
 * The Compare view of the Repository dialog: the files that differ between the merge base and `HEAD`, or the working
 * tree when [isIncludingUncommitted] is on, and the selected file's diff. Plain class with Compose state, kept by the
 * dialog above its view switch. Both file lists are snapshots: they reload after a summary load (Refresh, a moved
 * `HEAD`, a base change), not when files change on disk. Loads run in [scope]; when the dialog closes, the scope is
 * cancelled, which stops git.
 */
@Stable
internal class GitRepoCompareState(
    private val repository: WorkspaceVcsRepository,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val limits: () -> GitDiffConfig = { AppConfig.gitDiff },
) {
    /** The range shown; null until the first [show]. */
    var range by mutableStateOf<GitRepoCompareRange?>(null)
        private set

    /** Whether the new side is the working tree instead of `HEAD`. */
    var isIncludingUncommitted by mutableStateOf(false)
        private set

    /** The changed files; null while they load. */
    var files by mutableStateOf<VcsRepoResult<List<VcsChangedFile>>?>(null)
        private set
    var selectedFile by mutableStateOf<VcsChangedFile?>(null)
        private set

    /** The selected file's diff; null while it loads. */
    var patch by mutableStateOf<VcsCommitPatch?>(null)
        private set

    /** True while Add Branch Diff to Agent loads the commits and the patch. */
    var isPreparingAttachment by mutableStateOf(false)
        private set

    /** Why the last Add Branch Diff to Agent added nothing; null after a success or while it runs. */
    var attachmentProblem by mutableStateOf<GitBranchDiffProblem?>(null)
        private set

    private var version: Int? = null
    private var generation = 0

    /** The file the user chose last. A reloaded list selects it again when it still has it. */
    private var preferredPath: String? = null
    private var filesJob: Job? = null
    private var patchJob: Job? = null
    private var attachmentJob: Job? = null

    /** The file lists of the current range, keyed by [isIncludingUncommitted]. */
    private val fileLists = HashMap<Boolean, List<VcsChangedFile>>()
    private val patches = LruCache<VcsCommitPatch.Text>(PATCH_CACHE_SIZE)

    /**
     * Shows the changes in [range]. The dialog calls it after every summary load with the summary's [version], so the
     * lists reload on Refresh and when `HEAD` moves, but not when the view is shown again.
     */
    fun show(range: GitRepoCompareRange, version: Int) {
        if (range == this.range && version == this.version) return
        this.range = range
        this.version = version
        fileLists.clear()
        patches.clear()
        attachmentProblem = null
        loadFiles()
    }

    /** Switches the new side between `HEAD` and the working tree. Each side's list loads once per range. */
    fun includeUncommitted(value: Boolean) {
        if (value == isIncludingUncommitted) return
        isIncludingUncommitted = value
        attachmentProblem = null
        loadFiles()
    }

    fun retryFiles() = loadFiles()

    /** Shows the diff of [file]; choosing it again after a failure loads it again. */
    fun selectFile(file: VcsChangedFile) {
        preferredPath = file.path
        val isSame = selectedFile == file
        selectedFile = file
        if (!isSame || (patch !is VcsCommitPatch.Text && patchJob?.isActive != true)) loadPatch(file)
    }

    /** Moves the file selection [delta] rows up or down the list. */
    fun moveFileSelection(delta: Int) {
        val list = (files as? VcsRepoResult.Ok)?.value.orEmpty()
        if (list.isEmpty()) return
        val index = list.indexOf(selectedFile)
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, list.lastIndex)
        if (next != index) selectFile(list[next])
    }

    fun retryPatch() {
        selectedFile?.let(::loadPatch)
    }

    /**
     * Add Branch Diff to Agent: loads the branch's commits and the whole patch of the shown range, builds the
     * attachment and passes it to [onAdd], which returns false when the attachment limit is reached.
     */
    fun addToAgent(context: GitBranchDiffContext, onAdd: (AgentAttachment) -> Boolean) {
        val range = range ?: return
        val files = (files as? VcsRepoResult.Ok)?.value ?: return
        if (attachmentJob?.isActive == true) return
        val isIncludingUncommitted = isIncludingUncommitted
        isPreparingAttachment = true
        attachmentProblem = null
        attachmentJob = scope.launch {
            try {
                val commits = loadBranchCommits(range, context.targetOid)
                val patch = repository.rangePatch(repoRoot, VcsDiffSide.Commit(range.mergeBase), newSide(range, isIncludingUncommitted), emptyList(), BRANCH_PATCH_LIMITS)
                attachmentProblem = if (commits == null || patch !is VcsCommitPatch.Text) {
                    GitBranchDiffProblem.FAILED
                } else {
                    val attachment = gitBranchDiffAttachment(context, range, isIncludingUncommitted, commits, files, patch)
                    GitBranchDiffProblem.LIMIT_REACHED.takeUnless { onAdd(attachment) }
                }
            } finally {
                isPreparingAttachment = false
            }
        }
    }

    /** The commits on `HEAD` that are not on the target, newest first; one more than the overview lists. Null when git failed. */
    private suspend fun loadBranchCommits(range: GitRepoCompareRange, targetOid: String): List<VcsCommit>? {
        val commits = mutableListOf<VcsCommit>()
        var isComplete = false
        repository.log(VcsLogQuery(repoRoot, include = range.head, exclude = targetOid, folder = null), 0, GIT_BRANCH_DIFF_MAX_COMMITS + 1).collect { event ->
            when (event) {
                is VcsLogEvent.Commits -> commits += event.commits
                is VcsLogEvent.End -> isComplete = event.reason == VcsHistoryEnd.COMPLETE || event.reason == VcsHistoryEnd.LIMIT
            }
        }
        return commits.takeIf { isComplete }
    }

    private fun loadFiles() {
        val range = range ?: return
        val isIncludingUncommitted = isIncludingUncommitted
        val current = ++generation
        filesJob?.cancel()
        patchJob?.cancel()
        selectedFile = null
        patch = null
        val cached = fileLists[isIncludingUncommitted]
        if (cached != null) {
            showFiles(VcsRepoResult.Ok(cached))
            return
        }
        files = null
        filesJob = scope.launch {
            val to = if (isIncludingUncommitted) VcsDiffSide.WorkingTree else VcsDiffSide.Commit(range.head)
            val result = repository.rangeFiles(repoRoot, VcsDiffSide.Commit(range.mergeBase), to)
            if (current == generation) {
                if (result is VcsRepoResult.Ok) fileLists[isIncludingUncommitted] = result.value
                showFiles(result)
            }
        }
    }

    /** Shows [result] and the diff of the file the user chose last, or of the first file. */
    private fun showFiles(result: VcsRepoResult<List<VcsChangedFile>>) {
        files = result
        val list = (result as? VcsRepoResult.Ok)?.value.orEmpty()
        if (list.isEmpty()) return
        val file = list.firstOrNull { it.path == preferredPath } ?: list.first()
        selectedFile = file
        loadPatch(file)
    }

    private fun loadPatch(file: VcsChangedFile) {
        val range = range ?: return
        val isIncludingUncommitted = isIncludingUncommitted
        val current = generation
        patchJob?.cancel()
        val key = isIncludingUncommitted.toString() + KEY_SEPARATOR + file.path
        val cached = patches[key]
        if (cached != null) {
            patch = cached
            return
        }
        patch = null
        patchJob = scope.launch {
            val result = repository.rangePatch(
                repoRoot = repoRoot,
                from = VcsDiffSide.Commit(range.mergeBase),
                to = newSide(range, isIncludingUncommitted),
                paths = listOfNotNull(file.previousPath, file.path).distinct(),
                limits = limits(),
            )
            if (current == generation) {
                if (result is VcsCommitPatch.Text) patches[key] = result
                if (selectedFile == file) patch = result
            }
        }
    }

    private fun newSide(range: GitRepoCompareRange, isIncludingUncommitted: Boolean): VcsDiffSide = if (isIncludingUncommitted) VcsDiffSide.WorkingTree else VcsDiffSide.Commit(range.head)

    private companion object {
        /** The whole patch only fills what the prompt keeps, so git stops early on a large branch. */
        val BRANCH_PATCH_LIMITS = GitDiffConfig(
            maxPatchLines = AgentAttachmentPrompt.MAX_PATCH_CHARS,
            maxPatchBytes = AgentAttachmentPrompt.MAX_PATCH_CHARS * MAX_UTF8_BYTES_PER_CHAR,
        )
    }
}

/** One UTF-16 unit is at most three UTF-8 bytes; a surrogate pair is four bytes for two units. */
private const val MAX_UTF8_BYTES_PER_CHAR = 3

/**
 * The Changes view of the Repository dialog: the uncommitted changes, grouped like `git status`, and the selected row's
 * diff. Plain class with Compose state, kept by the dialog above its view switch. The list is a snapshot: it
 * reloads after a summary load (Refresh, a moved `HEAD`), not when files change on disk. Loads run in [scope]; when the
 * dialog closes, the scope is cancelled, which stops git.
 */
@Stable
internal class GitRepoChangesState(
    private val repository: WorkspaceVcsRepository,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val limits: () -> GitDiffConfig = { AppConfig.gitDiff },
) {
    /** The rows; null while they load. */
    var rows by mutableStateOf<VcsRepoResult<List<GitChangeRow>>?>(null)
        private set
    var selected by mutableStateOf<GitChangeRow?>(null)
        private set

    /** The selected row's diff; null while it loads and for an untracked file until its contents are read. */
    var patch by mutableStateOf<VcsCommitPatch?>(null)
        private set

    /** The selected untracked file's contents or why they could not be shown; null while loading. */
    var untrackedPreview by mutableStateOf<GitUntrackedFilePreview?>(null)
        private set

    /** The changed files of each of [LINE_COUNT_GROUPS], by path; a group is missing while it loads, or after git failed. */
    private var countsByGroup by mutableStateOf<Map<GitChangeGroup, Map<String, VcsChangedFile>>>(emptyMap())

    /** The number of paths in the last list that loaded, and the summary version it loaded for. */
    private var pathCount by mutableStateOf<Int?>(null)
    private var loadedVersion by mutableStateOf<Int?>(null)

    /** `HEAD`'s full id, the old side of the staged and the conflicted diffs; null before the first commit. */
    private var head: String? = null
    private var version: Int? = null
    private var generation = 0

    /** The row the user chose last. A reloaded list selects it again, or the same file in another group. */
    private var preferred: GitChangeRow? = null
    private var rowsJob: Job? = null
    private var patchJob: Job? = null
    private var lineCountsJob: Job? = null
    private val patches = LruCache<VcsCommitPatch.Text>(PATCH_CACHE_SIZE)

    /**
     * Shows the changes on top of [head]. The dialog calls it after every summary load with the summary's [version],
     * so the list reloads on Refresh and when `HEAD` moves, but not when the view is shown again.
     */
    fun show(head: String?, version: Int) {
        if (head == this.head && version == this.version) return
        this.head = head
        this.version = version
        patches.clear()
        load()
    }

    /**
     * The number of uncommitted paths in the list loaded for the summary [version], or null before it loads. The header
     * shows it instead of its own count, so the two never disagree (S1).
     */
    fun uncommittedCount(version: Int): VcsRepoResult<Int>? {
        val count = pathCount
        return if (count != null && loadedVersion == version) VcsRepoResult.Ok(count) else null
    }

    /**
     * The number of conflicted paths in the list loaded for the summary [version], or null before it loads and after it
     * failed. The banner's Continue waits for it to reach 0.
     */
    fun conflictCount(version: Int): Int? {
        val list = (rows as? VcsRepoResult.Ok)?.value ?: return null
        return if (loadedVersion == version) list.count { it.group == GitChangeGroup.CONFLICTS } else null
    }

    fun retry() = load()

    /**
     * The lines [row] adds and removes, from the same sides as its diff: null while they load, for Conflicts and
     * Untracked rows, and when git fails. The counts load after the rows, so the list never waits for them.
     */
    fun lineCounts(row: GitChangeRow): VcsChangedFile? = countsByGroup[row.group]?.get(row.path)

    /** Shows the diff of [row]; choosing it again after a failure loads it again. */
    fun select(row: GitChangeRow) {
        preferred = row
        val isSame = selected == row
        selected = row
        if (!isSame || (patch !is VcsCommitPatch.Text && patchJob?.isActive != true)) loadPatch(row)
    }

    /** Moves the selection [delta] rows up or down the list, across the groups. */
    fun moveSelection(delta: Int) {
        val list = (rows as? VcsRepoResult.Ok)?.value.orEmpty()
        if (list.isEmpty()) return
        val index = list.indexOf(selected)
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, list.lastIndex)
        if (next != index) select(list[next])
    }

    fun retryPatch() {
        selected?.let(::loadPatch)
    }

    private fun load() {
        val version = version ?: return
        val current = ++generation
        rowsJob?.cancel()
        patchJob?.cancel()
        lineCountsJob?.cancel()
        rows = null
        selected = null
        patch = null
        untrackedPreview = null
        countsByGroup = emptyMap()
        rowsJob = scope.launch {
            val result = repository.worktreeStatus(repoRoot)
            if (current == generation) {
                if (result is VcsRepoResult.Ok) {
                    pathCount = result.value.size
                    loadedVersion = version
                }
                rows = when (result) {
                    is VcsRepoResult.Ok -> VcsRepoResult.Ok(gitChangeRows(result.value))
                    is VcsRepoResult.Failed -> result
                    VcsRepoResult.Unavailable -> VcsRepoResult.Unavailable
                }
                selectPreferred()
                loadLineCounts(current)
            }
        }
    }

    /** Loads the line counts of each group in [LINE_COUNT_GROUPS] that has rows, one `git diff --numstat` per group. */
    private fun loadLineCounts(current: Int) {
        val list = (rows as? VcsRepoResult.Ok)?.value.orEmpty()
        val groups = LINE_COUNT_GROUPS.filter { group -> list.any { it.group == group } }
        if (groups.isEmpty()) return
        lineCountsJob = scope.launch {
            for (group in groups) {
                val (from, to) = diffSides(group) ?: continue
                val files = (repository.rangeFiles(repoRoot, from, to) as? VcsRepoResult.Ok)?.value ?: continue
                if (current == generation) countsByGroup = countsByGroup + (group to files.associateBy { it.path })
            }
        }
    }

    /** Selects the row the user chose last, the same file in another group, or the first row. */
    private fun selectPreferred() {
        val list = (rows as? VcsRepoResult.Ok)?.value.orEmpty()
        val row = preferred?.let { chosen ->
            list.firstOrNull { it.group == chosen.group && it.path == chosen.path } ?: list.firstOrNull { it.path == chosen.path }
        } ?: list.firstOrNull()
        if (row != null) {
            selected = row
            loadPatch(row)
        }
    }

    private fun loadPatch(row: GitChangeRow) {
        val current = generation
        patchJob?.cancel()
        val key = row.group.name + KEY_SEPARATOR + row.path
        val cached = patches[key]
        patch = cached
        untrackedPreview = null
        if (row.group == GitChangeGroup.UNTRACKED) {
            loadUntrackedPatch(row, current, key, cached)
            return
        }
        val sides = diffSides(row.group)
        if (sides == null || cached != null) return
        patchJob = scope.launch {
            val result = repository.rangePatch(repoRoot, sides.first, sides.second, row.paths, limits())
            if (current == generation) {
                if (result is VcsCommitPatch.Text) patches[key] = result
                if (selected == row) patch = result
            }
        }
    }

    private fun loadUntrackedPatch(row: GitChangeRow, current: Int, key: String, cached: VcsCommitPatch.Text?) {
        if (row.entry.isDirectory) return
        if (cached != null) {
            untrackedPreview = GitUntrackedFilePreview.Text(cached)
            return
        }
        val config = limits()
        patchJob = scope.launch {
            val preview = withContext(Dispatchers.IO) { readUntrackedFile(row.path, config) }
            if (current == generation && selected == row) {
                untrackedPreview = preview
                if (preview is GitUntrackedFilePreview.Text) {
                    patch = preview.patch
                    patches[key] = preview.patch
                }
            }
        }
    }

    private fun readUntrackedFile(path: String, config: GitDiffConfig): GitUntrackedFilePreview {
        val file = repoRoot.resolve(path)
        return try {
            val text = if (Files.isSymbolicLink(file)) {
                Files.readSymbolicLink(file).toString()
            } else {
                when (val read = AgentWorkspaceFileIO.read(file, config.maxPatchBytes.toLong())) {
                    is AgentWorkspaceFileIO.Text -> read.text

                    is AgentWorkspaceFileIO.Unavailable -> return when (read.problem) {
                        "Binary file", "File is not UTF-8 text" -> GitUntrackedFilePreview.Binary
                        "File is too large to edit" -> GitUntrackedFilePreview.TooLarge
                        else -> GitUntrackedFilePreview.Failed(read.problem)
                    }
                }
            }
            GitUntrackedFilePreview.Text(untrackedFilePatch(text, config))
        } catch (e: IOException) {
            GitUntrackedFilePreview.Failed(e.message ?: e.javaClass.simpleName)
        } catch (e: SecurityException) {
            GitUntrackedFilePreview.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** The two sides of [group]'s diff; null for Untracked, which is read directly from disk. */
    private fun diffSides(group: GitChangeGroup): Pair<VcsDiffSide, VcsDiffSide>? {
        val headSide: VcsDiffSide = head?.let(VcsDiffSide::Commit) ?: VcsDiffSide.Empty
        return when (group) {
            GitChangeGroup.CONFLICTS -> headSide to VcsDiffSide.WorkingTree
            GitChangeGroup.STAGED -> headSide to VcsDiffSide.Index
            GitChangeGroup.UNSTAGED -> VcsDiffSide.Index to VcsDiffSide.WorkingTree
            GitChangeGroup.UNTRACKED -> null
        }
    }
}

internal sealed interface GitUntrackedFilePreview {
    data class Text(val patch: VcsCommitPatch.Text) : GitUntrackedFilePreview

    data object Binary : GitUntrackedFilePreview

    data object TooLarge : GitUntrackedFilePreview

    data class Failed(val reason: String) : GitUntrackedFilePreview
}

/** Keeps the [capacity] most recently used entries. */
private class LruCache<V>(private val capacity: Int) : LinkedHashMap<String, V>(capacity, LRU_LOAD_FACTOR, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>) = size > capacity
}

private const val LRU_LOAD_FACTOR = 0.75f
private const val PATCH_CACHE_SIZE = 20

/**
 * The Changes groups that show added and removed lines. A conflict's diff mixes both sides, and untracked files are
 * read directly from disk, so neither has Git line counts.
 */
private val LINE_COUNT_GROUPS = listOf(GitChangeGroup.STAGED, GitChangeGroup.UNSTAGED)

/** Joins the parts of a cache key; git ids and paths never contain it. */
private const val KEY_SEPARATOR = "\u0000"
