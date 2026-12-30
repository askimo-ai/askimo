/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.config.GitDiffConfig
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsCompareTarget
import io.askimo.core.vcs.VcsDiffSide
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import io.askimo.core.vcs.VcsLogEvent
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRebaseProgress
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsResetMode
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsTag
import io.askimo.core.vcs.VcsWorktreeEntry
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

internal val HEAD_OID = "a".repeat(40)

internal val BASE_OID = "b".repeat(40)

/** Where a pull that succeeds moves `HEAD`, unless [FakeRepository.pulledHead] says otherwise. */
internal val PULLED_HEAD_OID = "7".repeat(40)

/** Where a rebase that succeeds moves `HEAD`, unless [FakeRepository.rebasedHead] says otherwise. */
internal val REBASED_HEAD_OID = "6".repeat(40)

internal const val FETCHED_BEHIND = 4

internal val DETECTED_BASE = VcsRef("origin/main", "refs/remotes/origin/main", "c".repeat(40))

internal val OLDER_COMMIT = fakeCommit("e".repeat(40), listOf(BASE_OID), "Write the guide")

internal val MERGE_COMMIT = fakeCommit("f".repeat(40), listOf(OLDER_COMMIT.id, "1".repeat(40)), "Merge the docs branch")

internal val CHANGED_FILES = listOf(
    VcsChangedFile("src/Main.kt", previousPath = null, change = 'M', added = 3, removed = 1),
    VcsChangedFile("docs/Guide.md", previousPath = "docs/Old.md", change = 'R', added = 1, removed = 0),
)

internal val STASHES = listOf(
    VcsStash(index = 0, oid = "5".repeat(40), message = "On feature: try the parser", time = 1_700_000_000, parentOid = HEAD_OID),
    VcsStash(index = 1, oid = "6".repeat(40), message = "WIP on main: 1234567 Write the guide", time = 0, parentOid = BASE_OID),
)

internal val TAGS = listOf(
    VcsTag("release/v2.0", "refs/tags/release/v2.0", "8".repeat(40)),
    VcsTag("v1.0", "refs/tags/v1.0", "7".repeat(40)),
)

internal val BRANCHES = listOf(
    fakeBranch("feature", "refs/heads/feature", isRemote = false),
    fakeBranch("main", "refs/heads/main", isRemote = false),
    fakeBranch("origin/main", "refs/remotes/origin/main", isRemote = true),
    fakeBranch("origin/develop", "refs/remotes/origin/develop", isRemote = true),
)

/** A path in every group of Changes, with a file staged and then edited again, a staged rename, and an untracked folder. */
internal val WORKTREE = listOf(
    VcsWorktreeEntry("src/Main.kt", previousPath = null, index = 'M', worktree = 'M', status = VcsFileStatus.MODIFIED),
    VcsWorktreeEntry("docs/Guide.md", previousPath = "docs/Old.md", index = 'R', worktree = '.', status = VcsFileStatus.RENAMED),
    VcsWorktreeEntry("src/Gone.kt", previousPath = null, index = '.', worktree = 'D', status = VcsFileStatus.DELETED),
    VcsWorktreeEntry("src/Clash.kt", previousPath = null, index = 'U', worktree = 'U', status = VcsFileStatus.CONFLICTED),
    VcsWorktreeEntry("notes.txt", previousPath = null, index = '?', worktree = '?', status = VcsFileStatus.UNTRACKED),
    VcsWorktreeEntry("build", previousPath = null, index = '?', worktree = '?', status = VcsFileStatus.UNTRACKED, isDirectory = true),
)

/** The lines [WORKTREE]'s staged changes add and remove; the rename is a binary file. */
internal val STAGED_LINE_COUNTS = listOf(
    VcsChangedFile("src/Main.kt", previousPath = null, change = 'M', added = 4, removed = 2),
    VcsChangedFile("docs/Guide.md", previousPath = "docs/Old.md", change = 'R', added = null, removed = null),
)

