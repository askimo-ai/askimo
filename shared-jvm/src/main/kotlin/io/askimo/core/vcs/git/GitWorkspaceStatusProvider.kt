/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.config.GitDiffConfig
import io.askimo.core.config.GitStatusConfig
import io.askimo.core.logging.logger
import io.askimo.core.util.redactErrorText
import io.askimo.core.vcs.VcsBaseline
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name

/**
 * Git-backed [WorkspaceVcsStatusProvider].
 *
 * Every public method only posts a command to a channel; a single worker coroutine applies
 * commands to the [GitStatusScheduler] and launches `git status` batches, so the UI thread
 * never blocks and the scheduler needs no locking. Batches run on a small pool of daemon
 * threads at minimum priority ([GitStatusConfig.maxConcurrentProcesses] git processes at most).
 */
internal class GitWorkspaceStatusProvider(
    private val workspaceRoot: Path,
    config: GitStatusConfig,
) : WorkspaceVcsStatusProvider {
    private val log = logger<GitWorkspaceStatusProvider>()
    private val maxConcurrent = config.maxConcurrentProcesses.coerceAtLeast(1)
    private val runner = GitCommandRunner(config.commandTimeoutMillis.toLong())
    private val locator = GitRepoLocator(workspaceRoot) { runner.showToplevel(it) }
    private val scheduler = GitStatusScheduler(locator::repoFor)
    private val store = GitStatusStore(workspaceRoot, locator::isRepoRoot)
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val gitDirWatcher = GitDirWatcher { repo -> commands.trySend(Command.RepoChanged(repo)) }
    private val executor = Executors.newFixedThreadPool(maxConcurrent + 1) { runnable ->
        Thread(runnable, "git-status-worker").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val snapshotState = MutableStateFlow(VcsStatusSnapshot.EMPTY)
    private var runningBatches = 0
    private var isGitAvailable: Boolean? = null
    private val baselineCache = BaselineCache(BASELINE_CACHE_SIZE)

    /** History runs apart from status, so a long walk never delays status refreshes, and the other way round. */
    private val historyExecutor = Executors.newFixedThreadPool(HISTORY_THREADS) { runnable ->
        Thread(runnable, "git-history-worker").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val historyDispatcher = historyExecutor.asCoroutineDispatcher()
    private val historyRunner = GitCommandRunner(config.commandTimeoutMillis.toLong(), isInteractive = true)
    private val history = GitFileHistory(historyRunner, historyDispatcher)

    /** One thread, so write actions (fetch, …) never overlap; normal priority, because the user waits for them. */
    private val writeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "git-write-worker").apply { isDaemon = true }
    }
    private val writeDispatcher = writeExecutor.asCoroutineDispatcher()
    private val writeRunner = GitCommandRunner(config.commandTimeoutMillis.toLong(), isInteractive = true)

    @Volatile
    private var isClosed = false

    override val repository: WorkspaceVcsRepository = GitWorkspaceRepository(
        historyRunner,
        historyDispatcher,
        locator,
        { isClosed },
        writeRunner,
        writeDispatcher,
    )

    override val snapshot: StateFlow<VcsStatusSnapshot> = snapshotState.asStateFlow()

    init {
        log.debug(
            "[git-status] provider started for {} (maxConcurrent={}, timeout={} ms)",
            workspaceRoot,
            maxConcurrent,
            config.commandTimeoutMillis,
        )
        scope.launch { workerLoop() }
    }

    override fun setVisible(files: Collection<Path>, folders: Collection<Path>) {
        commands.trySend(Command.SetVisible(files.map(::normalized), folders.map(::normalized)))
    }

    override fun setOpenFiles(paths: Collection<Path>, active: Path?) {
        commands.trySend(Command.SetOpenFiles(paths.map(::normalized), active?.let(::normalized)))
    }

    override fun markStale(paths: Collection<Path>) {
        if (paths.isNotEmpty()) commands.trySend(Command.Stale(paths.map(::normalized)))
    }

    override fun invalidateVisible() {
        commands.trySend(Command.Invalidate)
    }

    override fun markRepoStale(repoRoot: Path) {
        commands.trySend(Command.RepoChanged(normalized(repoRoot)))
    }

    override suspend fun baselineContent(file: Path, maxBytes: Int): VcsBaseline {
        if (isClosed) return VcsBaseline.Unavailable
        val path = normalized(file)
        return try {
            runInterruptible(dispatcher) { loadBaseline(path, maxBytes) }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-diff] baseline request rejected; provider closed", e)
            VcsBaseline.Unavailable
        }
    }

    override suspend fun blame(file: Path, contents: String, maxBytes: Int): VcsBlame {
        if (isClosed) return VcsBlame.Unavailable
        val path = normalized(file)
        return try {
            runInterruptible(dispatcher) { loadBlame(path, contents, maxBytes.coerceAtLeast(0)) }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-blame] request rejected; provider closed", e)
            VcsBlame.Unavailable
        }
    }

    override fun fileHistory(file: Path, from: VcsHistoryCursor?, limit: Int): Flow<VcsHistoryEvent> {
        if (isClosed) return flowOf(VcsHistoryEvent.End(VcsHistoryEnd.UNAVAILABLE, null))
        val path = normalized(file)
        return history.stream({ historyTarget(path) }, from, limit)
    }

    override suspend fun commit(repoRoot: Path, commitId: String, path: String): VcsCommit? = onHistoryThread(null) {
        history.commit(normalized(repoRoot), commitId, path)
    }

    override suspend fun commitPatch(
        repoRoot: Path,
        commitId: String,
        parentId: String?,
        paths: List<String>,
        limits: GitDiffConfig,
    ): VcsCommitPatch = onHistoryThread(VcsCommitPatch.Unavailable) {
        history.commitPatch(normalized(repoRoot), commitId, parentId, paths, limits)
    }

    private suspend fun <T> onHistoryThread(unavailable: T, block: () -> T): T {
        if (isClosed || historyRunner.gitExecutable == null) return unavailable
        return try {
            runInterruptible(historyDispatcher) { block() }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-history] request rejected; provider closed", e)
            unavailable
        }
    }

    /** Resolves [path] for a history walk. Runs on the history thread, because finding the repository may run git. */
    private fun historyTarget(path: Path): GitHistoryTarget {
        if (historyRunner.gitExecutable == null) return GitHistoryTarget.Unavailable
        val repoRoot = locator.repoFor(path) ?: return GitHistoryTarget.Unavailable.also {
            log.debug("[git-history] {} is not inside a Git repository", path)
        }
        val snapshot = snapshotState.value
        val status = snapshot.statusOf(path)
        if (status == VcsFileStatus.UNTRACKED || status == VcsFileStatus.ADDED) {
            log.debug("[git-history] {} is {}; no history", path, status)
            return GitHistoryTarget.NotTracked
        }
        val repoInfo = snapshot.repos[repoRoot]
        if (repoInfo != null && repoInfo.headOid == null) return GitHistoryTarget.NotTracked
        val relative = repoRoot.relativize(path).invariantSeparatorsPathString
        if (relative.isEmpty()) return GitHistoryTarget.Unavailable
        return GitHistoryTarget.Ready(repoRoot, relative, repoInfo?.headOid)
    }

    private fun loadBlame(path: Path, contents: String, maxBytes: Int): VcsBlame {
        val startedAt = System.nanoTime()
        val repoRoot = locator.repoFor(path) ?: return VcsBlame.Unavailable.also {
            log.debug("[git-blame] {} is not inside a Git repository", path)
        }
        val fileStatus = snapshotState.value.statusOf(path)
        when (fileStatus) {
            VcsFileStatus.UNTRACKED, VcsFileStatus.ADDED, VcsFileStatus.DELETED -> {
                log.debug("[git-blame] {} has status {}; no committed file to annotate", path, fileStatus)
                return VcsBlame.NotTracked
            }

            VcsFileStatus.MODIFIED, VcsFileStatus.RENAMED, VcsFileStatus.CONFLICTED, null -> Unit
        }
        val repoInfo = snapshotState.value.repos[repoRoot]
        if (repoInfo?.headOid == null && repoInfo != null) {
            log.debug("[git-blame] {} repository has no HEAD commit", repoRoot)
            return VcsBlame.NotTracked
        }

        val bytes = contents.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > maxBytes) {
            log.debug("[git-blame] {} editor contents exceed limit: {} > {} byte(s)", path, bytes.size, maxBytes)
            return VcsBlame.TooLarge
        }
        if (runner.gitExecutable == null) {
            log.debug("[git-blame] git executable unavailable; cannot annotate {}", path)
            return VcsBlame.Unavailable
        }

        val relative = repoRoot.relativize(path).invariantSeparatorsPathString
        val maxOutputBytes = (maxBytes.toLong() * BLAME_OUTPUT_MULTIPLIER + BLAME_OUTPUT_OVERHEAD_BYTES)
            .coerceAtMost(BLAME_MAX_OUTPUT_BYTES.toLong())
            .toInt()
        log.debug("[git-blame] loading live-text blame for {} relative to {}", path, repoRoot)
        val result = when (val outcome = runner.blame(repoRoot, relative, bytes, maxOutputBytes)) {
            is GitBlameOutcome.Content -> try {
                val lines = GitBlamePorcelainParser.parse(outcome.output)
                log.debug("[git-blame] parsed {} annotation line(s) for {}", lines.size, path)
                VcsBlame.Lines(repoRoot, lines)
            } catch (e: IllegalArgumentException) {
                log.warn("[git-blame] could not parse blame output for {}: {}", path, e.message)
                VcsBlame.Unavailable
            }

            GitBlameOutcome.NotInHead -> {
                log.debug("[git-blame] {} is not present in HEAD", path)
                VcsBlame.NotTracked
            }

            GitBlameOutcome.TooLarge -> {
                log.debug("[git-blame] blame output for {} exceeded {} byte(s)", path, maxOutputBytes)
                VcsBlame.TooLarge
            }

            is GitBlameOutcome.Failed -> {
                if (outcome.failure.kind != GitFailure.Kind.CANCELLED) {
                    log.warn("[git-blame] could not annotate {} [{}]: {}", path, outcome.failure.kind.id, outcome.failure.detail)
                }
                VcsBlame.Unavailable
            }
        }
        log.debug(
            "[git-blame] {}: {} line(s) for {} in {} ms",
            path,
            (result as? VcsBlame.Lines)?.run { lines.size } ?: 0,
            result.javaClass.simpleName,
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        return result
    }

    private fun loadBaseline(path: Path, maxBytes: Int): VcsBaseline {
        val startedAt = System.nanoTime()
        val repoRoot = locator.repoFor(path) ?: return VcsBaseline.Unavailable.also {
            log.debug("[git-diff] {} is not inside a repository; no baseline", path)
        }
        val snapshot = snapshotState.value
        val status = snapshot.statusOf(path)
        if (status == VcsFileStatus.UNTRACKED || status == VcsFileStatus.ADDED) {
            log.debug("[git-diff] {} is {}; no committed version", path, status)
            return VcsBaseline.NotTracked
        }
        val repoInfo = snapshot.repos[repoRoot]
        if (repoInfo != null && repoInfo.headOid == null) {
            log.debug("[git-diff] {} has no commits yet; no baseline for {}", repoRoot, path)
            return VcsBaseline.NotTracked
        }
        val key = repoInfo?.headOid?.let { BaselineKey(path, it, maxBytes) }
        key?.let { baselineCache.get(it) }?.let { cached ->
            log.debug("[git-diff] baseline for {} from cache (HEAD {})", path, key.headOid.take(SHORT_OID))
            return cached
        }
        if (runner.gitExecutable == null) return VcsBaseline.Unavailable
        val relative = repoRoot.relativize(path).invariantSeparatorsPathString
        val result = when (val outcome = runner.headBlob(repoRoot, relative, maxBytes)) {
            is GitBlobOutcome.Content -> when {
                outcome.bytes.looksBinary() -> VcsBaseline.Binary
                else -> VcsBaseline.Text(String(outcome.bytes, Charsets.UTF_8), repoInfo?.headOid)
            }

            GitBlobOutcome.NotInHead -> VcsBaseline.NotTracked

            GitBlobOutcome.TooLarge -> VcsBaseline.TooLarge

            is GitBlobOutcome.Failed -> {
                if (outcome.failure.kind != GitFailure.Kind.CANCELLED) {
                    log.warn("[git-diff] could not read HEAD version of {} [{}]: {}", path, outcome.failure.kind.id, outcome.failure.detail)
                }
                reportBaselineFailure(repoRoot, outcome.failure)
                return VcsBaseline.Unavailable
            }
        }
        if (key != null) baselineCache.put(key, result)
        log.debug(
            "[git-diff] baseline for {}: {}{} in {} ms",
            path,
            result.javaClass.simpleName,
            (result as? VcsBaseline.Text)?.let { " (${it.content.length} char(s))" }.orEmpty(),
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        return result
    }

    override fun close() {
        isClosed = true
        baselineCache.clear()
        history.clear()
        log.debug("[git-status] provider closing for {} ({} batch(es) running)", workspaceRoot, runningBatches)
        commands.close()
        gitDirWatcher.close()
        scope.cancel()
        runner.killAll()
        historyRunner.killAll()
        writeRunner.killAll()
        dispatcher.close()
        historyDispatcher.close()
        writeDispatcher.close()
    }

    private suspend fun workerLoop() {
        try {
            for (command in commands) {
                apply(command)
                while (true) {
                    apply(commands.tryReceive().getOrNull() ?: break)
                }
                // First real work: find git off the UI thread. Without git the provider stays empty.
                val isAvailable = isGitAvailable ?: resolveGit()
                if (!isAvailable) continue
                val batches = scheduler.nextBatches(maxConcurrent - runningBatches)
                batches.forEach { batch ->
                    runningBatches++
                    log.debug(
                        "[git-status] queued batch: repo={}, {} path(s), running {}/{}",
                        batch.repoRoot,
                        batch.paths.size,
                        runningBatches,
                        maxConcurrent,
                    )
                    scope.launch {
                        val failure = runCatching { execute(batch) }
                            .getOrElse { error ->
                                log.warn("[git-status] batch for {} crashed", batch.repoRoot, error)
                                GitFailure(GitFailure.Kind.CRASHED, "${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                            }
                        commands.trySend(Command.Completed(batch, failure))
                    }
                }
                if (batches.isEmpty() && runningBatches == 0) log.debug("[git-status] idle: {}", scheduler.describe())
            }
            log.debug("[git-status] worker stopped for {}", workspaceRoot)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("[git-status] worker died for {}; the tree stops updating until the workspace is reopened", workspaceRoot, e)
        }
    }

    private fun resolveGit(): Boolean {
        val git = runner.gitExecutable
        if (git != null) {
            log.debug("[git-status] using git at {}", git)
        } else {
            log.warn("[git-status] git executable not found; no git decorations for {}", workspaceRoot)
        }
        return (git != null).also { isGitAvailable = it }
    }

    private fun apply(command: Command) {
        when (command) {
            is Command.SetVisible -> {
                log.debug("[git-status] visible rows: {} file(s), {} folder(s)", command.files.size, command.folders.size)
                scheduler.setVisible(command.files, command.folders)
            }

            is Command.SetOpenFiles -> {
                log.debug("[git-status] open tabs: {} file(s), active={}", command.paths.size, command.active)
                scheduler.setOpenFiles(command.paths, command.active)
            }

            is Command.Stale -> {
                log.debug("[git-status] file events: {} path(s) changed, e.g. {}", command.paths.size, command.paths.sample())
                command.paths.forEach { path ->
                    when (path.name) {
                        GitRepoLocator.GIT_DIR_NAME -> locator.invalidate()
                        GITIGNORE -> locator.repoFor(path)?.let(scheduler::markRepoStale)
                    }
                    scheduler.markStale(path)
                }
            }

            is Command.RepoChanged -> {
                log.debug("[git-status] .git index/HEAD changed in {}; re-checking that repository", command.repoRoot)
                scheduler.markRepoStale(command.repoRoot)
            }

            Command.Invalidate -> {
                log.debug("[git-status] invalidate (window focus or refresh): re-checking everything visible")
                locator.invalidate()
                scheduler.invalidateAll()
            }

            is Command.Completed -> {
                runningBatches--
                val failure = command.failure
                log.debug("[git-status] batch finished: repo={}, success={}", command.batch.repoRoot, failure == null)
                val isPausedNow = scheduler.complete(command.batch, success = failure == null, failure = failure)
                if (isPausedNow && failure != null) reportPaused(command.batch.repoRoot, failure)
            }
        }
    }

    /** Runs one batch; returns null on success, or why it failed. */
    private fun execute(batch: GitStatusScheduler.Batch): GitFailure? {
        val pathspecs = batch.paths.map { pathspecOf(batch.repoRoot, it) }
        log.debug("[git-status] git status in {} for {} pathspec(s), e.g. {}", batch.repoRoot, pathspecs.size, pathspecs.sample())
        val startedAt = System.nanoTime()
        val output = when (val outcome = runner.status(batch.repoRoot, pathspecs)) {
            is GitOutcome.Success -> outcome.output

            is GitOutcome.Failure -> {
                log.warn("[git-status] git status failed in {} [{}]; it will be retried", batch.repoRoot, outcome.failure.kind.id)
                return outcome.failure
            }
        }
        val parsed = GitPorcelainV2Parser.parse(output)
        val snapshot = store.apply(batch.repoRoot, batch.paths, parsed)
        snapshotState.value = snapshot
        log.debug(
            "[git-status] status of {}: branch={}, {} changed entr(ies), e.g. {}; {} ms",
            batch.repoRoot,
            parsed.branch,
            parsed.entries.size,
            parsed.entries.sample { "${it.status} ${it.path}" },
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        log.debug(
            "[git-status] snapshot published: {} changed file(s), {} untracked folder(s), {} dirty folder(s), {} repo(s)",
            snapshot.files.size,
            snapshot.untrackedFolders.size,
            snapshot.dirtyFolders.size,
            snapshot.repos.size,
        )
        gitDirWatcher.register(batch.repoRoot)
        return null
    }

    /**
     * Reports one representative error per failure kind for this app run.
     * [Analytics.track] is a no-op unless telemetry is enabled; error text is redacted before
     * it is queued, and the repository path is replaced explicitly.
     */
    private fun reportPaused(repoRoot: Path, failure: GitFailure) {
        if (failure.kind == GitFailure.Kind.CANCELLED || !reportedFailureKinds.add(failure.kind)) return
        Analytics.track(
            AnalyticsEvent.ERROR_OCCURRED,
            mapOf(
                "error_type" to "git_status_failed",
                "error_class" to failure.kind.id,
                "error_excerpt" to redactErrorText(failure.detail.replace(repoRoot.toString(), "[repo]")),
            ),
        )
    }

    private fun reportBaselineFailure(repoRoot: Path, failure: GitFailure) {
        if (failure.kind == GitFailure.Kind.CANCELLED || !reportedDiffFailureKinds.add(failure.kind)) return
        Analytics.track(
            AnalyticsEvent.ERROR_OCCURRED,
            mapOf(
                "error_type" to "git_diff_failed",
                "error_class" to failure.kind.id,
                "error_excerpt" to redactErrorText(failure.detail.replace(repoRoot.toString(), "[repo]")),
            ),
        )
    }

    private data class BaselineKey(val path: Path, val headOid: String, val maxBytes: Int)

    /** Small LRU of committed file versions; a commit id never changes content, so entries never go stale. */
    private class BaselineCache(capacity: Int) {
        private val entries = object : LinkedHashMap<BaselineKey, VcsBaseline>(capacity, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BaselineKey, VcsBaseline>?) = size > capacity
        }

        @Synchronized
        fun get(key: BaselineKey): VcsBaseline? = entries[key]

        @Synchronized
        fun put(key: BaselineKey, value: VcsBaseline) {
            entries[key] = value
        }

        @Synchronized
        fun clear() = entries.clear()
    }

    private sealed interface Command {
        data class SetVisible(val files: List<Path>, val folders: List<Path>) : Command
        data class SetOpenFiles(val paths: List<Path>, val active: Path?) : Command
        data class Stale(val paths: List<Path>) : Command
        data class RepoChanged(val repoRoot: Path) : Command
        data object Invalidate : Command
        data class Completed(val batch: GitStatusScheduler.Batch, val failure: GitFailure?) : Command
    }

    internal companion object {
        private const val GITIGNORE = ".gitignore"

        private const val LOG_SAMPLE_SIZE = 5
        private const val BASELINE_CACHE_SIZE = 16
        private const val HISTORY_THREADS = 2
        private const val LOAD_FACTOR = 0.75f
        private const val SHORT_OID = 8
        private const val BINARY_PROBE_BYTES = 8_000
        private const val BLAME_OUTPUT_MULTIPLIER = 8L
        private const val BLAME_OUTPUT_OVERHEAD_BYTES = 1_048_576L
        private const val BLAME_MAX_OUTPUT_BYTES = 64 * 1024 * 1024
        private val reportedFailureKinds = ConcurrentHashMap.newKeySet<GitFailure.Kind>()
        private val reportedDiffFailureKinds = ConcurrentHashMap.newKeySet<GitFailure.Kind>()

        private fun normalized(path: Path): Path = path.toAbsolutePath().normalize()

        /** Same heuristic as git: a NUL byte near the start means binary. */
        private fun ByteArray.looksBinary(): Boolean {
            val end = minOf(size, BINARY_PROBE_BYTES)
            for (i in 0 until end) if (this[i] == 0.toByte()) return true
            return false
        }

        /** The first few items, for log lines. */
        private fun <T : Any> List<T>.sample(label: (T) -> String = { it.toString() }): String = take(LOG_SAMPLE_SIZE).joinToString(prefix = "[", postfix = if (size > LOG_SAMPLE_SIZE) ", …]" else "]", transform = label)

        /** Literal pathspec relative to [repoRoot], so names containing `*`, `?` or `[` are not treated as globs. */
        fun pathspecOf(repoRoot: Path, path: Path): String {
            val relative = repoRoot.relativize(path).invariantSeparatorsPathString
            return if (relative.isEmpty()) "." else ":(literal)$relative"
        }
    }
}
