/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.changes.domain.AgentFileChange
import io.askimo.core.agent.changes.domain.RestoreResult
import io.askimo.core.agent.changes.service.FileDigests
import io.askimo.core.agent.changes.service.WorkspaceChangeTracker
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.vcs.diff.LineDiff
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceUserWrites
import io.askimo.ui.agent.run.model.AgentChangeDiff
import io.askimo.ui.agent.run.model.AgentChangeEntry
import io.askimo.ui.agent.run.model.AgentChangeProblem
import io.askimo.ui.agent.run.model.AgentChangeReviewState
import io.askimo.ui.agent.run.model.AgentChangeStatus
import io.askimo.ui.agent.run.model.AgentHunkKey
import io.askimo.ui.agent.run.model.AgentInlineDiff
import io.askimo.ui.agent.run.model.decodeAgentChangeText
import io.askimo.ui.agent.run.model.mergeAgentChanges
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

/** What the review needs from the open editor documents. */
internal interface AgentChangeDocuments {
    fun hasUnsavedEdits(file: File): Boolean

    /** Shows the file as it is on disk again, after a restore. */
    suspend fun reload(file: File)
}

private object WorkspaceAgentChangeDocuments : AgentChangeDocuments {
    override fun hasUnsavedEdits(file: File): Boolean = AgentWorkspaceDocumentSessions.find(file.path)?.run { state.value.isDirty } == true

    override suspend fun reload(file: File) {
        AgentWorkspaceDocumentSessions.find(file.path)?.reloadFromDisk()
    }
}

/**
 * The review of the files agents changed in one workspace. Each turn is wrapped in [beginTurn] and
 * [finishTurn]; the changed files stay listed across the turns of a conversation until the user accepts or
 * denies them. [startConversation] and [close] forget them and leave the files as they are on disk.
 *
 * While a turn runs, [watch] lists its changes so far and keeps them current. In Autopilot the changes are
 * accepted at once and can be undone until the next turn starts. Deny is refused while a turn runs. State changes are published under a lock, so a slow operation can't
 * overwrite a newer state.
 */