/** The lines [WORKTREE]'s unstaged changes add and remove. */
internal val UNSTAGED_LINE_COUNTS = listOf(
    VcsChangedFile("src/Main.kt", previousPath = null, change = 'M', added = 7, removed = 5),
    VcsChangedFile("src/Gone.kt", previousPath = null, change = 'D', added = 0, removed = 9),
)

internal fun fakeBranch(shortName: String, fullName: String, isRemote: Boolean) = VcsBranch(
    ref = VcsRef(shortName, fullName, "d".repeat(40)),
    isRemote = isRemote,
    upstream = null,
    ahead = null,
    behind = null,
    committerTime = 0,
    subject = "Work on $shortName",
    isCurrent = shortName == "feature",
)

internal fun fakeCommit(id: String, parentIds: List<String>, subject: String) = VcsCommit(
    id = id,
    parentIds = parentIds,
    author = "Ada",
    authorEmail = "ada@example.com",
    authorTime = 0,
    subject = subject,
    body = "",
    path = "",
)

/**
 * The repository at [root], on `feature` [ahead] commits ahead of its base, with [stashList]; it records lookups, saved
 * bases, branch loads, log queries, the commits whose files were listed, range requests, status loads, fetches,
 * switches, stash list loads, stash commands, commits, pushes, pulls, rebases, operation steps and Mark Resolved. Every commit and every range changed [CHANGED_FILES], of
 * which a commit's files in a folder are those under it, and the working tree has [worktree]'s changes. A range patch
 * adds one line per file, "<path> at <the new side: the commit's first four characters, index or worktree>".
 */
internal class FakeRepository(private val root: Path) : WorkspaceVcsRepository {
    val lookups = CopyOnWriteArrayList<Path>()
    val savedBases = CopyOnWriteArrayList<String?>()
    val branchLoads = AtomicInteger()
    val tagLoads = AtomicInteger()
    val logQueries = CopyOnWriteArrayList<VcsLogQuery>()
    val worktreeLoads = AtomicInteger()

    /** Commit and parent of each file list. */
    val fileRequests = CopyOnWriteArrayList<Pair<String, String?>>()

    /** Folder of each file list; null for all the commit's files. */
    val fileFolders = CopyOnWriteArrayList<String?>()

    /** Sides of each range file list. */
    val rangeFileRequests = CopyOnWriteArrayList<Pair<VcsDiffSide, VcsDiffSide>>()

    /** Sides and paths of each range patch. */
    val rangePatchRequests = CopyOnWriteArrayList<Triple<VcsDiffSide, VcsDiffSide, List<String>>>()

    @Volatile var mergeBase: String? = BASE_OID

    /** `HEAD`; null before the first commit. */
    @Volatile var head: String? = HEAD_OID

    @Volatile var commits: List<VcsCommit> = listOf(MERGE_COMMIT, OLDER_COMMIT)

    /** The commits of a log query, when they differ from [commits]: null for [commits]. */
    @Volatile var logFor: (VcsLogQuery) -> List<VcsCommit>? = { null }

    /** Where the detected base comes from, as the summary shows it; a saved base is [VcsCompareTarget.Source.SAVED]. */
    @Volatile var baseSource: VcsCompareTarget.Source = VcsCompareTarget.Source.REMOTE_HEAD

    @Volatile var worktree: List<VcsWorktreeEntry> = WORKTREE

    @Volatile var branchList: List<VcsBranch> = BRANCHES

    @Volatile var tagList: List<VcsTag> = TAGS

    /** How far `feature` is behind its base; a fetch that succeeds brings in [FETCHED_BEHIND] commits. */
    @Volatile var behind: Int = 1

    /** How far `feature` is ahead of its base; a commit that succeeds adds one, and its paths leave [worktree]. */
    @Volatile var ahead: Int = 2

    @Volatile var fetchResult: VcsWriteResult = VcsWriteResult.Done("From origin\n   ccccccc..ddddddd  main -> origin/main")

