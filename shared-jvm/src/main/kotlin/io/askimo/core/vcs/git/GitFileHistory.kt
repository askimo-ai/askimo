/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitDiffConfig
import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

/** Where [GitFileHistory] finds a file; resolved on the history thread. */
internal sealed interface GitHistoryTarget {
    /** [headOid] may be null when the status snapshot has not loaded the repository yet. */
    data class Ready(val repoRoot: Path, val relativePath: String, val headOid: String?) : GitHistoryTarget

    data object NotTracked : GitHistoryTarget

    data object Unavailable : GitHistoryTarget
}

/**
 * File history, commit details and commit patches for the Git dialog.
 *
 * The history is a chain of segments, one per path the file has had. Each segment is a plain, path-limited
 * `git log` from the pinned `HEAD`, so git can skip unrelated commits (and use changed-path Bloom filters) and
 * `--skip` counts only listed commits. At the end of a segment, when the oldest commit added the file, a one-commit
 * `git log -n 1 --follow` asks git whether it was renamed or copied from another path, and the walk continues there.
 *
 * An old-path segment also walks from `HEAD`, not from the rename's parent, so it finds edits to the old path made on
 * a branch that started before the rename and was merged after it. It leaves out the rename commit and every later
 * commit that touched the old path (`rev-list --ancestry-path`), which keeps out a newer, unrelated file that reuses
 * the name.
 *
 * Segments use `--full-history --no-merges`, which matches `--follow` (measured on git/git): `--follow` never
 * lists merges, and without `--full-history` git's history simplification hides side-branch commits that
 * `--follow` shows.
 *
 * Do not replace the walk with `git log --follow`: it turns off history simplification, and its `--skip` counts
 * walked commits rather than listed ones, so Load more would return the wrong commits.
 */
