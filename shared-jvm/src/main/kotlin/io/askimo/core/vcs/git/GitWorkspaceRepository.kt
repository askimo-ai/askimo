/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitDiffConfig
import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsCompareTarget
import io.askimo.core.vcs.VcsDiffSide
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsLogEvent
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWorktreeEntry
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.core.vcs.git.GitFileHistory.Companion.isObjectId
import io.askimo.core.vcs.git.GitFileHistory.Companion.sumNumstat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runInterruptible
import java.nio.file.Path
import java.util.concurrent.RejectedExecutionException
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile

/**
 * Git-backed [WorkspaceVcsRepository]. Built by [GitWorkspaceStatusProvider], whose history thread pool and
 * interactive [runner] it shares for reads. Every read has a [timeoutMillis] limit and stops when the caller is
 * cancelled. Writes run on [writeDispatcher], one thread, so they never overlap, with their own [writeRunner].
 */
internal class GitWorkspaceRepository(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val locator: GitRepoLocator,
    private val isClosed: () -> Boolean,
    writeRunner: GitCommandRunner,
    writeDispatcher: CoroutineDispatcher,
    private val timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
) : WorkspaceVcsRepository {
    private val log = logger<GitWorkspaceRepository>()
    private val commitLog = GitRepoLog(runner, dispatcher)
    private val writer = GitRepoWriter(writeRunner, writeDispatcher, isClosed)

    override suspend fun repoRootFor(path: Path): Path? {
        if (isClosed()) return null
        val normalized = path.toAbsolutePath().normalize()
        return try {
            runInterruptible(dispatcher) { locator.repoFor(normalized) }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-repo] repository lookup rejected; provider closed", e)
            null
        }
    }

    override suspend fun summary(repoRoot: Path, savedBase: String?): VcsRepoResult<VcsRepoSummary> = onThread {
        loadSummary(repoRoot.toAbsolutePath().normalize(), savedBase)
    }

    override suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>> = onThread {
        loadBranches(repoRoot.toAbsolutePath().normalize())
    }

    override suspend fun uncommittedCount(repoRoot: Path): VcsRepoResult<Int> = onThread {
        val normalized = repoRoot.toAbsolutePath().normalize()
        when (val result = runner.countStatusEntries(normalized, timeoutMillis)) {
            is GitCountOutcome.Counted -> VcsRepoResult.Ok(result.count)
            is GitCountOutcome.Failed -> failed(result.failure)
        }
    }

    override suspend fun worktreeStatus(repoRoot: Path): VcsRepoResult<List<VcsWorktreeEntry>> = onThread {
        loadWorktreeStatus(repoRoot.toAbsolutePath().normalize())
    }

    override fun log(query: VcsLogQuery, skip: Int, limit: Int): Flow<VcsLogEvent> {
        if (isClosed() || runner.gitExecutable == null) return flowOf(VcsLogEvent.End(VcsHistoryEnd.UNAVAILABLE, null))
        return commitLog.stream(query.copy(repoRoot = query.repoRoot.toAbsolutePath().normalize()), skip, limit)
    }

    override suspend fun commitFiles(repoRoot: Path, commitId: String, parentId: String?, folder: String?): VcsRepoResult<List<VcsChangedFile>> = onThread {
        loadCommitFiles(repoRoot.toAbsolutePath().normalize(), commitId, parentId, folder?.takeIf { it.isNotEmpty() })
    }

    override suspend fun rangeFiles(repoRoot: Path, fromId: String, toId: String?): VcsRepoResult<List<VcsChangedFile>> = onThread {
        loadRangeFiles(repoRoot.toAbsolutePath().normalize(), fromId, toId)
    }

    override suspend fun rangePatch(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch = onThreadOr(VcsCommitPatch.Unavailable) {
        loadRangePatch(repoRoot.toAbsolutePath().normalize(), from, to, paths, limits)
    }

    override suspend fun fetch(repoRoot: Path): VcsWriteResult = writer.fetch(repoRoot)

    override suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult = writer.switchBranch(repoRoot, target)

    override suspend fun stashes(repoRoot: Path): VcsRepoResult<List<VcsStash>> = onThread {
        loadStashes(repoRoot.toAbsolutePath().normalize())
    }

    override suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult = writer.stash(repoRoot, command)

    override suspend fun commit(repoRoot: Path, message: String, paths: List<String>, addFirst: List<String>): VcsWriteResult = writer.commit(repoRoot, message, paths, addFirst)

    private suspend fun <T> onThread(block: () -> VcsRepoResult<T>): VcsRepoResult<T> = onThreadOr(VcsRepoResult.Unavailable, block)

    /** Runs [block] on the history thread pool, or returns [unavailable] when the provider closed or git is missing. */
    private suspend fun <T> onThreadOr(unavailable: T, block: () -> T): T {
        if (isClosed() || runner.gitExecutable == null) return unavailable
        return try {
            runInterruptible(dispatcher) { block() }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-repo] request rejected; provider closed", e)
            unavailable
        }
    }

    private fun loadSummary(repoRoot: Path, savedBase: String?): VcsRepoResult<VcsRepoSummary> {
        val startedAt = System.nanoTime()
        val headRef = lineOrNull(repoRoot, listOf("symbolic-ref", "-q", "HEAD")).valueOr { return it }
        val headOid = lineOrNull(repoRoot, listOf("rev-parse", "-q", "--verify", "HEAD^{commit}")).valueOr { return it }
        val tracking = headRef?.let { ref -> loadTracking(repoRoot, ref).valueOr { return it } }
        val candidates = BaseCandidates(tracking?.remote ?: DEFAULT_REMOTE, savedBase)
        val refs = loadRefs(repoRoot, (candidates.patterns + listOfNotNull(tracking?.upstreamRef)).distinct()).valueOr { return it }

        val notes = mutableSetOf<VcsSummaryNote>()
        val upstream = upstreamOf(tracking, refs, notes)
        val detected = detectBase(candidates, refs)
        val target = chooseBase(candidates, refs, detected, notes)?.let { (ref, source) ->
            val isOnBase = ref.fullName == headRef || ref.fullName == upstream?.fullName
            when {
                !isOnBase -> compareWith(repoRoot, headOid, ref, source, notes)

                upstream == null -> null

                else -> {
                    val mergeBase = headOid?.let { mergeBase(repoRoot, it, upstream, notes) }
                    VcsCompareTarget(upstream, VcsCompareTarget.Source.UPSTREAM, mergeBase, tracking?.ahead, tracking?.behind)
                }
            }
        }
        val gitDir = GitRepoLocator.gitDirOf(repoRoot)
        val upstreamTracking = tracking?.takeIf { upstream != null }
        val summary = VcsRepoSummary(
            repoRoot = repoRoot,
            branch = headRef?.removePrefix(LOCAL_PREFIX),
            headOid = headOid,
            upstream = upstream,
            aheadOfUpstream = upstreamTracking?.ahead,
            behindUpstream = upstreamTracking?.behind,
            target = target,
            operation = gitDir?.let(::operationIn),
            lastFetchMillis = gitDir?.let(::lastFetchMillis),
            stashCount = stashCount(repoRoot),
            notes = notes,
            detectedBase = detected?.first,
        )
        log.debug(
            "[git-repo] summary for {} in {} ms: branch={}, upstream={}, target={} ({}), ahead={}, behind={}, notes={}",
            repoRoot,
            (System.nanoTime() - startedAt) / NANOS_PER_MILLI,
            summary.branch ?: "(detached)",
            upstream?.shortName,
            target?.run { ref.shortName },
            target?.source,
            target?.ahead,
            target?.behind,
            notes,
        )
        return VcsRepoResult.Ok(summary)
    }

    /** The first line git printed, or null when it exited 1 (`symbolic-ref` on a detached `HEAD`, `rev-parse` before the first commit). */
    private fun lineOrNull(repoRoot: Path, args: List<String>): VcsRepoResult<String?> = when (val result = git(repoRoot, args, failureExpected = true)) {
        is GitOutcome.Success -> VcsRepoResult.Ok(result.output.trim().takeIf(String::isNotEmpty))
        is GitOutcome.Failure -> if (result.failure.isExit(1)) VcsRepoResult.Ok(null) else failed(result.failure)
    }

    private fun loadTracking(repoRoot: Path, headRef: String): VcsRepoResult<Tracking?> {
        val format = "--format=%(refname)%1f%(upstream)%1f%(upstream:track,nobracket)%1f%(upstream:remotename)"
        return when (val result = git(repoRoot, listOf("for-each-ref", format, headRef))) {
            is GitOutcome.Failure -> failed(result.failure)

            is GitOutcome.Success -> VcsRepoResult.Ok(
                result.output.lineSequence()
                    .map { it.split(FIELD) }
                    .firstOrNull { it.size >= TRACKING_FIELDS && it[0] == headRef }
                    ?.let { fields ->
                        val track = parseTrack(fields[2])
                        val remote = fields[3].takeIf { it.isNotEmpty() && it != "." }
                        Tracking(fields[1].takeIf(String::isNotEmpty), track.isGone, track.ahead, track.behind, remote)
                    },
            )
        }
    }

    /** The upstream when it still exists; otherwise null, with [VcsSummaryNote.UPSTREAM_GONE] when one is configured. */
    private fun upstreamOf(tracking: Tracking?, refs: Map<String, RefEntry>, notes: MutableSet<VcsSummaryNote>): VcsRef? {
        val fullName = tracking?.upstreamRef ?: return null
        val upstream = refs.resolve(fullName).takeUnless { tracking.isGone }
        if (upstream == null) notes += VcsSummaryNote.UPSTREAM_GONE
        return upstream
    }

    /** The saved base when it exists, else [detected]. */
    private fun chooseBase(
        candidates: BaseCandidates,
        refs: Map<String, RefEntry>,
        detected: Pair<VcsRef, VcsCompareTarget.Source>?,
        notes: MutableSet<VcsSummaryNote>,
    ): Pair<VcsRef, VcsCompareTarget.Source>? {
        val saved = candidates.validSaved?.let { refs.resolve(it) }
        if (candidates.saved != null && saved == null) notes += VcsSummaryNote.SAVED_BASE_MISSING
        return saved?.let { it to VcsCompareTarget.Source.SAVED } ?: detected
    }

    /** The remote's default branch, else the first guess that exists; the base when none is saved. */
    private fun detectBase(candidates: BaseCandidates, refs: Map<String, RefEntry>): Pair<VcsRef, VcsCompareTarget.Source>? {
        val remoteHead = refs[candidates.remoteHead]?.let { entry -> entry.symref?.let { VcsRef(shortNameOf(it), it, entry.oid) } }
        if (remoteHead != null) return remoteHead to VcsCompareTarget.Source.REMOTE_HEAD
        return candidates.guesses.firstNotNullOfOrNull { refs.resolve(it) }?.let { it to VcsCompareTarget.Source.GUESSED }
    }

    private fun loadRefs(repoRoot: Path, patterns: List<String>): VcsRepoResult<Map<String, RefEntry>> {
        val args = listOf("for-each-ref", "--format=%(refname)%1f%(objectname)%1f%(symref)") + patterns
        return when (val result = git(repoRoot, args)) {
            is GitOutcome.Failure -> failed(result.failure)

            is GitOutcome.Success -> VcsRepoResult.Ok(
                result.output.lineSequence()
                    .map { it.split(FIELD) }
                    .filter { it.size >= 3 && it[0] in patterns && it[1].isNotEmpty() }
                    .associate { it[0] to RefEntry(it[1], it[2].takeIf(String::isNotEmpty)) },
            )
        }
    }

    private fun compareWith(
        repoRoot: Path,
        headOid: String?,
        ref: VcsRef,
        source: VcsCompareTarget.Source,
        notes: MutableSet<VcsSummaryNote>,
    ): VcsCompareTarget {
        if (headOid == null) return VcsCompareTarget(ref, source, null, null, null)
        if (headOid == ref.oid) return VcsCompareTarget(ref, source, headOid, 0, 0)
        val mergeBase = mergeBase(repoRoot, headOid, ref, notes) ?: return VcsCompareTarget(ref, source, null, null, null)
        val counts = when (val result = git(repoRoot, listOf("rev-list", "--left-right", "--count", "${ref.oid}...$headOid"))) {
            is GitOutcome.Success -> result.output.trim().split('\t', ' ').mapNotNull(String::toIntOrNull).takeIf { it.size == 2 }

            is GitOutcome.Failure -> {
                notes += countNote(result.failure)
                null
            }
        }
        return VcsCompareTarget(ref, source, mergeBase, ahead = counts?.get(1), behind = counts?.get(0))
    }

    /** The merge base of [headOid] and [ref]; null, with a note, when there is none or git failed. */
    private fun mergeBase(repoRoot: Path, headOid: String, ref: VcsRef, notes: MutableSet<VcsSummaryNote>): String? {
        if (headOid == ref.oid) return headOid
        return when (val result = git(repoRoot, listOf("merge-base", headOid, ref.oid), failureExpected = true)) {
            is GitOutcome.Success -> result.output.trim().takeIf { it.isNotEmpty() } ?: null.also { notes += VcsSummaryNote.NO_MERGE_BASE }

            is GitOutcome.Failure -> {
                notes += if (result.failure.isExit(1)) VcsSummaryNote.NO_MERGE_BASE else countNote(result.failure)
                null
            }
        }
    }

    private fun stashCount(repoRoot: Path): Int = when (val result = git(repoRoot, listOf("stash", "list", "--format=%H"), failureExpected = true)) {
        is GitOutcome.Success -> result.output.lineSequence().count { it.isNotBlank() }
        is GitOutcome.Failure -> 0
    }

    private fun loadBranches(repoRoot: Path): VcsRepoResult<List<VcsBranch>> {
        val format = "--format=%(refname)%1f%(objectname)%1f%(upstream)%1f%(upstream:track,nobracket)%1f" +
            "%(committerdate:unix)%1f%(HEAD)%1f%(symref)%1f%(contents:subject)"
        val args = listOf("for-each-ref", "--sort=-committerdate", format, LOCAL_PREFIX.trimEnd('/'), REMOTE_PREFIX.trimEnd('/'))
        return when (val result = git(repoRoot, args)) {
            is GitOutcome.Failure -> failed(result.failure)

            is GitOutcome.Success -> VcsRepoResult.Ok(
                result.output.lineSequence()
                    .map { it.split(FIELD, limit = BRANCH_FIELDS) }
                    .filter { it.size == BRANCH_FIELDS && it[1].isNotEmpty() && it[6].isEmpty() }
                    .map { fields ->
                        val upstream = fields[2].takeIf { it.isNotEmpty() }
                        val track = parseTrack(fields[3])
                        val hasCounts = upstream != null && !track.isGone
                        VcsBranch(
                            ref = VcsRef(shortNameOf(fields[0]), fields[0], fields[1]),
                            isRemote = fields[0].startsWith(REMOTE_PREFIX),
                            upstream = upstream?.let(::shortNameOf),
                            ahead = track.ahead.takeIf { hasCounts },
                            behind = track.behind.takeIf { hasCounts },
                            committerTime = fields[4].toLongOrNull() ?: 0L,
                            subject = fields[7],
                            isCurrent = fields[5] == "*",
                        )
                    }
                    .toList(),
            )
        }
    }

    private fun git(repoRoot: Path, args: List<String>, failureExpected: Boolean = false): GitOutcome = runner.output(repoRoot, args, timeoutMillis, failureExpected)

    /**
     * `git stash list`, one NUL-terminated record per stash, newest first. A stash's index is its position, the `n` of
     * `stash@{n}`, so a record that cannot be read still counts. No stash prints nothing and exits 0.
     */
    private fun loadStashes(repoRoot: Path): VcsRepoResult<List<VcsStash>> = when (val result = git(repoRoot, STASH_LIST)) {
        is GitOutcome.Failure -> failed(result.failure)

        is GitOutcome.Success -> VcsRepoResult.Ok(
            result.output.split('\u0000').dropLastWhile { it.isEmpty() }.mapIndexedNotNull { index, record ->
                val fields = record.split(FIELD, limit = STASH_FIELDS)
                if (fields.size == STASH_FIELDS && fields[0].isObjectId()) {
                    VcsStash(index = index, oid = fields[0], message = fields[2], time = fields[1].toLongOrNull() ?: 0L)
                } else {
                    null
                }
            },
        )
    }

    /** One commit's files against [parentId], or against the empty tree for a root commit. Renames are detected, as in the patch. */
    private fun loadCommitFiles(repoRoot: Path, commitId: String, parentId: String?, folder: String?): VcsRepoResult<List<VcsChangedFile>> {
        if (!commitId.isObjectId() || parentId?.isObjectId() == false) {
            log.warn("[git-repo] ignoring changed files for a commit that is not an object id")
            return VcsRepoResult.Unavailable
        }
        val range = parentId?.let { listOf(it, commitId) } ?: listOf("--root", commitId)
        val args = buildList {
            addAll(listOf("--literal-pathspecs", "diff-tree", "-r", "-z", "-M", "--raw", "--numstat", "--no-commit-id"))
            addAll(range)
            add("--")
            addAll(listOfNotNull(folder))
        }
        return when (val result = git(repoRoot, args)) {
            is GitOutcome.Success -> VcsRepoResult.Ok(GitRawNumstatParser.parse(result.output))
            is GitOutcome.Failure -> failed(result.failure)
        }
    }

    private fun loadRangeFiles(repoRoot: Path, fromId: String, toId: String?): VcsRepoResult<List<VcsChangedFile>> {
        if (!fromId.isObjectId() || toId?.isObjectId() == false) {
            log.warn("[git-repo] ignoring changed files for a range whose ends are not object ids")
            return VcsRepoResult.Unavailable
        }
        val args = buildList {
            addAll(DIFF)
            addAll(listOf("-z", "-M", "--raw", "--numstat"))
            addAll(listOfNotNull(fromId, toId))
            add("--")
        }
        return when (val result = git(repoRoot, args)) {
            is GitOutcome.Success -> VcsRepoResult.Ok(GitRawNumstatParser.parse(result.output))
            is GitOutcome.Failure -> failed(result.failure)
        }
    }

    private fun loadWorktreeStatus(repoRoot: Path): VcsRepoResult<List<VcsWorktreeEntry>> {
        val startedAt = System.nanoTime()
        return when (val result = runner.fullStatus(repoRoot, timeoutMillis)) {
            is GitOutcome.Success -> {
                val entries = GitPorcelainV2Parser.parseDetailed(result.output)
                log.debug("[git-repo] worktree status: {} path(s) in {} ms", entries.size, (System.nanoTime() - startedAt) / NANOS_PER_MILLI)
                VcsRepoResult.Ok(entries)
            }

            is GitOutcome.Failure -> failed(result.failure)
        }
    }

    private fun loadRangePatch(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch {
        val revisions = revisionsOf(from, to) { emptyTreeOf(repoRoot) }
        if (revisions == null) {
            log.warn("[git-repo] ignoring a range patch from {} to {}: git cannot compare these sides", from.describe(), to.describe())
            return VcsCommitPatch.Unavailable
        }
        val startedAt = System.nanoTime()
        val tail = buildList {
            addAll(revisions)
            add("--")
            addAll(paths.distinct())
        }
        val outcome = runner.readTruncated(repoRoot, DIFF + "-M" + tail, timeoutMillis, limits.maxPatchBytes, limits.maxPatchLines)
        val result = when (outcome) {
            is GitTruncatedOutcome.Content -> {
                val patch = String(outcome.bytes, Charsets.UTF_8)
                if (!outcome.isTruncated) {
                    VcsCommitPatch.Text(patch)
                } else {
                    val numstat = git(repoRoot, DIFF + listOf("--numstat", "-M") + tail) as? GitOutcome.Success
                    val totals = numstat?.let { sumNumstat(it.output) }
                    VcsCommitPatch.Text(patch, isTruncated = true, added = totals?.first, removed = totals?.second)
                }
            }

            is GitTruncatedOutcome.Failed -> if (outcome.failure.kind == GitFailure.Kind.TIMEOUT) VcsCommitPatch.TimedOut else VcsCommitPatch.Unavailable
        }
        log.debug(
            "[git-repo] range patch {}..{} for {} path(s): {}{} in {} ms",
            from.describe(),
            to.describe(),
            paths.size,
            result.javaClass.simpleName,
            if ((result as? VcsCommitPatch.Text)?.isTruncated == true) " (cut)" else "",
            (System.nanoTime() - startedAt) / NANOS_PER_MILLI,
        )
        return result
    }

    /**
     * The empty tree's id in [repoRoot]'s object format; every repository has it without storing it. A git without
     * `--show-object-format` echoes the flag, and reads only SHA-1 repositories.
     */
    private fun emptyTreeOf(repoRoot: Path): String? = when (val result = git(repoRoot, SHOW_OBJECT_FORMAT)) {
        is GitOutcome.Success -> if (result.output.trim() == SHA256) EMPTY_TREE_SHA256 else EMPTY_TREE_SHA1
        is GitOutcome.Failure -> null
    }

    private fun <T> failed(failure: GitFailure): VcsRepoResult<T> = if (failure.kind in UNAVAILABLE_KINDS) {
        VcsRepoResult.Unavailable
    } else {
        VcsRepoResult.Failed(listOf(failure.detail, failure.kind.hint).filter(String::isNotBlank).joinToString(" "))
    }

    private inline fun <T> VcsRepoResult<T>.valueOr(onError: (VcsRepoResult<Nothing>) -> Nothing): T = when (this) {
        is VcsRepoResult.Ok -> value
        is VcsRepoResult.Failed -> onError(this)
        VcsRepoResult.Unavailable -> onError(VcsRepoResult.Unavailable)
    }

    private fun Map<String, RefEntry>.resolve(fullName: String): VcsRef? = this[fullName]?.let { VcsRef(shortNameOf(fullName), fullName, it.oid) }

    /** [remote] is null for a local upstream or none. */
    private data class Tracking(val upstreamRef: String?, val isGone: Boolean, val ahead: Int, val behind: Int, val remote: String?)

    /** Refs to look up for the base. A remote `HEAD` alias resolves to the branch it points to; for-each-ref prints that branch's object id. */
    private class BaseCandidates(remote: String, val saved: String?) {
        val validSaved = saved?.takeIf { it.startsWith(LOCAL_PREFIX) || it.startsWith(REMOTE_PREFIX) }
        val remoteHead = "$REMOTE_PREFIX$remote/HEAD"
        val guesses = listOf("$REMOTE_PREFIX$remote/main", "$REMOTE_PREFIX$remote/master", "${LOCAL_PREFIX}main", "${LOCAL_PREFIX}master")
        val patterns = listOfNotNull(validSaved, remoteHead) + guesses
    }

    private data class Track(val isGone: Boolean, val ahead: Int, val behind: Int)

    private data class RefEntry(val oid: String, val symref: String?)

    companion object {
        const val COMMAND_TIMEOUT_MILLIS = 30_000L
        private const val DEFAULT_REMOTE = "origin"
        private const val LOCAL_PREFIX = "refs/heads/"
        private const val REMOTE_PREFIX = "refs/remotes/"
        private const val FETCH_HEAD = "FETCH_HEAD"
        private const val FIELD = "\u001f"
        private const val BRANCH_FIELDS = 8
        private const val STASH_FIELDS = 3

        /** Object id, time saved (seconds) and description. Signatures are not checked: they would print before a record. */
        private val STASH_LIST = listOf("-c", "log.showSignature=false", "stash", "list", "-z", "--format=%H%x1f%ct%x1f%gs")
        private const val TRACKING_FIELDS = 4
        private val UNAVAILABLE_KINDS = setOf(GitFailure.Kind.CANCELLED, GitFailure.Kind.GIT_NOT_FOUND)
        private const val NANOS_PER_MILLI = 1_000_000L
        private val AHEAD = Regex("""ahead (\d+)""")
        private val BEHIND = Regex("""behind (\d+)""")

        /** `HEAD` is in the middle of one of these when its marker exists in the git dir. Rebase comes first: it may leave other markers. */
        private val OPERATION_MARKERS = listOf(
            "rebase-merge" to VcsRepoOperation.REBASE,
            "rebase-apply" to VcsRepoOperation.REBASE,
            "MERGE_HEAD" to VcsRepoOperation.MERGE,
            "CHERRY_PICK_HEAD" to VcsRepoOperation.CHERRY_PICK,
            "REVERT_HEAD" to VcsRepoOperation.REVERT,
            "BISECT_LOG" to VcsRepoOperation.BISECT,
        )

        private fun lastFetchMillis(gitDir: Path): Long? = gitDir.resolve(FETCH_HEAD)
            .takeIf { it.isRegularFile() }
            ?.let { runCatching { it.getLastModifiedTime().toMillis() }.getOrNull() }

        private fun operationIn(gitDir: Path): VcsRepoOperation? = OPERATION_MARKERS.firstOrNull { (marker, _) -> gitDir.resolve(marker).exists() }?.second

        /** `%(upstream:track,nobracket)`: empty when in sync, else `ahead N`, `behind M`, both, or `gone`. */
        private fun parseTrack(text: String): Track = Track(
            isGone = text.trim() == "gone",
            ahead = AHEAD.find(text)?.run { groupValues[1].toIntOrNull() } ?: 0,
            behind = BEHIND.find(text)?.run { groupValues[1].toIntOrNull() } ?: 0,
        )

        private fun shortNameOf(fullName: String): String = when {
            fullName.startsWith(LOCAL_PREFIX) -> fullName.removePrefix(LOCAL_PREFIX)
            fullName.startsWith(REMOTE_PREFIX) -> fullName.removePrefix(REMOTE_PREFIX)
            else -> fullName.removePrefix("refs/")
        }

        private fun countNote(failure: GitFailure): VcsSummaryNote = if (failure.kind == GitFailure.Kind.TIMEOUT) VcsSummaryNote.COUNT_TIMED_OUT else VcsSummaryNote.COUNT_FAILED

        /**
         * Porcelain `diff`, so a file whose timestamps changed but whose content did not is left out. Colors, external
         * diff tools and textconv filters from the user's config are turned off.
         */
        private val DIFF = listOf("--literal-pathspecs", "diff", "--no-color", "--no-ext-diff", "--no-textconv")
        private const val CACHED = "--cached"
        private const val SHORT_OID = 8
        private val SHOW_OBJECT_FORMAT = listOf("rev-parse", "--show-object-format")
        private const val SHA256 = "sha256"
        private const val EMPTY_TREE_SHA1 = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
        private const val EMPTY_TREE_SHA256 = "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321"

        /**
         * What `git diff` needs to compare [from] with [to]: `<from> <to>` for two commits, `--cached <from>` for a
         * commit and the index (`--cached` alone compares the index with nothing on a branch without commits),
         * `<from>` for a commit and the working tree, the [emptyTree] for nothing and the working tree (a conflict
         * before the first commit), and nothing for the index and the working tree. Null for any other pair, or an id
         * that is not a full object id.
         */
        private fun revisionsOf(from: VcsDiffSide, to: VcsDiffSide, emptyTree: () -> String?): List<String>? = when (from) {
            is VcsDiffSide.Commit -> if (from.id.isObjectId()) revisionsFrom(from.id, to) else null

            VcsDiffSide.Empty -> when (to) {
                VcsDiffSide.Index -> listOf(CACHED)
                VcsDiffSide.WorkingTree -> emptyTree()?.let(::listOf)
                is VcsDiffSide.Commit, VcsDiffSide.Empty -> null
            }

            VcsDiffSide.Index -> emptyList<String>().takeIf { to == VcsDiffSide.WorkingTree }

            VcsDiffSide.WorkingTree -> null
        }

        private fun revisionsFrom(fromId: String, to: VcsDiffSide): List<String>? = when (to) {
            is VcsDiffSide.Commit -> listOf(fromId, to.id).takeIf { to.id.isObjectId() }
            VcsDiffSide.Index -> listOf(CACHED, fromId)
            VcsDiffSide.WorkingTree -> listOf(fromId)
            VcsDiffSide.Empty -> null
        }

        private fun VcsDiffSide.describe(): String = when (this) {
            is VcsDiffSide.Commit -> id.take(SHORT_OID)
            VcsDiffSide.Index -> "index"
            VcsDiffSide.WorkingTree -> "worktree"
            VcsDiffSide.Empty -> "empty"
        }
    }
}