    /** Holds each fetch until it completes, while set. */
    @Volatile var fetchGate: CompletableDeferred<Unit>? = null

    /** The lines each fetch prints before [fetchGate]. */
    @Volatile var fetchOutput: List<VcsOutputLine> = emptyList()

    val fetches = AtomicInteger()

    /** Holds each summary load until it completes, while set. */
    @Volatile var summaryGate: CompletableDeferred<Unit>? = null

    /** Holds each branch list and stash list load until it completes, while set. */
    @Volatile var listGate: CompletableDeferred<Unit>? = null

    /** The branch the summary shows, null while `HEAD` is detached; a switch that succeeds moves it to the target's branch. */
    @Volatile var branch: String? = "feature"

    @Volatile var uncommitted: VcsRepoResult<Int> = VcsRepoResult.Ok(3)

    @Volatile var switchResult: VcsWriteResult = VcsWriteResult.Done()

    @Volatile var stashResult: VcsWriteResult = VcsWriteResult.Done()

    @Volatile var stashList: VcsRepoResult<List<VcsStash>> = VcsRepoResult.Ok(STASHES)

    val switchTargets = CopyOnWriteArrayList<VcsSwitchTarget>()
    val stashLoads = AtomicInteger()
    val stashCommands = CopyOnWriteArrayList<VcsStashCommand>()

    @Volatile var commitResult: VcsWriteResult = VcsWriteResult.Done("[feature 1234567] Add the parser")

    /** Holds each commit until it completes, while set. */
    @Volatile var commitGate: CompletableDeferred<Unit>? = null

    /** The lines each commit prints before [commitGate]. */
    @Volatile var commitOutput: List<VcsOutputLine> = emptyList()

    /** Message, paths and the untracked paths to add first, of each commit. */
    val commitRequests = CopyOnWriteArrayList<Triple<String, List<String>, List<String>>>()

    @Volatile var pushResult: VcsWriteResult = VcsWriteResult.Done("To origin\n   1234567..89abcde  feature -> feature")

    /** Holds each push until it completes, while set. */
    @Volatile var pushGate: CompletableDeferred<Unit>? = null

    /** The lines each push prints before [pushGate]. */
    @Volatile var pushOutput: List<VcsOutputLine> = emptyList()

    val pushes = AtomicInteger()

    /** The branch's upstream and how far the branch is ahead of and behind it; none by default. */
    @Volatile var upstream: VcsRef? = null

    @Volatile var aheadOfUpstream: Int? = null

    @Volatile var behindUpstream: Int? = null

    @Volatile var pullModeResult: VcsRepoResult<VcsPullMode?> = VcsRepoResult.Ok(null)

    val pullModeLoads = AtomicInteger()

    @Volatile var pullResult: VcsWriteResult = VcsWriteResult.Done("Updating 1234567..89abcde\nFast-forward")

    /** Where a pull that succeeds moves `HEAD`; null when it was already up to date. */
    @Volatile var pulledHead: String? = PULLED_HEAD_OID

    /** Holds each pull until it completes, while set. */
    @Volatile var pullGate: CompletableDeferred<Unit>? = null

    /** The lines each pull prints before [pullGate]. */
    @Volatile var pullOutput: List<VcsOutputLine> = emptyList()

    /** The mode of each pull. */
    val pulls = CopyOnWriteArrayList<VcsPullMode>()

    /** What a stash pop returns, when it differs from [stashResult]. */
    @Volatile var popResult: VcsWriteResult? = null

    /** Whether each pull asked git to put the changes aside (`--autostash`). */
    val pullAutostash = CopyOnWriteArrayList<Boolean>()

    /** Whether each push forced. */
    val pushForces = CopyOnWriteArrayList<Boolean>()

    /** The operation in progress, the rebase's progress and the stash count, as the summary shows them. */
    @Volatile var operation: VcsRepoOperation? = null