internal class GitFileHistory(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val idleTimeoutMillis: Long = IDLE_TIMEOUT_MILLIS,
    private val commandTimeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
) {
    private val log = logger<GitFileHistory>()
    private val cache = HistoryCache(CACHE_SIZE)
    private val exclusions = ExclusionCache(EXCLUSION_CACHE_SIZE)
    private val shallowRepos = ConcurrentHashMap<Path, Boolean>()

    /** See [io.askimo.core.vcs.WorkspaceVcsStatusProvider.fileHistory]. [locate] runs on the history thread. */
    fun stream(locate: () -> GitHistoryTarget, from: VcsHistoryCursor?, limit: Int): Flow<VcsHistoryEvent> = channelFlow {
        val items = Channel<WalkItem>(Channel.UNLIMITED)
        launch(dispatcher) {
            try {
                runInterruptible { walk(locate(), from, limit.coerceAtLeast(1)) { items.trySend(it) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("[git-history] history walk failed", e)
                items.trySend(WalkItem.End(VcsHistoryEvent.End(VcsHistoryEnd.UNAVAILABLE, from)))
            } finally {
                items.close()
            }
        }
        batch(items) { send(it) }
    }

    /** Groups single commits into batches of [BATCH_SIZE], or whatever arrived within [BATCH_MILLIS]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun batch(items: Channel<WalkItem>, send: suspend (VcsHistoryEvent) -> Unit) {
        val pending = mutableListOf<VcsCommit>()
        var cursor: VcsHistoryCursor? = null
        var firstAt = 0L
        suspend fun flush() {
            if (pending.isEmpty()) return
            send(VcsHistoryEvent.Commits(pending.toList(), cursor))
            pending.clear()
        }
        while (true) {
            val next: ChannelResult<WalkItem>? = if (pending.isEmpty()) {
                items.receiveCatching()
            } else {
                val waitMillis = (BATCH_MILLIS - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - firstAt)).coerceAtLeast(0)
                select {
                    items.onReceiveCatching { it }
                    onTimeout(waitMillis.milliseconds) { null }
                }
            }
            if (next == null) {
                flush()
                continue
            }
            when (val item = next.getOrNull()) {
                null -> return flush()

                is WalkItem.Commit -> {
                    if (pending.isEmpty()) firstAt = System.nanoTime()
                    pending += item.commit
                    cursor = item.cursorAfter
                    if (pending.size >= BATCH_SIZE) flush()
                }

                is WalkItem.Batch -> {
                    flush()
                    send(VcsHistoryEvent.Commits(item.commits, item.cursor))
                }

                is WalkItem.End -> {
                    flush()
                    send(item.event)
                    return
                }
            }
        }
    }

    /** The blocking walk. Every outcome ends with one [WalkItem.End], except cancellation. */
    private fun walk(target: GitHistoryTarget, from: VcsHistoryCursor?, limit: Int, emit: (WalkItem) -> Unit) {
        fun end(reason: VcsHistoryEnd) = emit(WalkItem.End(VcsHistoryEvent.End(reason, null)))
        val ready = target as? GitHistoryTarget.Ready
            ?: return end(if (target == GitHistoryTarget.NotTracked) VcsHistoryEnd.NOT_TRACKED else VcsHistoryEnd.UNAVAILABLE)
        if (from != null && !from.isValid()) {
            log.warn("[git-history] ignoring an invalid cursor for {}", ready.relativePath)
            return end(VcsHistoryEnd.UNAVAILABLE)
        }
        val headOid = from?.headOid ?: ready.headOid ?: resolveHead(ready.repoRoot) ?: return end(VcsHistoryEnd.NOT_TRACKED)
        val key = HistoryCacheKey(ready.repoRoot, ready.relativePath, headOid)
        val start = from ?: VcsHistoryCursor(ready.repoRoot, headOid, renamedIn = null, ready.relativePath, skip = 0, hops = 0)
        val cached = if (from == null) cache.get(key) else null
        if (cached != null) {
            resumeFromCache(WalkRun(key, emit, limit - cached.commits.size, cached.commits.isNotEmpty()), cached)
        } else {
            if (from == null) cache.start(key, start)
            walkSegments(WalkRun(key, emit, limit, hasAnyCommit = from != null), start)
        }
    }

    /** Shows the cached commits at once, then walks on from the cached cursor while [WalkRun.remaining] allows. */
    private fun resumeFromCache(run: WalkRun, cached: HistoryCacheEntry) {
        log.debug("[git-history] {} commit(s) of {} from cache (HEAD {})", cached.commits.size, run.key.path, run.key.headOid.take(SHORT_OID))
        if (cached.commits.isNotEmpty()) run.emit(WalkItem.Batch(cached.commits, cached.cursor))
        when {
            cached.cursor == null -> run.end(VcsHistoryEnd.COMPLETE, shallow = isShallow(run.key.repoRoot))
            run.isFull -> run.end(VcsHistoryEnd.LIMIT, cached.cursor)
            else -> walkSegments(run, cached.cursor)
        }
    }

    /** Walks segment after segment, following renames, until the history ends, [run] is full, or git fails. */
    private fun walkSegments(run: WalkRun, start: VcsHistoryCursor) {
        var cursor: VcsHistoryCursor? = start
        while (cursor != null) {
            val segment = cursor
            val excluded = when (val result = excludedCommits(segment)) {
                is ExcludedCommits.Ids -> result.ids
                is WalkStop -> return run.stop(result, segment)
            }
            run.current = segment
            val (result, boundary) = readSegment(run, segment, excluded)
            result.walkStop()?.let { return run.stop(it, run.current) }
            if (boundary == null) break
            val previousPath = previousPathAt(segment, boundary)
            val next = previousPath?.let { VcsHistoryCursor(segment.repoRoot, segment.headOid, renamedIn = boundary.id, it, skip = 0, hops = segment.hops + 1) }
            run.deliver(boundary.toCommit(segment.path, previousPath), next)
            if (next != null && run.isFull) return run.end(VcsHistoryEnd.LIMIT, next)
            cursor = next
        }
        if (run.hasAnyCommit) run.end(VcsHistoryEnd.COMPLETE, shallow = isShallow(start.repoRoot)) else run.end(VcsHistoryEnd.NOT_TRACKED)
    }

    /**
     * Streams one [segment] into [run], leaving out [excluded] commits. Each commit is delivered when the next one
     * arrives, so the oldest one (the boundary) is returned undelivered and can still get its previous path. `skip`
     * counts every git record, including left-out ones.
     */
    private fun readSegment(run: WalkRun, segment: VcsHistoryCursor, excluded: Set<String>): Pair<GitStreamResult, GitLogEntry?> {
        var held: GitLogEntry? = null
        var heldNext = segment.skip
        var nextRecord = segment.skip
        val startedAt = System.nanoTime()
        val result = runner.streamRecords(
            segment.repoRoot,
            segmentArgs(segment),
            idleTimeoutMillis,
            GitLogParser.RECORD_SEPARATOR,
            GitLogParser.FIELD_SEPARATOR,
            MAX_RECORD_BYTES,
        ) { bytes, truncated ->
            val record = nextRecord++
            val entry = GitLogParser.parseRecord(String(bytes, Charsets.UTF_8), truncated)?.takeIf { it.id !in excluded }
            val previous = held
            val previousNext = heldNext
            if (entry != null) {
                held = entry
                heldNext = record + 1
            }
            if (entry == null || previous == null) {
                true
            } else {
                run.deliver(previous.toCommit(segment.path), segment.copy(skip = previousNext))
                !run.isFull
            }
        }
        log.debug(
            "[git-history] segment {} renamed in {} (skip {}, hop {}): {} after {} ms",
            segment.path,
            segment.renamedIn?.take(SHORT_OID) ?: "-",
            segment.skip,
            segment.hops,
            result.javaClass.simpleName,
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        return result to held
    }

    /** One [walk] call: what it delivered, where the list continues, and how many commits it may still send. */
    private inner class WalkRun(val key: HistoryCacheKey, val emit: (WalkItem) -> Unit, val remaining: Int, var hasAnyCommit: Boolean) {
        lateinit var current: VcsHistoryCursor
        private var delivered = 0
        val isFull get() = delivered >= remaining

        fun end(reason: VcsHistoryEnd, cursor: VcsHistoryCursor? = null, shallow: Boolean = false) = emit(WalkItem.End(VcsHistoryEvent.End(reason, cursor, shallow)))

        /** Ends the walk at [cursor] for [stop]; a cancelled walk sends nothing. */
        fun stop(stop: WalkStop, cursor: VcsHistoryCursor) {
            stop.reason?.let { end(it, cursor) }
        }

        fun deliver(commit: VcsCommit, after: VcsHistoryCursor?) {
            emit(WalkItem.Commit(commit, after))
            cache.append(key, current, commit, after)
            after?.let { current = it }
            delivered++
            hasAnyCommit = true
        }
    }

    /**
     * Commits left out of an old-path [segment]: the rename itself and every later commit that touched the old path,
     * such as a newer, unrelated file with the same name. Read once per rename and `HEAD`.
     */
    private fun excludedCommits(segment: VcsHistoryCursor): ExcludedCommits {
        val renamedIn = segment.renamedIn ?: return ExcludedCommits.Ids(emptySet())
        val key = ExclusionKey(segment.repoRoot, segment.headOid, renamedIn, segment.path)
        exclusions.get(key)?.let { return ExcludedCommits.Ids(it) }
        val args = listOf(
            "--literal-pathspecs",
            "rev-list",
            "--full-history",
            "--no-merges",
            "--ancestry-path",
            "$renamedIn..${segment.headOid}",
            "--",
            segment.path,
        )
        val startedAt = System.nanoTime()
        return when (val outcome = runner.output(segment.repoRoot, args, commandTimeoutMillis)) {
            is GitOutcome.Success -> {
                val ids = outcome.output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet() + renamedIn
                log.debug(
                    "[git-history] {} later commit(s) touched {} after {} in {} ms",
                    ids.size - 1,
                    segment.path,
                    renamedIn.take(SHORT_OID),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
                )
                exclusions.put(key, ids)
                ExcludedCommits.Ids(ids)
            }

            is GitOutcome.Failure -> when (outcome.failure.kind) {
                GitFailure.Kind.CANCELLED -> WalkStop(null)

                GitFailure.Kind.TIMEOUT -> WalkStop(VcsHistoryEnd.IDLE_TIMEOUT)

                GitFailure.Kind.GIT_NOT_FOUND,
                GitFailure.Kind.XCODE_TOOLS,
                GitFailure.Kind.UNSAFE_REPOSITORY,
                GitFailure.Kind.EXIT_NONZERO,
                GitFailure.Kind.START_FAILED,
                GitFailure.Kind.CRASHED,
                -> WalkStop(VcsHistoryEnd.UNAVAILABLE)
            }
        }
    }

    /** The path [segment]'s file had before [boundary], when [boundary] renamed or copied it; null when it started there. */
    private fun previousPathAt(segment: VcsHistoryCursor, boundary: GitLogEntry): String? {
        val wasAdded = boundary.changes.firstOrNull { it.path == segment.path }?.isAdded == true
        if (!wasAdded || segment.hops >= MAX_HOPS || boundary.parentIds.isEmpty()) return null
        return followedFrom(segment.repoRoot, boundary.id, segment.path)?.also {
            log.debug("[git-history] {} came from {} in {}", segment.path, it, boundary.id.take(SHORT_OID))
        }
    }

    /** Asks git, for the one [commitId] that added [path], whether it was renamed or copied from another path. */
    private fun followedFrom(repoRoot: Path, commitId: String, path: String): String? {
        val args = listOf(
            "--literal-pathspecs", "-c", "log.showSignature=false",
            "log", "-n", "1", "--follow", "--no-color", "-z", "--name-status", "--format=%H", commitId, "--", path,
        )
        val output = (runner.output(repoRoot, args, commandTimeoutMillis) as? GitOutcome.Success)?.output ?: return null
        val block = output.substringAfter('\u0000', missingDelimiterValue = "")
        return GitLogParser.parseNameStatus(block)
            .firstOrNull { it.isRenameOrCopy && it.path == path }
            ?.oldPath
            ?.takeIf { it != path }
    }

    /** One commit's details; see [io.askimo.core.vcs.WorkspaceVcsStatusProvider.commit]. */
    fun commit(repoRoot: Path, commitId: String, path: String): VcsCommit? {
        if (!commitId.isObjectId()) return null
        val args = listOf("-c", "log.showSignature=false", "log", "-n", "1", "--no-walk", "--no-color", "-z", GitLogParser.FORMAT, commitId)
        val output = (runner.output(repoRoot, args, commandTimeoutMillis) as? GitOutcome.Success)?.output ?: return null
        return GitLogParser.parse(output).firstOrNull()?.toCommit(path)
    }

    /** See [io.askimo.core.vcs.WorkspaceVcsStatusProvider.commitPatch]. */
    fun commitPatch(repoRoot: Path, commitId: String, parentId: String?, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch {
        val isValidParent = parentId?.isObjectId() != false
        if (!commitId.isObjectId() || !isValidParent || paths.isEmpty()) return VcsCommitPatch.Unavailable
        val startedAt = System.nanoTime()
        val revisions = if (parentId == null) listOf("--root", commitId) else listOf(parentId, commitId)
        val tail = revisions + "--" + paths.distinct()
        val patchArgs = DIFF_TREE + listOf("-p", "-M", "--no-commit-id", "--no-color", "--no-ext-diff") + tail
        val result = when (val outcome = runner.readTruncated(repoRoot, patchArgs, commandTimeoutMillis, limits.maxPatchBytes, limits.maxPatchLines)) {
            is GitTruncatedOutcome.Content -> {
                val patch = String(outcome.bytes, Charsets.UTF_8)
                if (!outcome.isTruncated) {
                    VcsCommitPatch.Text(patch)
                } else {
                    val totals = numstat(repoRoot, DIFF_TREE + listOf("--numstat", "-M", "--no-commit-id") + tail)
                    VcsCommitPatch.Text(patch, isTruncated = true, added = totals?.first, removed = totals?.second)
                }
            }

            is GitTruncatedOutcome.Failed -> if (outcome.failure.kind == GitFailure.Kind.TIMEOUT) VcsCommitPatch.TimedOut else VcsCommitPatch.Unavailable
        }
        log.debug(
            "[git-history] patch of {} for {}: {}{} in {} ms",
            commitId.take(SHORT_OID),
            paths,
            result.javaClass.simpleName,
            if ((result as? VcsCommitPatch.Text)?.isTruncated == true) " (cut)" else "",
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        return result
    }

    /** Sums the `--numstat` output of [args]; null when git fails. */
    private fun numstat(repoRoot: Path, args: List<String>): Pair<Int, Int>? = (runner.output(repoRoot, args, commandTimeoutMillis) as? GitOutcome.Success)?.let { sumNumstat(it.output) }

    private fun resolveHead(repoRoot: Path): String? = (runner.output(repoRoot, listOf("rev-parse", "--verify", "-q", "HEAD^{commit}"), commandTimeoutMillis, failureExpected = true) as? GitOutcome.Success)
        ?.run {
            output
                .trim()
                .takeIf { it.isObjectId() }
        }

    private fun isShallow(repoRoot: Path): Boolean = shallowRepos.getOrPut(repoRoot) {
        (runner.output(repoRoot, listOf("rev-parse", "--is-shallow-repository"), commandTimeoutMillis, failureExpected = true) as? GitOutcome.Success)
            ?.run { output.trim() } == "true"
    }

    fun clear() {
        cache.clear()
        exclusions.clear()
        shallowRepos.clear()
    }

    private fun segmentArgs(cursor: VcsHistoryCursor): List<String> = buildList {
        addAll(listOf("--literal-pathspecs", "-c", "log.showSignature=false", "-c", "log.follow=false"))
        addAll(listOf("log", "--full-history", "--no-merges", "--no-color", "-z", "--name-status", GitLogParser.FORMAT))
        if (cursor.skip > 0) add("--skip=${cursor.skip}")
        add(cursor.headOid)
        add("--")
        add(cursor.path)
    }

    private fun GitLogEntry.toCommit(path: String, previousPath: String? = null) = VcsCommit(
        id = id,
        parentIds = parentIds,
        author = author,
        authorEmail = authorEmail,
        authorTime = authorTime,
        subject = subject,
        body = body,
        path = path,
        previousPath = previousPath,
    )

    private sealed interface WalkItem {
        data class Commit(val commit: VcsCommit, val cursorAfter: VcsHistoryCursor?) : WalkItem

        data class Batch(val commits: List<VcsCommit>, val cursor: VcsHistoryCursor?) : WalkItem

        data class End(val event: VcsHistoryEvent.End) : WalkItem
    }

    private sealed interface ExcludedCommits {
        data class Ids(val ids: Set<String>) : ExcludedCommits
    }

    /** A walk step that ended early. A null [reason] means cancelled: the walk ends without an End event. */
    private data class WalkStop(val reason: VcsHistoryEnd?) : ExcludedCommits

    private fun GitStreamResult.walkStop(): WalkStop? = when (this) {
        GitStreamResult.Completed -> null
        GitStreamResult.Stopped -> WalkStop(VcsHistoryEnd.LIMIT)
        GitStreamResult.TimedOut -> WalkStop(VcsHistoryEnd.IDLE_TIMEOUT)
        GitStreamResult.Cancelled -> WalkStop(null)
        is GitStreamResult.Failed -> WalkStop(VcsHistoryEnd.UNAVAILABLE)
    }

    private data class ExclusionKey(val repoRoot: Path, val headOid: String, val renamedIn: String, val path: String)

    private class ExclusionCache(capacity: Int) {
        private val entries = object : LinkedHashMap<ExclusionKey, Set<String>>(capacity, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ExclusionKey, Set<String>>?) = size > capacity
        }

        @Synchronized
        fun get(key: ExclusionKey): Set<String>? = entries[key]

        @Synchronized
        fun put(key: ExclusionKey, ids: Set<String>) {
            entries[key] = ids
        }

        @Synchronized
        fun clear() = entries.clear()
    }

    private data class HistoryCacheKey(val repoRoot: Path, val path: String, val headOid: String)

    /** [cursor] is where the walk continues; null when the history is complete. */
    private class HistoryCacheEntry(val commits: List<VcsCommit>, val cursor: VcsHistoryCursor?)

    /**
     * Commits found so far per file and pinned `HEAD`, so reopening the History view shows them at once. Filled
     * commit by commit, so a stopped or cancelled stream keeps what it found. A new `HEAD` is a new key.
     */
    private class HistoryCache(capacity: Int) {
        private val entries = object : LinkedHashMap<HistoryCacheKey, HistoryCacheEntry>(capacity, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HistoryCacheKey, HistoryCacheEntry>?) = size > capacity
        }

        @Synchronized
        fun get(key: HistoryCacheKey): HistoryCacheEntry? = entries[key]

        @Synchronized
        fun start(key: HistoryCacheKey, cursor: VcsHistoryCursor) {
            entries[key] = HistoryCacheEntry(emptyList(), cursor)
        }

        /** Appends [commit] only when the entry ends exactly where it was found, so the list never has gaps. */
        @Synchronized
        fun append(key: HistoryCacheKey, before: VcsHistoryCursor, commit: VcsCommit, after: VcsHistoryCursor?) {
            val entry = entries[key] ?: return
            if (entry.cursor == before) entries[key] = HistoryCacheEntry(entry.commits + commit, after)
        }

        @Synchronized
        fun clear() = entries.clear()
    }

    internal companion object {
        const val IDLE_TIMEOUT_MILLIS = 30_000L
        const val COMMAND_TIMEOUT_MILLIS = 30_000L
        const val MAX_HOPS = 20
        const val BATCH_SIZE = 50
        const val BATCH_MILLIS = 100L
        const val MAX_RECORD_BYTES = 64 * 1024
        private const val CACHE_SIZE = 8
        private const val EXCLUSION_CACHE_SIZE = 32
        private const val LOAD_FACTOR = 0.75f
        private const val SHORT_OID = 8
        private val DIFF_TREE = listOf("--literal-pathspecs", "diff-tree")
        private val OBJECT_ID = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

        fun String.isObjectId(): Boolean = OBJECT_ID.matches(this)

        /** Sums `--numstat` lines (added, removed); binary files (`-\t-`) count as zero. */
        fun sumNumstat(output: String): Pair<Int, Int> {
            var added = 0
            var removed = 0
            output.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val parts = line.split('\t')
                added += parts.getOrNull(0)?.toIntOrNull() ?: 0
                removed += parts.getOrNull(1)?.toIntOrNull() ?: 0
            }
            return added to removed
        }

        private fun VcsHistoryCursor.isValid(): Boolean {
            val isValidRename = if (hops == 0) renamedIn == null else renamedIn?.isObjectId() == true
            return headOid.isObjectId() && isValidRename && path.isNotEmpty() && skip >= 0 && hops in 0..MAX_HOPS
        }
    }
}