internal class AgentChangeReview(
    workDir: File,
    private val createTracker: (Path) -> WorkspaceChangeTracker? = DEFAULT_TRACKER_FACTORY,
    private val documents: AgentChangeDocuments = WorkspaceAgentChangeDocuments,
) {
    private val log = logger<AgentChangeReview>()
    private val root: File = workDir.absoluteFile.normalize()
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(AgentChangeReviewState())

    @Volatile
    private var tracker: WorkspaceChangeTracker? = null

    @Volatile
    private var isClosed = false

    /** Bumped by [startConversation]; a turn begun before it doesn't add its changes. */
    private val conversation = AtomicLong()

    /** The conversation the listed entries belong to. Guarded by [mutex]. */
    private var entriesConversation = 0L

    /**
     * The turn whose changes are shown live, with the entries listed when it began. Every refresh and the
     * turn's end rebuild the list from [RunningTurn.startEntries], so a file the agent puts back mid-turn
     * leaves the list again. Guarded by [mutex].
     */
    private var running: RunningTurn? = null

    private class RunningTurn(
        val handle: TurnHandle,
        var startEntries: List<AgentChangeEntry>,
        /** Files accepted during the turn, with the content they had then; hidden until the agent changes them again. */
        val accepted: MutableMap<String, String?> = mutableMapOf(),
    )

    val state: StateFlow<AgentChangeReviewState> = mutableState

    /** One turn's baseline; `null` when tracking is off or failed. */
    class TurnHandle internal constructor(
        internal val baseline: WorkspaceChangeTracker.TurnBaseline?,
        internal val userWriteMark: Long,
        internal val isTrackingEnabled: Boolean,
        internal val conversation: Long,
    )

    suspend fun beginTurn(): TurnHandle {
        val turnConversation = conversation.get()
        val tracker = mutex.withLock {
            val current = currentStateLocked()
            mutableState.value = current.copy(
                entries = current.entries.filter { it.status != AgentChangeStatus.AUTO_ACCEPTED },
                isTurnRunning = true,
                problem = null,
            )
            if (isClosed) {
                null
            } else {
                tracker ?: guarded("start tracking") { withContext(Dispatchers.IO) { createTracker(root.toPath()) } }.also { tracker = it }
            }
        }
        val mark = AgentWorkspaceUserWrites.mark()
        val baseline = tracker?.let { guarded("snapshot the workspace") { it.begin() } }
        val handle = TurnHandle(baseline, mark, isTrackingEnabled = tracker != null, conversation = turnConversation)
        if (baseline != null) {
            mutex.withLock {
                if (turnConversation == entriesConversation) running = RunningTurn(handle, currentStateLocked().entries)
            }
        }
        return handle
    }

    /**
     * Lists the running turn's changes so far, as if it had finished in [mode]. Does nothing once the turn
     * finished or when its baseline is missing.
     */
    suspend fun refresh(handle: TurnHandle, mode: AgentMode?) {
        val baseline = handle.baseline ?: return
        val tracker = mutex.withLock { tracker.takeIf { running?.handle === handle } } ?: return
        val result = guarded("list changed files") { tracker.finish(baseline) } ?: return
        mutex.withLock {
            val turn = running?.takeIf { it.handle === handle } ?: return
            val current = currentStateLocked()
            val entries = mergeTurn(turn, result.changes, mode, tracker)
            log.debug("[agent-changes] turn running: {} changed, {} in review", result.changes.size, entries.size)
            mutableState.value = current.copy(entries = entries, untrackedAreas = result.untrackedAreas)
        }
    }

    /**
     * Refreshes the running turn's changes in [scope]: [LIVE_REFRESH_DELAY_MS] after each [TurnWatch.onActivity] (an
     * agent tool call) and at least every [LIVE_REFRESH_INTERVAL_MS]. [mode] gives the mode the turn runs in now.
     */
    fun watch(handle: TurnHandle, scope: CoroutineScope, mode: () -> AgentMode?): TurnWatch {
        val activity = Channel<Unit>(Channel.CONFLATED)
        val job = if (handle.baseline == null) {
            null
        } else {
            scope.launch {
                while (isActive) {
                    val _ = withTimeoutOrNull(LIVE_REFRESH_INTERVAL_MS.milliseconds) { activity.receive() }
                    delay(LIVE_REFRESH_DELAY_MS.milliseconds)
                    val started = System.nanoTime()
                    refresh(handle, mode())
                    // A slow workspace is scanned less often, so the refresh never takes most of the agent's time.
                    delay((System.nanoTime() - started).nanoseconds * 2)
                }
            }
        }
        return TurnWatch(activity, job)
    }

    /** Live refresh of one turn; [stop] it before [finishTurn]. */
    class TurnWatch internal constructor(private val activity: Channel<Unit>, private val job: Job?) {
        fun onActivity() {
            val _ = activity.trySend(Unit)
        }

        suspend fun stop() {
            job?.cancelAndJoin()
        }
    }

    /**
     * Forgets every listed change for a new or re-opened conversation; the files stay as they are on disk.
     * A turn still running from the previous conversation finishes without adding its changes.
     */
    fun startConversation(scope: CoroutineScope): Job {
        // Bumped at once, so a turn sent right after this belongs to the new conversation.
        conversation.incrementAndGet()
        return scope.launch { mutex.withLock { mutableState.value = currentStateLocked() } }
    }

    /** The state with the entries of an earlier conversation dropped. Call with [mutex] held. */
    private fun currentStateLocked(): AgentChangeReviewState {
        val current = mutableState.value
        val latest = conversation.get()
        if (entriesConversation == latest) return current
        log.debug("[agent-changes] new conversation: {} unreviewed changes left on disk", current.entries.size)
        entriesConversation = latest
        running = null
        return current.copy(
            entries = emptyList(),
            untrackedAreas = emptyList(),
            isTrackingUnavailable = false,
            denyAfterTurn = emptySet(),
            isDenyAllAfterTurn = false,
            problem = null,
        )
    }

    /**
     * Adds the turn's changes; [mode] is the mode the turn really ran in. Then puts back the files
     * [denyAfterTurn] queued while the turn ran.
     */
    suspend fun finishTurn(handle: TurnHandle, mode: AgentMode?) {
        recordTurnEnd(handle, mode)
        denyQueued()
    }

    /**
     * Queues [path], or every listed file when `null`, to be put back as soon as the running turn ends; the
     * caller stops the agent. Returns `false` when no turn runs, so the caller denies at once instead.
     */
    suspend fun denyAfterTurn(path: String?): Boolean = mutex.withLock {
        val current = mutableState.value
        if (current.isTurnRunning) {
            mutableState.value = if (path == null) {
                current.copy(isDenyAllAfterTurn = true, problem = null)
            } else {
                current.copy(denyAfterTurn = current.denyAfterTurn + path, problem = null)
            }
            log.debug("[agent-changes] deny after the turn: {}", path ?: "all")
        }
        current.isTurnRunning
    }

    private suspend fun denyQueued() {
        val (paths, isAll) = mutex.withLock {
            val current = mutableState.value
            if (current.isTurnRunning || (current.denyAfterTurn.isEmpty() && !current.isDenyAllAfterTurn)) return
            mutableState.value = current.copy(denyAfterTurn = emptySet(), isDenyAllAfterTurn = false)
            current.denyAfterTurn to current.isDenyAllAfterTurn
        }
        if (isAll) denyAll() else paths.forEach { deny(it) }
    }

    private suspend fun recordTurnEnd(handle: TurnHandle, mode: AgentMode?) {
        val tracker = mutex.withLock { tracker }
        val result = handle.baseline?.let { baseline -> tracker?.let { guarded("list changed files") { it.finish(baseline) } } }
        mutex.withLock {
            val current = currentStateLocked()
            val turn = running?.takeIf { it.handle === handle }
            if (turn != null) running = null
            if (handle.conversation != entriesConversation) {
                mutableState.value = current.copy(isTurnRunning = false)
                return
            }
            if (result == null || tracker == null) {
                mutableState.value = current.copy(
                    entries = turn?.startEntries ?: current.entries,
                    isTurnRunning = false,
                    untrackedAreas = emptyList(),
                    isTrackingUnavailable = handle.isTrackingEnabled,
                )
                return
            }
            val entries = if (turn != null) {
                mergeTurn(turn, result.changes, mode, tracker)
            } else {
                mergeAgentChanges(current.entries, result.changes, mode, handle, tracker)
            }
            log.debug("[agent-changes] turn finished: {} changed, {} in review", result.changes.size, entries.size)
            mutableState.value = current.copy(
                entries = entries,
                untrackedAreas = result.untrackedAreas,
                isTrackingUnavailable = false,
                isTurnRunning = false,
            )
        }
    }

    suspend fun accept(path: String) {
        val isAccepted = mutex.withLock {
            val current = mutableState.value
            val entry = current.entry(path)?.takeIf { !current.isDenying(path) }
            if (entry != null) {
                forgetInRunningTurn(listOf(entry))
                mutableState.value = current.copy(entries = current.entries.filterNot { it.path == path }, problem = null)
            }
            entry != null
        }
        if (isAccepted) trackReview(ACTION_ACCEPT)
    }

    suspend fun acceptAll() {
        val isAccepted = mutex.withLock {
            val current = mutableState.value
            val (remaining, accepted) = current.entries.partition { current.isDenying(it.path) }
            forgetInRunningTurn(accepted)
            mutableState.value = current.copy(entries = remaining, problem = null)
            remaining.size < current.entries.size
        }
        if (isAccepted) trackReview(ACTION_ACCEPT_ALL)
    }

    /**
     * Puts [path] back as it was before the agent changed it. Refused while a turn runs or while the file has
     * unsaved edits; unless [force], also when the file changed after the review recorded it.
     */
    suspend fun deny(path: String, force: Boolean = false) {
        val status = mutableState.value.entry(path)?.status
        if (restore(path, force)) trackReview(if (status == AgentChangeStatus.AUTO_ACCEPTED) ACTION_UNDO else ACTION_DENY)
    }

    /** Whether [path] was put back. */
    private suspend fun restore(path: String, force: Boolean): Boolean {
        val entry = mutex.withLock {
            val current = mutableState.value
            val entry = current.entry(path)?.takeIf { current.canDeny && path !in current.busyPaths } ?: return false
            mutableState.value = current.copy(busyPaths = current.busyPaths + path, problem = null)
            entry
        }
        var problem: AgentChangeProblem? = null
        var isRestored = false
        try {
            val file = File(root, path)
            if (documents.hasUnsavedEdits(file)) {
                problem = AgentChangeProblem.UnsavedEdits(path)
                return false
            }
            val tracker = mutex.withLock { tracker }
            when (val result = tracker?.restore(entry.change, force) ?: RestoreResult.Failed("No snapshot")) {
                RestoreResult.Restored -> {
                    isRestored = true
                    documents.reload(file)
                }

                RestoreResult.ChangedSinceReview -> problem = AgentChangeProblem.ChangedSinceReview(path)

                is RestoreResult.Failed -> problem = AgentChangeProblem.RestoreFailed(path, result.message)
            }
        } finally {
            mutex.withLock {
                val current = mutableState.value
                mutableState.value = current.copy(
                    entries = if (isRestored) current.entries.filterNot { it.path == path } else current.entries,
                    busyPaths = current.busyPaths - path,
                    problem = problem?.takeIf { current.entry(path) != null } ?: current.problem,
                )
            }
        }
        return isRestored
    }

    /** Denies every file; those that can't be restored stay listed, and the last problem is shown. */
    suspend fun denyAll() {
        var isAnyRestored = false
        mutableState.value.entries.map { it.path }.forEach { if (restore(it, force = false)) isAnyRestored = true }
        if (isAnyRestored) trackReview(ACTION_DENY_ALL)
    }

    suspend fun dismissProblem() = mutex.withLock {
        mutableState.value = mutableState.value.copy(problem = null)
    }

    /** The bytes of [change]'s file before the agent changed it, or `null` when too large or unavailable. */
    suspend fun baselineBytes(change: AgentFileChange, maxBytes: Long): ByteArray? {
        val baseline = change.baseline ?: return ByteArray(0)
        val tracker = mutex.withLock { tracker } ?: return null
        return tracker.readSnapshot(baseline, maxBytes)
    }

    /** The diff of [path] from before the agent changed it to now. */
    suspend fun loadDiff(path: String): AgentChangeDiff {
        val entry = mutableState.value.entry(path) ?: return AgentChangeDiff.Unavailable
        val maxBytes = AppConfig.editor.maxEditableFileSizeKb * 1024L
        val before = baselineBytes(entry.change, maxBytes) ?: return AgentChangeDiff.Unavailable
        val file = fileOf(path)
        val after = withContext(Dispatchers.IO) {
            when {
                !file.exists() -> ByteArray(0)
                file.length() > maxBytes -> null
                else -> file.readBytes()
            }
        } ?: return AgentChangeDiff.TooLarge
        val beforeText = decodeAgentChangeText(before) ?: return AgentChangeDiff.Binary
        val afterText = decodeAgentChangeText(after) ?: return AgentChangeDiff.Binary
        val limits = AppConfig.gitDiff
        val diff = withContext(Dispatchers.Default) {
            LineDiff.computeUnified(
                baseline = beforeText,
                current = afterText,
                oldFileName = "a/$path",
                newFileName = "b/$path",
                maxPatchChars = limits.maxPatchBytes,
                maxPatchLines = limits.maxPatchLines,
                maxEdits = limits.maxEditSteps,
            )
        } ?: return AgentChangeDiff.TooLarge
        return if (diff.changes.isEmpty()) AgentChangeDiff.NoChanges else AgentChangeDiff.Ready(diff)
    }

    /**
     * The agent's change to [path] as line hunks against [currentText], the editor's text with its unsaved edits,
     * or against the file on disk when `null`.
     */
    suspend fun inlineDiff(path: String, currentText: String? = null): AgentInlineDiff {
        val entry = mutableState.value.entry(path) ?: return AgentInlineDiff.Unavailable
        val (diff, text) = allHunks(entry, currentText)
        if (diff !is AgentInlineDiff.Ready) return diff
        return AgentInlineDiff.Ready(diff.hunks.filterNot { AgentHunkKey.of(it, text) in entry.keptHunks })
    }

    /**
     * Keeps one part of the agent's change to [path], found in the editor's [currentText]: the editor stops showing it.
     * Keeping the last part left accepts the file.
     */
    suspend fun keepHunk(path: String, hunk: LineHunk, currentText: String) {
        val key = AgentHunkKey.of(hunk, currentText)
        val entry = mutex.withLock {
            val current = mutableState.value
            val entry = current.entry(path)?.takeIf { !current.isDenying(path) } ?: return
            val kept = entry.copy(keptHunks = entry.keptHunks + key)
            mutableState.value = current.copy(entries = current.entries.map { if (it.path == path) kept else it })
            kept
        }
        val (all, text) = allHunks(entry, currentText)
        if (all is AgentInlineDiff.Ready && all.hunks.all { AgentHunkKey.of(it, text) in entry.keptHunks }) accept(path)
    }

    /**
     * Catches up with the user's own edit of [path] in the editor after undoing part of the agent's change there: the
     * file leaves the review when it is back as it was, or the review records its new content so a later Deny doesn't
     * ask before overwriting it. Does nothing while a turn runs, when the agent may be writing the file too.
     */
    suspend fun settle(path: String) {
        val entry = mutableState.value.takeIf { !it.isTurnRunning }?.entry(path) ?: return
        val (diff, _) = allHunks(entry, currentText = null)
        if (diff !is AgentInlineDiff.Ready) return
        val digest = withContext(Dispatchers.IO) { FileDigests.of(fileOf(path).toPath()) }
        mutex.withLock {
            val current = mutableState.value
            if (current.isTurnRunning || current.entry(path) != entry) return
            val entries = if (diff.hunks.isEmpty()) {
                log.debug("[agent-changes] {} is back as it was before the agent", path)
                current.entries.filterNot { it.path == path }
            } else {
                current.entries.map { if (it.path == path) it.copy(change = it.change.copy(currentDigest = digest)) else it }
            }
            mutableState.value = current.copy(entries = entries)
        }
    }

    /** Every part of [entry]'s change against [currentText], or the file on disk, with the text it was diffed against. */
    private suspend fun allHunks(entry: AgentChangeEntry, currentText: String?): Pair<AgentInlineDiff, String> {
        val path = entry.path
        val maxBytes = AppConfig.editor.maxEditableFileSizeKb * 1024L
        val before = baselineBytes(entry.change, maxBytes) ?: return AgentInlineDiff.Unavailable to ""
        val beforeText = decodeAgentChangeText(before) ?: return AgentInlineDiff.Binary to ""
        val afterText = currentText ?: run {
            val file = fileOf(path)
            val after = withContext(Dispatchers.IO) {
                when {
                    !file.exists() -> ByteArray(0)
                    file.length() > maxBytes -> null
                    else -> file.readBytes()
                }
            } ?: return AgentInlineDiff.TooLarge to ""
            decodeAgentChangeText(after) ?: return AgentInlineDiff.Binary to ""
        }
        val hunks = withContext(Dispatchers.Default) {
            LineDiff.computeHunks(beforeText, afterText, maxEdits = AppConfig.gitDiff.maxEditSteps)
        } ?: return AgentInlineDiff.TooLarge to afterText
        return AgentInlineDiff.Ready(hunks) to afterText
    }

    fun fileOf(path: String): File = File(root, path)

    /** [file]'s workspace-relative path with `/`, or `null` when it is outside the workspace. */
    fun pathOf(file: File): String? {
        val absolute = file.absoluteFile.normalize()
        if (!absolute.path.startsWith(root.path + File.separator)) return null
        return absolute.relativeTo(root).invariantSeparatorsPath
    }

    /** Forgets the review and deletes its snapshots; the files stay as they are. Does not wait for the deletion. */
    fun close() {
        isClosed = true
        val tracker = tracker ?: return
        this.tracker = null
        Thread({ tracker.close() }, "agent-changes-close").apply { isDaemon = true }.start()
    }

    /** The entries of [turn] with its [changes] so far; call with [mutex] held. */
    private suspend fun mergeTurn(turn: RunningTurn, changes: List<AgentFileChange>, mode: AgentMode?, tracker: WorkspaceChangeTracker): List<AgentChangeEntry> {
        val visible = changes.filterNot { change -> turn.accepted.containsKey(change.path) && turn.accepted[change.path] == change.currentDigest }
        return mergeAgentChanges(turn.startEntries, visible, mode, turn.handle, tracker)
    }

    private suspend fun mergeAgentChanges(
        existing: List<AgentChangeEntry>,
        changes: List<AgentFileChange>,
        mode: AgentMode?,
        handle: TurnHandle,
        tracker: WorkspaceChangeTracker,
    ): List<AgentChangeEntry> = mergeAgentChanges(
        existing = existing,
        changes = changes,
        status = if (mode == AgentMode.AUTOPILOT) AgentChangeStatus.AUTO_ACCEPTED else AgentChangeStatus.PENDING,
        isUnexpected = mode?.isReadOnly == true,
        userFingerprints = userFingerprintsSince(handle.userWriteMark),
        isBackToBaseline = { change -> isBackToBaseline(tracker, change) },
    )

    /** Keeps the running turn's list in step with an Accept of [accepted]; call with [mutex] held. */
    private fun forgetInRunningTurn(accepted: List<AgentChangeEntry>) {
        val turn = running ?: return
        val paths = accepted.map { it.path }.toSet()
        turn.startEntries = turn.startEntries.filterNot { it.path in paths }
        accepted.forEach { turn.accepted[it.path] = it.change.currentDigest }
    }

    private suspend fun isBackToBaseline(tracker: WorkspaceChangeTracker, change: AgentFileChange): Boolean {
        val baseline = change.baseline ?: return false
        return tracker.digestOf(baseline) == change.currentDigest
    }

    private fun userFingerprintsSince(mark: Long): Map<String, String> {
        val rootPrefix = root.path + File.separator
        return AgentWorkspaceUserWrites.fingerprintsSince(mark)
            .filterKeys { it.startsWith(rootPrefix) }
            .mapKeys { (path, _) -> path.removePrefix(rootPrefix).replace(File.separatorChar, '/') }
    }

    /** Runs [block]; a failure is logged and gives `null` so the turn itself is never failed by tracking. */
    private suspend fun <T> guarded(action: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        log.warn("[agent-changes] could not {}", action, e)
        null
    } catch (e: IllegalStateException) {
        log.warn("[agent-changes] could not {}", action, e)
        null
    }

    private fun trackReview(action: String) {
        Analytics.track(AnalyticsEvent.AGENT_CHANGES_REVIEWED, mapOf("review_action" to action))
    }

    companion object {
        private const val ACTION_ACCEPT = "accept"
        private const val ACTION_ACCEPT_ALL = "accept_all"
        private const val ACTION_DENY = "deny"
        private const val ACTION_DENY_ALL = "deny_all"
        private const val ACTION_UNDO = "undo"
        private const val LIVE_REFRESH_DELAY_MS = 2_000
        private const val LIVE_REFRESH_INTERVAL_MS = 10_000

        val DEFAULT_TRACKER_FACTORY: (Path) -> WorkspaceChangeTracker? = { workspace ->
            if (AppConfig.agentChanges.isEnabled) WorkspaceChangeTracker.create(workspace) else null
        }
    }
}