    @Volatile var rebaseProgress: VcsRebaseProgress? = null

    @Volatile var stashCount: Int = 0

    @Volatile var rebaseResult: VcsWriteResult = VcsWriteResult.Done("Successfully rebased and updated refs/heads/feature.")

    /** Where a rebase that succeeds moves `HEAD`; null when it was already up to date. */
    @Volatile var rebasedHead: String? = REBASED_HEAD_OID

    /** Runs after each rebase and operation step, before it returns, to change what the summary shows. */
    @Volatile var afterWrite: () -> Unit = {}

    /** The commit and the branch of each rebase. */
    val rebases = CopyOnWriteArrayList<Pair<String, String?>>()

    @Volatile var cherryPickResult: VcsWriteResult = VcsWriteResult.Done("[feature abc1234] Fix the parser")

    /** The commit, and whether it records the origin and applies without committing, of each cherry-pick. */
    val cherryPicks = CopyOnWriteArrayList<Triple<String, Boolean, Boolean>>()

    @Volatile var revertResult: VcsWriteResult = VcsWriteResult.Done("[feature abc1234] Revert \"Fix the parser\"")

    /** The commit, and whether it applies without committing, of each revert. */
    val reverts = CopyOnWriteArrayList<Pair<String, Boolean>>()

    @Volatile var resetResult: VcsWriteResult = VcsWriteResult.Done("HEAD is now at eeeeeee Write the guide")

    /** The commit and the mode of each reset. */
    val resets = CopyOnWriteArrayList<Pair<String, VcsResetMode>>()

    @Volatile var stepResult: VcsWriteResult = VcsWriteResult.Done()

    val steps = CopyOnWriteArrayList<VcsOperationStep>()

    @Volatile var markResolvedResult: VcsWriteResult = VcsWriteResult.Done()

    val resolvedPaths = CopyOnWriteArrayList<List<String>>()

    @Volatile var discardResult: VcsWriteResult = VcsWriteResult.Done()

    val discardedPaths = CopyOnWriteArrayList<List<String>>()

    @Volatile var removeResult: VcsWriteResult = VcsWriteResult.Done()

    val removedPaths = CopyOnWriteArrayList<String>()

    @Volatile var deleteBranchResult: VcsWriteResult = VcsWriteResult.Done()

    @Volatile var deleteRemoteBranchResult: VcsWriteResult = VcsWriteResult.Done("To origin\n - [deleted]         topic")

    /** What Delete Branch deleted, in order: a local branch's name, or a remote-tracking branch's full name. A deletion that succeeds takes it out of [branchList]. */
    val deletedBranches = CopyOnWriteArrayList<String>()

    @Volatile var renameBranchResult: VcsWriteResult = VcsWriteResult.Done()

    /** What Rename Branch renamed, in order, as "old -> new". A rename that succeeds changes the branch's name in [branchList]. */
    val renamedBranches = CopyOnWriteArrayList<String>()

    @Volatile var tagRemoteResult: VcsRepoResult<String?> = VcsRepoResult.Ok("origin")

    @Volatile var pushTagResult: VcsWriteResult = VcsWriteResult.Done("To origin\n * [new tag]         v1.0 -> v1.0")

    @Volatile var deleteTagResult: VcsWriteResult = VcsWriteResult.Done()

    @Volatile var deleteRemoteTagResult: VcsWriteResult = VcsWriteResult.Done("To origin\n - [deleted]         v1.0")

    @Volatile var createTagResult: VcsWriteResult = VcsWriteResult.Done()

    /**
     * The tag writes, in order: "create <name> <oid>", with " -m <message>" for an annotated tag, "push <remote> <name>", "delete <name>" or
     * "delete <remote> <name>". A create that succeeds adds the tag to [tagList], and a local delete that succeeds takes it out.
     */
    val tagWrites = CopyOnWriteArrayList<String>()

    override suspend fun repoRootFor(path: Path): Path? {
        lookups.add(path)
        return root.takeIf { path.startsWith(it) }
    }

