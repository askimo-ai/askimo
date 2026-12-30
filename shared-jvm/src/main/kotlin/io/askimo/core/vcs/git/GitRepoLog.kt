/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsLogEvent
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.git.GitFileHistory.Companion.isObjectId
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
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

/**
 * The Repository dialog's commit lists. A list is one `git log` of commit ids, paged with `--skip`: the ids pin the
 * walk, so Load more continues exactly where the last page ended even when a branch has moved. Merges are listed,
 * as `git log` lists them, so the list matches the ahead count of `rev-list --count`.
 */
internal class GitRepoLog(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val idleTimeoutMillis: Long = GitFileHistory.IDLE_TIMEOUT_MILLIS,
) {
    private val log = logger<GitRepoLog>()

    /** See [io.askimo.core.vcs.WorkspaceVcsRepository.log]. */
    fun stream(query: VcsLogQuery, skip: Int, limit: Int): Flow<VcsLogEvent> = channelFlow {
        val items = Channel<LogItem>(Channel.UNLIMITED)
        val start = skip.coerceAtLeast(0)
        launch(dispatcher) {
            var resumeAt = start
            try {
                runInterruptible {
                    read(query, start, limit.coerceAtLeast(1)) { item ->
                        if (item is LogItem.Commit) resumeAt = item.nextSkip
                        items.trySend(item)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("[git-log] commit list failed", e)
                items.trySend(LogItem.End(VcsLogEvent.End(VcsHistoryEnd.UNAVAILABLE, resumeAt)))
            }
        }.invokeOnCompletion { items.close() }
        batch(items) { send(it) }
    }

    /** Groups commits into batches of [GitFileHistory.BATCH_SIZE], or whatever arrived within [GitFileHistory.BATCH_MILLIS]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun batch(items: Channel<LogItem>, send: suspend (VcsLogEvent) -> Unit) {
        val pending = mutableListOf<VcsCommit>()
        var nextSkip = 0
        var firstAt = 0L
        suspend fun flush() {
            if (pending.isEmpty()) return
            send(VcsLogEvent.Commits(pending.toList(), nextSkip))
            pending.clear()
        }
        while (true) {
            val next: ChannelResult<LogItem>? = if (pending.isEmpty()) {
                items.receiveCatching()
            } else {
                val waitMillis = (GitFileHistory.BATCH_MILLIS - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - firstAt)).coerceAtLeast(0)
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

                is LogItem.Commit -> {
                    if (pending.isEmpty()) firstAt = System.nanoTime()
                    pending += item.commit
                    nextSkip = item.nextSkip
                    if (pending.size >= GitFileHistory.BATCH_SIZE) flush()
                }

                is LogItem.End -> {
                    flush()
                    send(item.event)
                    return
                }
            }
        }
    }

    /** The blocking read. Every outcome ends with one [LogItem.End], except cancellation. */
    private fun read(query: VcsLogQuery, skip: Int, limit: Int, emit: (LogItem) -> Unit) {
        val args = logArgs(query, skip)
        if (args == null) {
            log.warn("[git-log] ignoring a commit list that is not made of commit ids")
            return emit(LogItem.End(VcsLogEvent.End(VcsHistoryEnd.UNAVAILABLE, null)))
        }
        val path = query.folder.orEmpty()
        // Git records read so far, including any that did not parse, so `--skip` resumes at the right place.
        var records = 0
        var delivered = 0
        val startedAt = System.nanoTime()
        val result = runner.streamRecords(
            query.repoRoot,
            args,
            idleTimeoutMillis,
            GitLogParser.RECORD_SEPARATOR,
            GitLogParser.FIELD_SEPARATOR,
            GitFileHistory.MAX_RECORD_BYTES,
        ) { bytes, truncated ->
            val entry = GitLogParser.parseRecord(String(bytes, Charsets.UTF_8), truncated)
            when {
                entry == null -> {
                    records++
                    true
                }

                // A commit past the limit proves that more exist; it is left for the next page.
                delivered >= limit -> false

                else -> {
                    records++
                    delivered++
                    emit(LogItem.Commit(entry.toCommit(path), skip + records))
                    true
                }
            }
        }
        log.debug(
            "[git-log] {} commit(s) from {} (skip {}): {} after {} ms",
            delivered,
            query.include.take(SHORT_OID),
            skip,
            result.javaClass.simpleName,
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        val reason = when (result) {
            GitStreamResult.Completed -> VcsHistoryEnd.COMPLETE
            GitStreamResult.Stopped -> VcsHistoryEnd.LIMIT
            GitStreamResult.TimedOut -> VcsHistoryEnd.IDLE_TIMEOUT
            GitStreamResult.Cancelled -> return
            is GitStreamResult.Failed -> VcsHistoryEnd.UNAVAILABLE
        }
        emit(LogItem.End(VcsLogEvent.End(reason, (skip + records).takeUnless { reason == VcsHistoryEnd.COMPLETE })))
    }

    /** Null unless both ends are commit ids, which also keeps them from being read as options. */
    private fun logArgs(query: VcsLogQuery, skip: Int): List<String>? {
        val exclude = query.exclude
        if (!query.include.isObjectId() || exclude?.isObjectId() == false) return null
        return buildList {
            addAll(listOf("--literal-pathspecs", "-c", "log.showSignature=false", "-c", "log.follow=false"))
            addAll(listOf("log", "--no-color", "-z", GitLogParser.FORMAT))
            if (skip > 0) add("--skip=$skip")
            add(query.include)
            exclude?.let { add("^$it") }
            add("--")
            query.folder?.takeIf { it.isNotEmpty() }?.let(::add)
        }
    }

    private fun GitLogEntry.toCommit(path: String) = VcsCommit(
        id = id,
        parentIds = parentIds,
        author = author,
        authorEmail = authorEmail,
        authorTime = authorTime,
        subject = subject,
        body = body,
        path = path,
    )

    private sealed interface LogItem {
        /** [nextSkip] is where the list continues after [commit]. */
        data class Commit(val commit: VcsCommit, val nextSkip: Int) : LogItem

        data class End(val event: VcsLogEvent.End) : LogItem
    }

    private companion object {
        const val SHORT_OID = 8
    }
}
