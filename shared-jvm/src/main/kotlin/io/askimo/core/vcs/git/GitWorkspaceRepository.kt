/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCompareTarget
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.WorkspaceVcsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.nio.file.Path
import java.util.concurrent.RejectedExecutionException
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile

/**
 * Git-backed [WorkspaceVcsRepository]. Built by [GitWorkspaceStatusProvider], whose history thread pool and
 * interactive [runner] it shares. Every git call has a [timeoutMillis] limit and stops when the caller is cancelled.
 */
internal class GitWorkspaceRepository(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val locator: GitRepoLocator,
    private val isClosed: () -> Boolean,
    private val timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
) : WorkspaceVcsRepository {
    private val log = logger<GitWorkspaceRepository>()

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

    private suspend fun <T> onThread(block: () -> VcsRepoResult<T>): VcsRepoResult<T> {
        if (isClosed() || runner.gitExecutable == null) return VcsRepoResult.Unavailable
        return try {
            runInterruptible(dispatcher) { block() }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-repo] request rejected; provider closed", e)
            VcsRepoResult.Unavailable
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
        val target = chooseBase(candidates, refs, notes)?.let { (ref, source) ->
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

    /** The saved base when it exists, else the remote's default branch, else the first guess that exists. */
    private fun chooseBase(
        candidates: BaseCandidates,
        refs: Map<String, RefEntry>,
        notes: MutableSet<VcsSummaryNote>,
    ): Pair<VcsRef, VcsCompareTarget.Source>? {
        val saved = candidates.validSaved?.let { refs.resolve(it) }
        if (candidates.saved != null && saved == null) notes += VcsSummaryNote.SAVED_BASE_MISSING
        if (saved != null) return saved to VcsCompareTarget.Source.SAVED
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

        private fun GitFailure.isExit(code: Int): Boolean = kind == GitFailure.Kind.EXIT_NONZERO && detail.startsWith("exit $code:")
    }
}