    override suspend fun repoRoots(): List<Path> = listOf(root)

    override suspend fun summary(repoRoot: Path, savedBase: String?): VcsRepoResult<VcsRepoSummary> {
        savedBases += savedBase
        summaryGate?.await()
        val saved = BRANCHES.firstOrNull { it.ref.fullName == savedBase }?.ref
        val source = if (saved != null) VcsCompareTarget.Source.SAVED else baseSource
        return VcsRepoResult.Ok(
            VcsRepoSummary(
                repoRoot = repoRoot,
                branch = branch,
                headOid = head,
                upstream = upstream,
                aheadOfUpstream = aheadOfUpstream,
                behindUpstream = behindUpstream,
                target = VcsCompareTarget(saved ?: DETECTED_BASE, source, mergeBase, ahead = ahead, behind = behind),
                operation = operation,
                lastFetchMillis = null,
                stashCount = stashCount,
                notes = if (savedBase != null && saved == null) setOf(VcsSummaryNote.SAVED_BASE_MISSING) else emptySet(),
                detectedBase = DETECTED_BASE,
                rebase = rebaseProgress,
            ),
        )
    }

    override suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>> {
        branchLoads.incrementAndGet()
        listGate?.await()
        return VcsRepoResult.Ok(branchList)
    }

    override suspend fun tags(repoRoot: Path): VcsRepoResult<List<VcsTag>> {
        tagLoads.incrementAndGet()
        listGate?.await()
        return VcsRepoResult.Ok(tagList)
    }

    override suspend fun uncommittedCount(repoRoot: Path): VcsRepoResult<Int> = uncommitted

    override suspend fun worktreeStatus(repoRoot: Path): VcsRepoResult<List<VcsWorktreeEntry>> {
        worktreeLoads.incrementAndGet()
        return VcsRepoResult.Ok(worktree)
    }

    override fun log(query: VcsLogQuery, skip: Int, limit: Int): Flow<VcsLogEvent> {
        logQueries += query
        val page = logFor(query) ?: commits
        return flow {
            if (page.isNotEmpty()) emit(VcsLogEvent.Commits(page, nextSkip = page.size))
            emit(VcsLogEvent.End(VcsHistoryEnd.COMPLETE, nextSkip = null))
        }
    }

    override suspend fun commitFiles(repoRoot: Path, commitId: String, parentId: String?, folder: String?): VcsRepoResult<List<VcsChangedFile>> {
        fileRequests += commitId to parentId
        fileFolders += folder
        return VcsRepoResult.Ok(CHANGED_FILES.filter { folder == null || it.path.startsWith("$folder/") })
    }

    /** Changes' line counts: [STAGED_LINE_COUNTS] to the index, [UNSTAGED_LINE_COUNTS] from it, Compare's [CHANGED_FILES] otherwise. */
    override suspend fun rangeFiles(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide): VcsRepoResult<List<VcsChangedFile>> {
        rangeFileRequests += from to to
        return VcsRepoResult.Ok(
            when {
                to == VcsDiffSide.Index -> STAGED_LINE_COUNTS
                from == VcsDiffSide.Index -> UNSTAGED_LINE_COUNTS
                else -> CHANGED_FILES
            },
        )
    }

    override suspend fun rangePatch(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch {
        rangePatchRequests += Triple(from, to, paths)
        val side = when (to) {
            is VcsDiffSide.Commit -> to.id.take(4)
            VcsDiffSide.Index -> "index"
            VcsDiffSide.WorkingTree -> "worktree"
            VcsDiffSide.Empty -> "empty"
        }
        val files = if (paths.isEmpty()) CHANGED_FILES.map { it.path } else paths.takeLast(1)
        return VcsCommitPatch.Text(files.joinToString("") { "diff --git a/$it b/$it\n--- a/$it\n+++ b/$it\n@@ -1 +1 @@\n-old\n+$it at $side\n" })
    }

    override suspend fun fetch(repoRoot: Path, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        fetches.incrementAndGet()
        fetchOutput.forEach(onOutput)
        fetchGate?.await()
        return fetchResult.also { if (it is VcsWriteResult.Done) behind = FETCHED_BEHIND }
    }

    override suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult {
        switchTargets += target
        val result = switchResult
        if (result is VcsWriteResult.Done) {
            branch = when (target) {
                is VcsSwitchTarget.Local -> target.name
                is VcsSwitchTarget.Remote -> target.fullName.substringAfterLast('/')
                is VcsSwitchTarget.New -> target.name
                is VcsSwitchTarget.Detached -> null
            }
            if (target is VcsSwitchTarget.Detached) head = target.oid
        }
        return result
    }

    override suspend fun stashes(repoRoot: Path): VcsRepoResult<List<VcsStash>> {
        stashLoads.incrementAndGet()
        listGate?.await()
        return stashList
    }

    override suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult {
        stashCommands += command
        return popResult?.takeIf { command is VcsStashCommand.Pop } ?: stashResult
    }

    override suspend fun commit(
        repoRoot: Path,
        message: String,
        paths: List<String>,
        addFirst: List<String>,
        onOutput: (VcsOutputLine) -> Unit,
    ): VcsWriteResult {
        commitRequests += Triple(message, paths, addFirst)
        commitOutput.forEach(onOutput)
        commitGate?.await()
        val result = commitResult
        if (result is VcsWriteResult.Done) {
            ahead++
            worktree = worktree.filter { it.path !in paths }
        }
        return result
    }

    override suspend fun push(repoRoot: Path, force: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        pushes.incrementAndGet()
        pushForces += force
        pushOutput.forEach(onOutput)
        pushGate?.await()
        return pushResult
    }

    override suspend fun pullMode(repoRoot: Path): VcsRepoResult<VcsPullMode?> {
        pullModeLoads.incrementAndGet()
        return pullModeResult
    }

    override suspend fun pull(repoRoot: Path, mode: VcsPullMode, autostash: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        pulls += mode
        pullAutostash += autostash
        pullOutput.forEach(onOutput)
        pullGate?.await()
        return pullResult.also { if (it is VcsWriteResult.Done) pulledHead?.let { oid -> head = oid } }.also { afterWrite() }
    }

    override suspend fun rebase(repoRoot: Path, ontoOid: String, branch: String?, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        rebases += ontoOid to branch
        val result = rebaseResult
        if (branch != null && result !is VcsWriteResult.Blocked) this.branch = branch
        if (result is VcsWriteResult.Done) rebasedHead?.let { head = it }
        afterWrite()
        return result
    }

    override suspend fun cherryPick(
        repoRoot: Path,
        commitOid: String,
        recordOrigin: Boolean,
        noCommit: Boolean,
        onOutput: (VcsOutputLine) -> Unit,
    ): VcsWriteResult {
        cherryPicks += Triple(commitOid, recordOrigin, noCommit)
        afterWrite()
        return cherryPickResult
    }

    override suspend fun revert(repoRoot: Path, commitOid: String, noCommit: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        reverts += commitOid to noCommit
        afterWrite()
        return revertResult
    }

    override suspend fun reset(repoRoot: Path, commitOid: String, mode: VcsResetMode, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        resets += commitOid to mode
        afterWrite()
        return resetResult
    }

    override suspend fun operationStep(repoRoot: Path, step: VcsOperationStep, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        steps += step
        afterWrite()
        return stepResult
    }

    override suspend fun markResolved(repoRoot: Path, paths: List<String>): VcsWriteResult {
        resolvedPaths += paths
        return markResolvedResult
    }

    override suspend fun discardChanges(repoRoot: Path, paths: List<String>): VcsWriteResult {
        discardedPaths += listOf(paths)
        return discardResult
    }

    override suspend fun removePath(repoRoot: Path, path: String): VcsWriteResult {
        removedPaths += path
        return removeResult
    }

    override suspend fun deleteBranch(repoRoot: Path, name: String): VcsWriteResult {
        deletedBranches += name
        return deleteBranchResult.also { result ->
            if (result is VcsWriteResult.Done) branchList = branchList.filterNot { !it.isRemote && it.ref.shortName == name }
        }
    }

    override suspend fun renameBranch(repoRoot: Path, oldName: String, newName: String): VcsWriteResult {
        renamedBranches += "$oldName -> $newName"
        return renameBranchResult.also { result ->
            if (result is VcsWriteResult.Done) {
                branchList = branchList.map { branch ->
                    if (!branch.isRemote && branch.ref.shortName == oldName) branch.copy(ref = branch.ref.copy(shortName = newName, fullName = "refs/heads/$newName")) else branch
                }
            }
        }
    }

    override suspend fun deleteRemoteBranch(repoRoot: Path, ref: VcsRef, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        deletedBranches += ref.fullName
        return deleteRemoteBranchResult.also { result ->
            if (result is VcsWriteResult.Done) branchList = branchList.filterNot { it.ref.fullName == ref.fullName }
        }
    }

    override suspend fun tagRemote(repoRoot: Path): VcsRepoResult<String?> = tagRemoteResult

    override suspend fun pushTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        tagWrites += "push $remote $name"
        return pushTagResult
    }

    override suspend fun createTag(repoRoot: Path, name: String, commitOid: String, message: String?): VcsWriteResult {
        tagWrites += "create $name $commitOid" + message?.let { " -m $it" }.orEmpty()
        return createTagResult.also { result ->
            if (result is VcsWriteResult.Done) tagList = tagList + VcsTag(name, "refs/tags/$name", commitOid)
        }
    }

    override suspend fun deleteTag(repoRoot: Path, name: String): VcsWriteResult {
        tagWrites += "delete $name"
        return deleteTagResult.also { result ->
            if (result is VcsWriteResult.Done) tagList = tagList.filterNot { it.fullName == "refs/tags/$name" }
        }
    }

    override suspend fun deleteRemoteTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult {
        tagWrites += "delete $remote $name"
        return deleteRemoteTagResult
    }
}

/** Git for [root]; each commit's change to a file adds one line, "<path> in <the commit id's first four characters>". */
internal class FakeRepoVcs(
    root: Path,
    snapshot: VcsStatusSnapshot = VcsStatusSnapshot(),
) : WorkspaceVcsStatusProvider by NoOpWorkspaceVcsStatusProvider {
    override val snapshot = MutableStateFlow(snapshot)
    override val repository = FakeRepository(root)

    /** Commit, parent and paths of each patch. */
    val patchRequests = CopyOnWriteArrayList<Triple<String, String?, List<String>>>()

    /** The file of each file-history request, the commits that history lists, and how it ends. */
    val historyRequests = CopyOnWriteArrayList<Path>()

    @Volatile
    var historyCommits: List<VcsCommit> = emptyList()

    @Volatile
    var historyEnd = VcsHistoryEnd.COMPLETE

    override fun fileHistory(file: Path, from: VcsHistoryCursor?, limit: Int): Flow<VcsHistoryEvent> = flow {
        historyRequests.add(file)
        if (historyCommits.isNotEmpty()) emit(VcsHistoryEvent.Commits(historyCommits, null))
        emit(VcsHistoryEvent.End(historyEnd, null))
    }

    override suspend fun commitPatch(
        repoRoot: Path,
        commitId: String,
        parentId: String?,
        paths: List<String>,
        limits: GitDiffConfig,
    ): VcsCommitPatch {
        patchRequests += Triple(commitId, parentId, paths)
        val path = paths.last()
        return VcsCommitPatch.Text("diff --git a/$path b/$path\n--- a/$path\n+++ b/$path\n@@ -1 +1 @@\n-old\n+$path in ${commitId.take(4)}\n")
    }
}
