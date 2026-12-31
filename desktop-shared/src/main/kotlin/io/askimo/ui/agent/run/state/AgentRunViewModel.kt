/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentAttachmentPrompt
import io.askimo.core.agent.AgentCancelledException
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentPermissionGate
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentUsage
import io.askimo.core.agent.AgentWarning
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.ExternalAgentLoader
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.agent.resolveEffectiveMode
import io.askimo.core.chat.TitleGenerator
import io.askimo.core.chat.domain.SESSION_TITLE_MAX_LENGTH
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.chat.dto.appendDeduped
import io.askimo.core.chat.dto.collapsedEffectiveTools
import io.askimo.core.chat.dto.grouped
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.AgentRunTitleUpdatedEvent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.user.AgentFailureOperation
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.run.model.agentFailureEvent
import io.askimo.ui.agent.run.model.agentModeLabelKey
import io.askimo.ui.agent.run.model.buildAgenticSystemPrompt
import io.askimo.ui.agent.run.model.isAuthenticationRequired
import io.askimo.ui.agent.run.model.mergeAskimoSlashEntries
import io.askimo.ui.agent.run.model.resolveSendableAttachments
import io.askimo.ui.agent.run.model.skillsExplicitlyInvoked
import io.askimo.ui.common.OrderedEventQueue
import io.askimo.ui.common.preferences.ApplicationPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private val log = currentFileLogger()

/** Ensures a (possibly empty) streaming AI placeholder message exists, so tool/thinking chips can render before the first token arrives. */
private fun List<AgentTurnMessageDTO>.ensureStreamingAiMessage(): List<AgentTurnMessageDTO> {
    if (any { !it.isUser && it.id == null }) return this
    return this + AgentTurnMessageDTO(id = null, content = "", isUser = false, timestamp = null)
}

/** Finalizes the trailing streaming AI message: assigns a stable id and marks failure/content/usage. */
private fun List<AgentTurnMessageDTO>.finalizeStreamingAiMessage(
    finalContent: String,
    isFailed: Boolean,
    usage: AgentUsage? = null,
    messageId: String = "ai-${System.nanoTime()}",
    isCancelled: Boolean = false,
): List<AgentTurnMessageDTO> {
    val idx = indexOfLast { !it.isUser && it.id == null }
    if (idx < 0) return this
    val updated = this[idx].copy(
        id = messageId,
        content = finalContent,
        timestamp = Clock.System.now(),
        // A cancelled turn is never also "failed" — it's a deliberate user action, not an
        // error, and should render with a neutral "Cancelled" label instead of the retry icon.
        isFailed = isFailed && !isCancelled,
        isCancelled = isCancelled,
        inputTokens = usage?.inputTokens,
        outputTokens = usage?.outputTokens,
        totalTokens = usage?.totalTokens,
        durationMs = usage?.durationMs,
    )
    return toMutableList().also { it[idx] = updated }
}

/**
 * ViewModel backing `agenticRunArea` — owns agent selection, the live conversation
 * transcript/timeline, and conversation-title generation/persistence for a single
 * agentic-run conversation. Mirrors [io.askimo.ui.chat.ChatViewModel]'s role for regular
 * chat, so this business logic (turn execution, title generation, history preload) lives
 * outside Compose and is independently testable.
 *
 * One instance is created per workspace (see `agenticRunArea`'s `remember(workspace.id)`)
 * and owns its own [CoroutineScope]; callers must invoke [close] when discarding an instance.
 */
internal class AgentRunViewModel(
    private val workspace: Workspace,
    skills: List<SkillDefinition>,
    private val historyRepo: AgentRunHistoryRepository = DatabaseManager.getInstance().getAgentRunHistoryRepository(),
    private val onRunCompleted: () -> Unit = {},
    val allAgents: List<ExternalAgent> = ExternalAgentLoader.all(),
    initialSkillsLoaded: Boolean = true,
    private val approvalTimeout: Duration = AGENT_APPROVAL_TIMEOUT,
) {
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val workDir: File = File(workspace.path)

    @Volatile
    private var skills: List<SkillDefinition> = skills

    @Volatile
    private var areSkillsLoaded = initialSkillsLoaded

    var slashEntries by mutableStateOf<List<AgentSlashEntry>>(emptyList())
        private set

    var isLoadingSlashEntries by mutableStateOf(false)
        private set

    var slashDiscoveryError by mutableStateOf<String?>(null)
        private set

    var selectedAgentWarning by mutableStateOf<AgentWarning?>(null)
        private set

    private var slashEntriesAgentId: String? = null
    private var slashEntriesSkillsSignature: String? = null
    private var slashEntriesRequestedSignature: String? = null
    private var slashEntriesUpdatedAtMillis = 0L
    private var slashDiscoveryAttemptedAtMillis = 0L
    private var slashDiscoveryJob: Job? = null
    private val slashDiscoveryGeneration = java.util.concurrent.atomic.AtomicLong()

    var isRunning by mutableStateOf(false)
        private set

    /** Native session id of the currently active conversation (e.g. Claude Code's `session_id`). */
    var activeAgentSessionId by mutableStateOf<String?>(null)
        private set

    // ── Agent selection ──────────────────────────────────────────────────────
    private var probedAgentStates by mutableStateOf<Map<String, AgentReadiness>>(emptyMap())
    private val authRequiredAgentIds = mutableStateSetOf<String>()

    // The background probe can finish before the creating composition applies its snapshot.
    // Read the underlying state directly rather than a derivedStateOf created in that snapshot.
    val agentStateMap: Map<String, AgentReadiness>
        get() {
            if (authRequiredAgentIds.isEmpty()) return probedAgentStates
            return probedAgentStates.mapValues { (agentId, readiness) ->
                if (readiness == AgentReadiness.READY && agentId in authRequiredAgentIds) AgentReadiness.NEEDS_SETUP else readiness
            }
        }

    var selectedAgentId by mutableStateOf(ApplicationPreferences.getSelectedAgentId())
        private set

    /**
     * True once the active conversation has produced at least one turn — either a fresh
     * run or a re-opened history entry (see [preload]). While locked, [selectAgent] refuses
     * to switch agents so a conversation always continues with the same agent it started
     * with; only [startNewConversation] clears the lock.
     */
    var isAgentSelectionLocked by mutableStateOf(false)
        private set

    /** Resolved selected agent; falls back to the first ready one if the saved pref is unavailable. */
    val selectedAgent: ExternalAgent?
        get() = allAgents.firstOrNull {
            it.id == selectedAgentId && agentStateMap[it.id] != AgentReadiness.NOT_INSTALLED
        }
            ?: allAgents.firstOrNull { agentStateMap[it.id] == AgentReadiness.READY }

    /** The raw selected agent (or the first available one), regardless of readiness — used for setup hints. */
    val selectedAgentRaw: ExternalAgent?
        get() = allAgents.firstOrNull { it.id == selectedAgentId } ?: allAgents.firstOrNull()

    val isSelectedAgentReady: Boolean
        get() = agentStateMap[selectedAgent?.id] == AgentReadiness.READY

    /** Re-checks binary availability / auth for every known agent (off the UI thread). */
    fun refreshAgentStates(recheckAgentId: String? = null, discoverSlashEntries: Boolean = true) {
        recheckAgentId?.let(authRequiredAgentIds::remove)
        scope.launch {
            probedAgentStates = withContext(Dispatchers.IO) {
                allAgents.associate { agent -> agent.id to agent.readiness }
            }
            if (discoverSlashEntries && areSkillsLoaded) refreshSlashEntries(force = true)
            val warningAgentId = selectedAgentId
            val warning = withContext(Dispatchers.IO) {
                allAgents.firstOrNull { it.id == warningAgentId }?.nonBlockingWarning
            }
            if (selectedAgentId == warningAgentId) selectedAgentWarning = warning
        }
    }

    fun selectAgent(agentId: String) {
        if (isAgentSelectionLocked) return
        selectedAgentId = agentId
        selectedAgentWarning = null
        ApplicationPreferences.setSelectedAgentId(agentId)
        // A resume/session id is only meaningful to the CLI that produced it.
        activeAgentSessionId = null
        slashEntries = emptyList()
        slashEntriesAgentId = null
        refreshAgentStates(recheckAgentId = agentId)
    }

    // ── Agent mode ───────────────────────────────────────────────────────────

    /** The mode the user picked; remembered across conversations and restarts. */
    var selectedMode by mutableStateOf(ApplicationPreferences.getAgentMode())
        private set

    /** The mode [selectedAgent] actually runs in — never more permissive than [selectedMode]. */
    val effectiveMode: AgentMode?
        get() = selectedAgent?.let { resolveEffectiveMode(selectedMode, it.supportedModes) }

    /** Explains why the last turn ran in another mode than selected; null when there is nothing to say. */
    var modeNotice by mutableStateOf<String?>(null)
        private set

    /** Autopilot is confirmed once per conversation; reset by [startNewConversation] and [preload]. */
    var isAutopilotConfirmed by mutableStateOf(false)
        private set

    val isAutopilotConfirmationNeeded: Boolean
        get() = effectiveMode == AgentMode.AUTOPILOT && !isAutopilotConfirmed

    /** Mode of the last turn that finished successfully; drives [canImplementPlan]. */
    private var lastSuccessfulTurnMode by mutableStateOf<AgentMode?>(null)

    val canImplementPlan: Boolean
        get() = !isRunning &&
            lastSuccessfulTurnMode == AgentMode.PLAN &&
            selectedAgent?.run { supportedModes.contains(AgentMode.AGENT) } == true

    /** Per-conversation permission decisions, including "Approve for this session" rules. */
    @Volatile
    private var permissionGate = AgentPermissionGate(workDir)

    fun selectMode(mode: AgentMode, confirmed: Boolean = false) {
        if (isRunning) return
        selectedMode = mode
        ApplicationPreferences.setAgentMode(mode)
        if (mode == AgentMode.AUTOPILOT && confirmed) isAutopilotConfirmed = true
        modeNotice = null
    }

    fun confirmAutopilot() {
        isAutopilotConfirmed = true
    }

    fun dismissModeNotice() {
        modeNotice = null
    }

    /**
     * `false` when [agent] supports neither [selectedMode] nor a safer mode; shows a notice asking
     * for another mode instead of starting a turn that would fail.
     */
    fun ensureModeSupported(agent: ExternalAgent): Boolean {
        if (resolveEffectiveMode(selectedMode, agent.supportedModes) != null) return true
        modeNotice = LocalizationManager.getString("agents.mode.unavailable", agent.name, modeLabel(selectedMode))
        return false
    }

    /** Switches to Agent mode and asks the agent to carry out the plan from the last turn. */
    fun implementPlan() {
        val agent = selectedAgent ?: return
        if (!canImplementPlan) return
        selectMode(AgentMode.AGENT)
        sendMessage(agent, LocalizationManager.getString("agents.plan.implement.prompt"))
    }

    private fun modeLabel(mode: AgentMode): String = LocalizationManager.getString(agentModeLabelKey(mode))

    private fun resetConversationPermissions(reason: String) {
        permissionGate = AgentPermissionGate(workDir)
        log.debug("Agent approval: reset={} gate={}", reason, permissionGate.logId)
        isAutopilotConfirmed = false
        lastSuccessfulTurnMode = null
        modeNotice = null
    }

    fun updateSkills(updatedSkills: List<SkillDefinition>) {
        val wasLoaded = areSkillsLoaded
        areSkillsLoaded = true
        if (skills == updatedSkills) {
            if (!wasLoaded) refreshSlashEntries(force = true)
            return
        }
        skills = updatedSkills.toList()
        slashEntriesSkillsSignature = null
        refreshSlashEntries(force = true)
    }

    fun refreshSlashEntries(force: Boolean = false) {
        val agent = selectedAgent
        if (agent == null) {
            slashDiscoveryGeneration.incrementAndGet()
            slashDiscoveryJob?.cancel()
            slashEntries = emptyList()
            isLoadingSlashEntries = false
            slashDiscoveryError = null
            slashEntriesAgentId = null
            return
        }
        val currentSkills = skills
        val signature = currentSkills.joinToString("|") {
            "${it.relativePath}:${it.name}:${it.description}:${it.absolutePath}:${it.content.hashCode()}"
        }
        val previousSlashEntriesAgentId = slashEntriesAgentId
        if (previousSlashEntriesAgentId != null && previousSlashEntriesAgentId != agent.id) {
            slashEntries = emptyList()
            slashEntriesSkillsSignature = null
        }
        if (agentStateMap[agent.id] != AgentReadiness.READY) {
            slashDiscoveryGeneration.incrementAndGet()
            slashDiscoveryJob?.cancel()
            slashEntries = emptyList()
            slashEntriesAgentId = agent.id
            slashEntriesSkillsSignature = signature
            slashEntriesUpdatedAtMillis = System.currentTimeMillis()
            slashDiscoveryError = null
            isLoadingSlashEntries = false
            return
        }
        val now = System.currentTimeMillis()
        if (!force &&
            slashEntriesAgentId == agent.id &&
            slashEntriesSkillsSignature == signature &&
            now - slashEntriesUpdatedAtMillis < SLASH_ENTRIES_CACHE_MS
        ) {
            return
        }
        if (!force && slashDiscoveryError != null && now - slashDiscoveryAttemptedAtMillis < SLASH_DISCOVERY_RETRY_MS) return
        if (!force && isLoadingSlashEntries && slashEntriesAgentId == agent.id && slashEntriesRequestedSignature == signature) return

        val generation = slashDiscoveryGeneration.incrementAndGet()
        slashDiscoveryJob?.cancel()
        slashEntriesAgentId = agent.id
        slashEntriesRequestedSignature = signature
        slashDiscoveryAttemptedAtMillis = now
        isLoadingSlashEntries = true
        slashDiscoveryError = null
        slashDiscoveryJob = scope.launch {
            val materialized = mutableListOf<AutoCloseable>()
            try {
                if (agent.isNativeSkillDiscoverySupported) {
                    currentSkills.forEach { skill -> materialized += agent.materializeSkill(skill, workDir) }
                }
                val result = withContext(Dispatchers.IO) {
                    agent.discoverSlashEntries(workDir, currentSkills)
                }
                result.fold(
                    onSuccess = { entries ->
                        if (generation == slashDiscoveryGeneration.get()) {
                            slashEntries = mergeAskimoSlashEntries(entries, currentSkills, agent.isNativeSkillDiscoverySupported)
                            slashEntriesSkillsSignature = signature
                            slashEntriesUpdatedAtMillis = System.currentTimeMillis()
                            slashDiscoveryError = null
                        }
                    },
                    onFailure = { error ->
                        log.warn("Could not discover slash entries for agent {}: {}", agent.id, error.message, error)
                        if (generation == slashDiscoveryGeneration.get()) {
                            slashDiscoveryError = error.message
                            notifyAgentFailure(agent, AgentFailureOperation.SLASH_DISCOVERY, error)
                        }
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log.warn("Could not discover slash entries for agent {}: {}", agent.id, error.message, error)
                if (generation == slashDiscoveryGeneration.get()) {
                    slashDiscoveryError = error.message
                    notifyAgentFailure(agent, AgentFailureOperation.SLASH_DISCOVERY, error)
                }
            } finally {
                materialized.asReversed().forEach { handle ->
                    runCatching { handle.close() }
                        .onFailure { error -> log.warn("Could not clean up temporary agent skill: {}", error.message, error) }
                }
                if (generation == slashDiscoveryGeneration.get()) isLoadingSlashEntries = false
            }
        }
    }

    private fun notifyAgentFailure(agent: ExternalAgent, operation: AgentFailureOperation, error: Throwable) {
        if (error.isAuthenticationRequired()) authRequiredAgentIds.add(agent.id)
        EventBus.post(agentFailureEvent(agent, operation, error, workspace.id))
    }

    /**
     * Restores the agent a re-opened conversation was actually run with, without persisting
     * it as the user's global preference (unlike [selectAgent]) — this is a read-only
     * reconstruction of history, not a deliberate choice by the user.
     */
    private fun restoreAgentForPreload(agentId: String) {
        selectedAgentId = agentId
    }

    // ── Conversation state ───────────────────────────────────────────────────
    var messages by mutableStateOf(emptyList<AgentTurnMessageDTO>())
        private set

    var draftInput by mutableStateOf(TextFieldValue(""))
    private var lastHandledNewConversationRequestKey = 0
    val lastHandledConversationRequestKey: Int
        get() = lastHandledNewConversationRequestKey

    fun shouldHandleNewConversationRequest(requestKey: Int): Boolean {
        if (requestKey <= lastHandledNewConversationRequestKey) return false
        lastHandledNewConversationRequestKey = requestKey
        return true
    }

    /** Chronologically-ordered timeline for the *current* turn only — see [TurnTimelineEntry]. */
    var timeline by mutableStateOf(emptyList<TurnTimelineEntry>())
        private set

    /** Completed turns' groups, keyed by that turn's finalized AI message id. */
    var completedGroups by mutableStateOf(emptyMap<String, List<TurnTimelineGroup>>())
        private set

    /** True until the first token/tool-call/thinking chunk arrives — drives the "Thinking…" row. */
    var isWaitingForFirstEvent by mutableStateOf(false)
        private set

    /** Ordered permission requests awaiting a decision in the agent run UI. */
    var pendingAgentApprovals by mutableStateOf<List<AgentApprovalRequest>>(emptyList())
        private set

    var elapsedSeconds by mutableStateOf(0)
        private set

    /** Askimo-side identifier grouping every turn of the current conversation in history. */
    var activeConversationId by mutableStateOf(UUID.randomUUID().toString())
        private set

    /**
     * Human-readable title for the current conversation — set synchronously to a deterministic
     * truncation of the first turn's input the instant a new conversation starts (see
     * [TitleGenerator.fallbackTitle]), then optionally replaced by a short AI-generated title
     * once [generateAndPersistAgentTitle] completes. Null only when there is no active
     * conversation yet.
     */
    var conversationTitle by mutableStateOf<String?>(null)
        private set

    val hasActiveConversation: Boolean
        get() = messages.isNotEmpty()

    // Accumulates this turn's raw response text — used only to build the AgentRunRecord
    // saved to history; the displayed transcript is `messages`.
    private var currentTurnResponse = ""
    private var elapsedTimerJob: Job? = null

    /**
     * Guards every read-modify-write of [timeline] (in [completeRunningTools] and each
     * append below). [ExternalAgent.run]'s onToken/onToolCall/onStatus/onThinking callbacks
     * fire from whatever IO thread is reading the agent process's stdout, and each one spawns
     * its own `scope.launch { }` coroutine on [Dispatchers.Default] — a multi-threaded pool
     * (this project has no `Dispatchers.Main` artifact on the classpath, see
     * [io.askimo.ui.session.SessionManager]). Under fast streaming, two such coroutines can
     * genuinely run concurrently on different pool threads; without this lock they'd race on
     * `timeline`'s unsynchronized read-modify-write and one could silently clobber the other's
     * write, dropping an entry. Mirrors [io.askimo.ui.session.SessionManager]'s own
     * `mutex.withLock` guard around its equivalent timeline mutations.
     */
    private val timelineMutex = Mutex()
    private val approvalMutex = Mutex()
    private val approvalTurnByRequestId = ConcurrentHashMap<String, Long>()
    private val approvalTimeoutJobs = ConcurrentHashMap<String, Job>()

    /**
     * Monotonically-increasing id of the turn currently allowed to mutate [timeline].
     * [executeAgentic] captures the value returned by [bumpTurnId] at the start of a turn and
     * closes over it in every stream callback (onToken/onToolCall/onStatus/onThinking); any
     * reset point ([startNewConversation], [preload], the next [executeAgentic]) bumps this
     * counter first. This lets [appendTimelineEntry] reject writes from a *stale* turn's
     * callback — a callback that was already in flight (queued on `scope.launch`) when the
     * reset happened — which plain mutual exclusion alone cannot prevent: a mutex only makes
     * concurrent writes atomic, it says nothing about a late write from a superseded turn
     * landing after a reset. Backed by an [java.util.concurrent.atomic.AtomicLong] (rather than
     * a plain `var`) since [bumpTurnId] is called synchronously from the UI thread while
     * [appendTimelineEntry] reads it from arbitrary [Dispatchers.Default] pool threads, and a
     * plain field gives no cross-thread visibility guarantee.
     */
    private val currentTurnId = java.util.concurrent.atomic.AtomicLong(0L)

    /** Advances [currentTurnId] and returns the new value, invalidating every earlier turn's in-flight [appendTimelineEntry] calls. */
    private fun bumpTurnId(): Long = currentTurnId.incrementAndGet()

    /**
     * Flips every still-[ToolCallStatus.RUNNING] tool entry in [timeline] to
     * [ToolCallStatus.DONE], preserving position/[ToolCallInfo.startedAtMillis]. Called right
     * before appending any other kind of event (token/thinking/status/next tool call), since
     * that arrival is the only signal [ExternalAgent.run] gives us that a tool call has
     * finished — it only reports a call at the moment it's invoked. Mirrors
     * [io.askimo.ui.session.SessionManager]'s markToolRunning/markToolDone pair for regular
     * chat, adapted to this single completion signal.
     *
     * Callers must hold [timelineMutex] — see [appendTimelineEntry].
     */
    private fun completeRunningTools() {
        if (timeline.none { it is TurnTimelineEntry.Tool && it.toolCall.status == ToolCallStatus.RUNNING }) return
        timeline = timeline.map { entry ->
            if (entry is TurnTimelineEntry.Tool && entry.toolCall.status == ToolCallStatus.RUNNING) {
                TurnTimelineEntry.Tool(entry.toolCall.copy(status = ToolCallStatus.DONE))
            } else {
                entry
            }
        }
    }

    /**
     * Atomically completes any still-running tool entry and appends [entry] to [timeline],
     * under [timelineMutex] — the single choke point every stream callback (onToken/
     * onToolCall/onStatus/onThinking) goes through, so concurrent callback coroutines can
     * never interleave their read-modify-write of [timeline].
     *
     * [turnId] must be the id captured by the caller's turn (see [bumpTurnId]); if the turn has
     * since been superseded (a reset or a new turn bumped [currentTurnId]) the write is
     * silently dropped instead of corrupting the now-unrelated timeline.
     */
    private suspend fun appendTimelineEntry(turnId: Long, entry: TurnTimelineEntry) {
        timelineMutex.withLock {
            if (turnId == currentTurnId.get()) {
                completeRunningTools()
                timeline = timeline.appendDeduped(entry)
            }
        }
    }

    /** Resets [timeline] for a new turn/conversation, under [timelineMutex] — pairs with a preceding (or immediately following) [bumpTurnId] call so stale callbacks from the previous turn are rejected regardless of exactly when this clear runs. */
    private suspend fun resetTimeline() {
        timelineMutex.withLock {
            timeline = emptyList()
        }
    }

    // The agent instance actually running the current turn, and the coroutine `Job` executing
    // it — both needed by `cancelRun()`. `runningAgent` may differ transiently from
    // `selectedAgent` only in theory (selection is locked once a turn starts, see
    // `isAgentSelectionLocked`), but kept separate so cancellation never depends on selection
    // state still matching what's actually in flight.
    private var runningAgent: ExternalAgent? = null
    private var currentRunJob: Job? = null

    /**
     * Bundles a turn's single-consumer [OrderedEventQueue] (which its
     * onToken/onToolCall/onStatus/onThinking callbacks enqueue into — see that class's KDoc for
     * why per-callback `scope.launch` doesn't preserve order) with the [Job] draining it, so the
     * two always move together as one atomic unit instead of two separately-reassignable
     * fields. That used to let a reader end up with one turn's queue paired with a *different*
     * turn's job (or vice versa) if it read them as two separate field accesses after the next
     * turn had already started overwriting them.
     */
    private data class TurnTimelineSession(val queue: OrderedEventQueue, val job: Job?)

    // The current turn's timeline session, set in [executeAgentic] and read by cancelRun()'s
    // forced-timeout path. Callers needing to act on *this specific turn's* session — including
    // executeAgentic's own completion path — must capture a local reference up front rather
    // than re-reading this field later: it can be overwritten by the next turn as soon as
    // `isRunning` flips back to false.
    private var timelineSession: TurnTimelineSession? = null

    // Safety-net timer started by cancelRun() — forces UI state back to "not running" if
    // executeAgentic's coroutine somehow never observes the cancellation and finalizes on its
    // own (e.g. the OS process refuses to die). Cancelled once the run finishes normally.
    private var cancelTimeoutJob: Job? = null

    /**
     * Best-effort request to stop the turn currently in flight. Delegates to
     * [ExternalAgent.cancel] (kills the OS process) off the calling thread, since that can
     * block for a few seconds. No-op if nothing is running.
     *
     * Does **not** cancel [currentRunJob] directly — that would abort [executeAgentic]'s
     * coroutine before it can set [isRunning] to `false` and finalize/persist the turn,
     * leaving the UI stuck as "running" forever. Instead, killing the process makes `run()`
     * return a failure wrapping [AgentCancelledException], which [executeAgentic] handles via
     * its normal completion path (tagged `isCancelled = true`). The timeout below is only a
     * last-resort fallback in case that path is somehow never reached.
     */
    private fun enqueueAgentApproval(turnId: Long, request: AgentApprovalRequest) {
        scope.launch {
            approvalMutex.withLock {
                when {
                    !isRunning || turnId != currentTurnId.get() -> denyAgentApproval(request)

                    approvalTurnByRequestId.containsKey(request.requestId) -> {
                        log.warn("Ignoring duplicate agent approval request {}", request.requestId)
                        denyAgentApproval(request)
                    }

                    else -> {
                        approvalTurnByRequestId[request.requestId] = turnId
                        pendingAgentApprovals = pendingAgentApprovals + request
                        log.debug("Agent approval: queued turn={} gate={} request={}", turnId, permissionGate.logId, request.requestId.hashCode())
                        approvalTimeoutJobs[request.requestId] = scope.launch {
                            delay(approvalTimeout)
                            log.warn("Agent approval request {} timed out", request.requestId)
                            resolveAgentApproval(request.requestId, denyActionId(request))
                        }
                    }
                }
            }
        }
    }

    fun resolveAgentApproval(requestId: String, actionId: String) {
        scope.launch {
            approvalMutex.withLock {
                val request = pendingAgentApprovals.firstOrNull { it.requestId == requestId }
                if (request != null) {
                    val wasResolved = try {
                        request.resolve(actionId)
                    } catch (e: Exception) {
                        log.error("Failed to resolve agent approval request {}: {}", requestId, e.message, e)
                        request.isResolved
                    }
                    // Also drop cards the agent already withdrew, so they don't linger until the turn ends.
                    if (wasResolved || request.isResolved) removeAgentApproval(request)
                }
            }
        }
    }

    private suspend fun resolvePendingAgentApprovals(turnId: Long) {
        approvalMutex.withLock {
            pendingAgentApprovals
                .filter { approvalTurnByRequestId[it.requestId] == turnId }
                .forEach { request ->
                    denyAgentApproval(request)
                    removeAgentApproval(request)
                }
        }
    }

    private fun denyAgentApproval(request: AgentApprovalRequest) {
        val deny = request.actions.firstOrNull { it.effect == AgentApprovalEffect.DENY } ?: return
        runCatching { request.resolve(deny.id) }
            .onFailure { log.warn("Failed to deny agent approval request {}: {}", request.requestId, it.message) }
    }

    private fun denyActionId(request: AgentApprovalRequest): String = request.actions.first { it.effect == AgentApprovalEffect.DENY }.id

    private fun removeAgentApproval(request: AgentApprovalRequest) {
        pendingAgentApprovals = pendingAgentApprovals.filterNot { it.requestId == request.requestId }
        approvalTurnByRequestId.remove(request.requestId)
        approvalTimeoutJobs.remove(request.requestId)?.cancel()
    }

    fun cancelRun() {
        if (!isRunning) return
        val agent = runningAgent ?: return
        log.debug("Cancel requested for active agent run (agent={})", agent.id)
        // Captured so the delayed fallback below can verify it's still acting on *this* turn
        // once it fires — see the guard inside scope.launch.
        val turnId = currentTurnId.get()
        scope.launch {
            resolvePendingAgentApprovals(turnId)
            withContext(Dispatchers.IO) {
                agent.cancel()
            }
        }
        cancelTimeoutJob?.cancel()
        cancelTimeoutJob = scope.launch {
            delay(8_000.milliseconds)
            // isRunning alone just means "some turn is active" — it could be a newer turn that
            // started after this one's own completion ran. The turnId check keeps this
            // fallback from cancelling/finalizing that newer turn instead.
            if (isRunning && turnId == currentTurnId.get()) {
                log.warn("Agent run did not finalize within 8s of cancel(); forcing job cancellation")
                resolvePendingAgentApprovals(turnId)
                currentRunJob?.cancel()
                // Invalidate this turn so any callback coroutine still in flight (not a child
                // of currentRunJob — each is its own top-level `scope.launch`, so cancelling
                // currentRunJob above does not stop them) can no longer append to `timeline`
                // once we read it below.
                bumpTurnId()
                // Close this turn's event queue and await full drain before taking the
                // snapshot below — otherwise an already-enqueued (but not yet applied) token
                // could still land after this "final" read, corrupting the forced snapshot.
                timelineSession?.let { session ->
                    session.queue.close()
                    session.job?.join()
                }
                // Freeze any still-running tool entry as DONE, then capture the snapshot while
                // still holding the lock — reading `timeline` in a separate statement after
                // release would leave a window for one of those still-in-flight (but now
                // rejected-by-turnId) callbacks to have appended an entry after this point.
                val finalTimeline = timelineMutex.withLock {
                    completeRunningTools()
                    timeline
                }
                val finalizedMessageId = "ai-${System.nanoTime()}"
                messages = messages
                    .ensureStreamingAiMessage()
                    .finalizeStreamingAiMessage(
                        finalContent = currentTurnResponse,
                        isFailed = false,
                        messageId = finalizedMessageId,
                        isCancelled = true,
                    )
                if (finalTimeline.isNotEmpty()) {
                    completedGroups = completedGroups + (finalizedMessageId to finalTimeline.grouped())
                }
                val forcedConversationId = activeConversationId
                val forcedResponse = currentTurnResponse
                scope.launch(Dispatchers.IO) {
                    historyRepo.save(
                        AgentRunRecord(
                            workspaceId = workspace.id,
                            conversationId = forcedConversationId,
                            title = conversationTitle ?: TitleGenerator.fallbackTitle(forcedResponse),
                            userInput = messages.lastOrNull { it.isUser }?.content.orEmpty(),
                            attachments = messages.lastOrNull { it.isUser }?.attachments.orEmpty(),
                            response = forcedResponse,
                            error = null,
                            isCancelled = true,
                            agentId = agent.id,
                            agentSessionId = activeAgentSessionId,
                            activityLog = finalTimeline.collapsedEffectiveTools().filterIsInstance<TurnTimelineEntry.Tool>().map { it.toolCall.toolName },
                            contentBlocks = finalTimeline.collapsedEffectiveTools().filter { it is TurnTimelineEntry.Tool || it is TurnTimelineEntry.Token },
                        ),
                    )
                    onRunCompleted()
                }
                isRunning = false
                isWaitingForFirstEvent = false
                runningAgent = null
                currentRunJob = null
            }
            // Clear this job reference regardless of whether the branch above fired, so state
            // stays consistent with the normal completion path (which also nulls it out) instead
            // of leaving a reference to an already-completed job hanging around.
            cancelTimeoutJob = null
        }
    }

    init {
        observeAgentSetupEvents()
        refreshAgentStates()
        observeTitleEvents()
    }

    private fun observeAgentSetupEvents() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<RunCodeEvent>().collect { event ->
                val agentId = event.setupAgentId
                if (agentId != null && agentId in authRequiredAgentIds) {
                    // Discovery can itself require sign-in. Defer it until the user requests commands.
                    if (slashEntriesAgentId == agentId) {
                        slashDiscoveryError = null
                        slashEntriesSkillsSignature = null
                    }
                    refreshAgentStates(recheckAgentId = agentId, discoverSlashEntries = false)
                }
            }
        }
    }

    /** Picks up AI-refined titles for the conversation currently active, wherever generated. */
    private fun observeTitleEvents() {
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<AgentRunTitleUpdatedEvent>()
                .collect { event ->
                    if (event.conversationId == activeConversationId) {
                        conversationTitle = event.newTitle
                    }
                }
        }
    }

    /**
     * Sends [text] as the next turn of the current conversation (or starts a new one if
     * the transcript is currently empty), using [agent]. [attachments] are workspace files
     * passed to the agent by reference — see [AgentAttachmentPrompt].
     */
    fun sendMessage(agent: ExternalAgent, text: String, attachments: List<AgentAttachment> = emptyList()) {
        if (text.isBlank() || isRunning || !ensureModeSupported(agent)) return
        val isNewConversation = messages.isEmpty()
        executeAgentic(agent, text, isNewConversation, resolveSendableAttachments(workDir, attachments))
    }

    /** Resets the transcript so the next [sendMessage] starts a brand-new agent conversation. */
    fun startNewConversation() {
        messages = emptyList()
        completedGroups = emptyMap()
        currentTurnResponse = ""
        activeAgentSessionId = null
        activeConversationId = UUID.randomUUID().toString()
        conversationTitle = null
        isAgentSelectionLocked = false
        resetConversationPermissions(reason = "new")
        authRequiredAgentIds.clear()
        refreshAgentStates()
        // Bumped synchronously (not suspend) so any callback still in flight from a
        // superseded turn is rejected by appendTimelineEntry's turnId check even before this
        // instance's own coroutine below actually clears the list.
        bumpTurnId()
        // Not a suspend function (called directly from Compose click handlers), so the
        // mutex-guarded clear is dispatched onto this instance's own scope rather than awaited.
        scope.launch { resetTimeline() }
    }

    /** Reconstructs the full multi-turn conversation for a re-opened history entry. */
    suspend fun preload(record: AgentRunRecord) {
        val turns = withContext(Dispatchers.IO) { historyRepo.findByConversationId(record.conversationId) }
        messages = turns.flatMap { r ->
            listOf(
                AgentTurnMessageDTO(
                    id = "${r.id}-user",
                    content = r.userInput,
                    isUser = true,
                    timestamp = r.createdAt,
                    attachments = r.attachments,
                ),
                AgentTurnMessageDTO(
                    id = "${r.id}-ai",
                    content = r.response.ifBlank { r.error.orEmpty() },
                    isUser = false,
                    timestamp = r.createdAt,
                    isFailed = r.error != null,
                    isCancelled = r.isCancelled,
                    inputTokens = r.inputTokens,
                    outputTokens = r.outputTokens,
                    totalTokens = r.totalTokens,
                    durationMs = r.durationMs,
                ),
            )
        }
        bumpTurnId()
        resetTimeline()
        // Reconstruct each turn's ordered tool/text groups from its persisted
        // `contentBlocks` — thinking/status were never persisted, so those groups simply
        // won't reappear here (only for turns still live in this session).
        completedGroups = turns.associate { r -> "${r.id}-ai" to r.contentBlocks.grouped() }.filterValues { it.isNotEmpty() }
        currentTurnResponse = turns.lastOrNull()?.response.orEmpty()
        activeConversationId = record.conversationId
        conversationTitle = turns.firstOrNull()?.title ?: record.title
        // Restore (without persisting to prefs) the exact agent this conversation was run
        // with, plus its session id so a follow-up continues that same conversation, then lock
        // the picker — a history conversation must keep using that agent.
        val preloadAgentId = turns.lastOrNull()?.agentId ?: turns.firstOrNull()?.agentId
        if (preloadAgentId == null || allAgents.any { it.id == preloadAgentId }) {
            preloadAgentId?.let(::restoreAgentForPreload)
            activeAgentSessionId = turns.lastOrNull()?.agentSessionId
            isAgentSelectionLocked = true
        } else {
            // The agent that ran this conversation is no longer supported. Its session id means
            // nothing to the remaining agents, so a follow-up starts a fresh session with any of them.
            activeAgentSessionId = null
            isAgentSelectionLocked = false
        }
        resetConversationPermissions(reason = "preload")
        isRunning = false
        isWaitingForFirstEvent = false
    }

    /**
     * Runs one turn of an agentic conversation.
     *
     * When [isNewConversation] is `true` this starts a brand-new conversation (fresh
     * transcript, no resume id). Otherwise it continues the conversation identified by
     * [activeAgentSessionId] via the agent's native resume mechanism — Askimo does not
     * replay prior [messages] back to the agent as text; the agent's own CLI session
     * owns that context.
     */
    private fun executeAgentic(
        agent: ExternalAgent,
        input: String,
        isNewConversation: Boolean,
        attachments: List<AgentAttachment>,
    ) {
        val resumeSessionId = if (isNewConversation) null else activeAgentSessionId
        val agentInput = AgentAttachmentPrompt.compose(input, attachments)
        val turnSkills = if (agent.kind == AgentKind.COPILOT) {
            skillsExplicitlyInvoked(input, skills)
        } else {
            skills
        }
        // Built per-agent (not once for all agents): for agents with native skill discovery
        // (e.g. Claude Code) this collapses to a one-line instruction, since materializeSkill
        // below already makes every skill discoverable via the agent's own Skill tool, right
        // alongside its own pre-installed skills — no catalog/content duplication needed.
        val systemPrompt = buildAgenticSystemPrompt(turnSkills, agentHasNativeSkillDiscovery = agent.isNativeSkillDiscoverySupported)
        val requestedMode = selectedMode
        val runOptions = AgentRunOptions(mode = requestedMode, permissionGate = permissionGate)
        // runTracked may still lower the mode (see onModeChanged below); this tracks the mode the turn really ran in.
        var turnMode = resolveEffectiveMode(requestedMode, agent.supportedModes)
        modeNotice = null
        lastSuccessfulTurnMode = null
        isRunning = true
        isWaitingForFirstEvent = true
        currentTurnResponse = ""
        // Bumped synchronously (this function isn't suspend) before any callback closure below
        // is created, so a callback still in flight from the previous turn is rejected by
        // appendTimelineEntry's turnId check the moment it runs — even though the actual
        // `timeline` clear happens slightly later, inside the launched coroutine below.
        val turnId = bumpTurnId()
        log.debug(
            "Agent approval: agent={} turn={} gate={} newConversation={} resume={} requested={}",
            agent.id,
            turnId,
            runOptions.permissionGate.logId,
            isNewConversation,
            !resumeSessionId.isNullOrBlank(),
            requestedMode,
        )
        if (isNewConversation) {
            messages = emptyList()
            activeAgentSessionId = null
            activeConversationId = UUID.randomUUID().toString()
            // Instant, deterministic title — never blank. May be replaced by a short
            // AI-generated title once generateAndPersistAgentTitle() completes below.
            conversationTitle = TitleGenerator.fallbackTitle(input)
        }

        val userMessage = AgentTurnMessageDTO(
            id = "user-${System.nanoTime()}",
            content = input,
            isUser = true,
            timestamp = Clock.System.now(),
            attachments = attachments,
        )
        messages = messages + userMessage
        // Lock the agent picker the moment this conversation has a turn in it — switching
        // agents mid-conversation would break session resume for the CLI actually running it.
        isAgentSelectionLocked = true

        startElapsedTimer()

        runningAgent = agent
        val turnTimelineQueue = OrderedEventQueue()
        timelineSession = TurnTimelineSession(turnTimelineQueue, job = null)
        currentRunJob = scope.launch {
            // Kept as a local in addition to the `timelineSession` field: this turn's own
            // completion path below must join *this* job specifically, not whatever the field
            // happens to hold by the time it gets there — see the join() call near the end of
            // this block for why.
            val turnTimelineProcessingJob = turnTimelineQueue.startProcessing(scope)
            timelineSession = TurnTimelineSession(turnTimelineQueue, turnTimelineProcessingJob)
            // Clear the timeline for this turn now that turnId is bumped — any pending
            // callback from a superseded turn will fail the turnId check above regardless of
            // whether this clear has run yet.
            resetTimeline()
            // Local mirror of `currentTurnResponse`: the shared field is reset to "" by the
            // *next* turn's start (before this turn's own completion path below gets to read
            // it) — see AgentRunViewModelTurnIsolationTest. This local is this turn's alone.
            val turnResponseBuilder = StringBuilder()
            val result = withContext(Dispatchers.IO) {
                // Attached files are read by the agent from disk, so push any unsaved editor
                // edits for them out first.
                attachments.forEach { attachment ->
                    val path = File(workDir, attachment.relativePath).path
                    if (AgentWorkspaceDocumentSessions.saveIfDirty(path) == AgentWorkspaceSaveResult.FAILED) {
                        log.warn("Could not save attached file {} before sending it to the agent", attachment.relativePath)
                    }
                }
                // Materialize every skill in the catalog into the agent's own native
                // skill-discovery location (e.g. Claude Code's `.claude/skills/<name>/`) so its
                // built-in Skill tool can find and invoke them — not just rely on the full skill
                // text injected into systemPrompt below, which the agent can only read as
                // background instructions, not "run" as a discrete skill.
                val materialized = turnSkills.map { skill -> agent.materializeSkill(skill, workDir) }
                try {
                    agent.runTracked(
                        systemPrompt = systemPrompt,
                        userInput = agentInput,
                        workDir = workDir,
                        resumeSessionId = resumeSessionId,
                        onToken = { token ->
                            // turnResponseBuilder is local to this turn's own closure — always
                            // safe to append. `currentTurnResponse` (shared, UI-bound) is
                            // guarded: a stale callback (e.g. after a forced cancel-timeout)
                            // could otherwise keep appending after its timeline writes are
                            // already rejected, desyncing the live display from finalTimeline.
                            turnResponseBuilder.append(token)
                            if (turnId == currentTurnId.get()) {
                                currentTurnResponse += token
                            }
                            // Enqueued (not independently `scope.launch`-ed) so this and every
                            // other event below apply in true arrival order — see
                            // OrderedEventQueue's KDoc for why a per-callback `scope.launch`
                            // doesn't guarantee that despite `timelineMutex`.
                            turnTimelineQueue.enqueue {
                                isWaitingForFirstEvent = false
                                appendTimelineEntry(turnId, TurnTimelineEntry.Token(token))
                            }
                        },
                        onToolCall = { call ->
                            turnTimelineQueue.enqueue {
                                isWaitingForFirstEvent = false
                                appendTimelineEntry(
                                    turnId,
                                    TurnTimelineEntry.Tool(
                                        ToolCallInfo(
                                            toolName = call.name,
                                            status = ToolCallStatus.RUNNING,
                                            arguments = call.rawInput,
                                            display = call.display,
                                        ),
                                    ),
                                )
                            }
                        },
                        onStatus = { status ->
                            turnTimelineQueue.enqueue {
                                isWaitingForFirstEvent = false
                                appendTimelineEntry(turnId, TurnTimelineEntry.Status(status))
                            }
                        },
                        onThinking = { chunk ->
                            turnTimelineQueue.enqueue {
                                isWaitingForFirstEvent = false
                                appendTimelineEntry(turnId, TurnTimelineEntry.Thinking(chunk))
                            }
                        },
                        onApprovalRequest = { request ->
                            enqueueAgentApproval(turnId, request)
                        },
                        options = runOptions,
                        onModeChanged = { mode, reason ->
                            turnMode = mode
                            val notice = reason ?: LocalizationManager.getString(
                                "agents.mode.downgraded",
                                agent.name,
                                modeLabel(requestedMode),
                                modeLabel(mode),
                            )
                            turnTimelineQueue.enqueue {
                                if (turnId == currentTurnId.get()) {
                                    modeNotice = notice
                                    // A policy refusal (reason given) applies to later turns too, so show the
                                    // mode the agent can really use instead of retrying every turn.
                                    if (reason != null) selectedMode = mode
                                    appendTimelineEntry(turnId, TurnTimelineEntry.Status(notice))
                                }
                            }
                        },
                    )
                } finally {
                    // Cleanup runs regardless of whether the turn completed, failed, or was
                    // cancelled — it's independent of the agent process's outcome.
                    materialized.forEach { it.close() }
                }
            }
            // Update state on the same coroutine, right after the run completes, so the
            // error (if any) is guaranteed to be captured before we build the history record
            // below — no race with a separately-launched coroutine.
            val exception = result.exceptionOrNull()
            val isCancelled = exception is AgentCancelledException
            if (exception != null && !isCancelled) {
                notifyAgentFailure(agent, AgentFailureOperation.RUN, exception)
            } else if (result.isSuccess) {
                authRequiredAgentIds.remove(agent.id)
            }
            if (result.isSuccess && turnId == currentTurnId.get()) lastSuccessfulTurnMode = turnMode
            // A cancellation is a deliberate user action, not a failure — never surface it via
            // the same error path a genuine failure would take.
            val errorText = exception?.message?.takeIf { !isCancelled }
            resolvePendingAgentApprovals(turnId)
            isRunning = false
            isWaitingForFirstEvent = false
            // Close and await full drain before the final snapshot below — run() returning
            // doesn't mean every enqueued mutation has applied yet. Joins the local
            // `turnTimelineProcessingJob`, not the `timelineSession` field: `isRunning` just
            // flipped false, so the next turn may already have overwritten that field — see
            // TurnSessionJoinRaceTest.
            turnTimelineQueue.close()
            turnTimelineProcessingJob.join()
            // Ensure the last tool call of the turn ends up DONE even if no trailing event
            // arrived to flip it, and capture the final snapshot while still holding the lock —
            // reading `timeline` in a separate statement after release would leave a window for
            // a still-in-flight callback coroutine (from this same turn) to append an entry
            // that arrived after completion, corrupting the "finalized" record below.
            val finalTimeline = timelineMutex.withLock {
                completeRunningTools()
                timeline
            }

            // Only clear these if no newer turn has already claimed them — bumpTurnId() means
            // a new turn started in the (now closed) window after `isRunning = false` above,
            // and unconditionally nulling here would null *that* turn's active agent/job and
            // cancel its own safety-net timer, making its cancelRun() a silent no-op. See
            // AgentRunViewModelTurnIsolationTest.
            if (turnId == currentTurnId.get()) {
                runningAgent = null
                currentRunJob = null
                // Normal completion path reached — the cancelRun() safety net (if one was
                // started) is no longer needed.
                cancelTimeoutJob?.cancel()
                cancelTimeoutJob = null
            } else {
                log.debug(
                    "Agent approval: superseded turn={} finishing gate={} currentGate={}",
                    turnId,
                    runOptions.permissionGate.logId,
                    permissionGate.logId,
                )
            }

            // Capture (or keep) the session id so the next follow-up turn can resume this
            // exact conversation — including after a cancellation, since the underlying CLI
            // session may already have been established before the process was killed. Falls
            // back to the id we resumed with in case this agent's CLI doesn't re-emit one on
            // every turn.
            activeAgentSessionId = agent.lastExecutionSessionId ?: resumeSessionId

            // Best-effort token usage / duration reported by the agent's own stream for this
            // turn (e.g. Claude's "result" event). Null fields are hidden by
            // MessageComponents' token-usage row — not every agent exposes this.
            val usage = agent.lastExecutionUsage

            // Guarantee a bubble exists even if the run failed before any token/tool/thinking
            // event arrived, then finalize it (stable id, failure/cancelled flag) so it stops
            // "streaming".
            val finalizedMessageId = "ai-${System.nanoTime()}"
            messages = messages
                .ensureStreamingAiMessage()
                .finalizeStreamingAiMessage(
                    finalContent = turnResponseBuilder.toString().ifBlank { errorText.orEmpty() },
                    isFailed = errorText != null,
                    usage = usage,
                    messageId = finalizedMessageId,
                    isCancelled = isCancelled,
                )
            // Keep this turn's ordered tool/thinking/text trail visible for the rest of the
            // session (all kinds, including thinking) — in memory only, never written to
            // AgentRunRecord/the database.
            if (finalTimeline.isNotEmpty()) {
                completedGroups = completedGroups + (finalizedMessageId to finalTimeline.grouped())
            }

            val record = AgentRunRecord(
                workspaceId = workspace.id,
                conversationId = activeConversationId,
                title = conversationTitle ?: TitleGenerator.fallbackTitle(input),
                userInput = input,
                response = turnResponseBuilder.toString(),
                error = errorText,
                isCancelled = isCancelled,
                agentId = agent.id,
                agentSessionId = activeAgentSessionId,
                activityLog = finalTimeline.collapsedEffectiveTools().filterIsInstance<TurnTimelineEntry.Tool>().map { it.toolCall.toolName },
                contentBlocks = finalTimeline.collapsedEffectiveTools().filter { it is TurnTimelineEntry.Tool || it is TurnTimelineEntry.Token },
                attachments = attachments,
                inputTokens = usage?.inputTokens,
                outputTokens = usage?.outputTokens,
                totalTokens = usage?.totalTokens,
                durationMs = usage?.durationMs,
            )
            withContext(Dispatchers.IO) { historyRepo.save(record) }
            onRunCompleted()

            // Best-effort AI title refinement — only for the first turn of a conversation,
            // fired after the fallback title/record are already persisted so it never blocks
            // (or risks corrupting) the visible run.
            if (isNewConversation) {
                scope.launch(Dispatchers.IO) {
                    generateAndPersistAgentTitle(record.conversationId, input)
                }
            }
        }
    }

    private fun startElapsedTimer() {
        elapsedSeconds = 0
        elapsedTimerJob?.cancel()
        elapsedTimerJob = scope.launch {
            while (isRunning) {
                delay(1_000.milliseconds)
                elapsedSeconds++
            }
        }
    }

    /**
     * Best-effort async AI title generation for this conversation — mirrors
     * `ChatSessionService.createSession`'s "AI title" block. On success, persists the new
     * title across every turn of [conversationId] and broadcasts [AgentRunTitleUpdatedEvent]
     * so any listening UI (this view model, the history panel) can pick it up without a full
     * reload. Silently no-ops on any failure — the deterministic fallback title remains.
     */
    private suspend fun generateAndPersistAgentTitle(conversationId: String, firstMessage: String) {
        try {
            val prompt = """
                Generate a short, concise title (150 words max, no quotes, no punctuation at end)
                for a conversation that starts with this user message:
                "$firstMessage"
                Respond with only the title, nothing else.
            """.trimIndent()
            val utilityChatClient = AppContext.getInstance().createUtilityClient()

            val aiTitle = utilityChatClient.sendMessage(prompt)
                .trim()
                .replace("\n", " ")
                .take(SESSION_TITLE_MAX_LENGTH)

            if (aiTitle.isNotBlank()) {
                withContext(Dispatchers.IO) { historyRepo.updateTitleForConversation(conversationId, aiTitle) }
                EventBus.post(AgentRunTitleUpdatedEvent(conversationId = conversationId, newTitle = aiTitle))
                log.debug("AI title generated for agent conversation {}: {}", conversationId, aiTitle)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.debug("Failed to generate AI title for agent conversation {}: {}", conversationId, e.message)
        }
    }

    /**
     * Cancels every coroutine this instance owns (title events, in-flight runs, the elapsed
     * timer). Owns its own [CoroutineScope] instead of the composable's `rememberCoroutineScope()`
     * — that scope outlives a single instance, so reusing it would leak coroutines whenever a
     * workspace switch replaces this instance (see `agenticRunArea`'s `remember(workspace.id)`).
     * Callers must invoke this on disposal, e.g. `DisposableEffect(viewModel) { onDispose { viewModel.close() } }`.
     */
    fun close() {
        pendingAgentApprovals.forEach(::denyAgentApproval)
        pendingAgentApprovals = emptyList()
        approvalTurnByRequestId.clear()
        approvalTimeoutJobs.values.forEach { it.cancel() }
        approvalTimeoutJobs.clear()
        // Kill any orphaned OS process, same as cancelRun(). Runs on a plain thread (not
        // scope.launch, since scope.cancel() below would race with/abandon it) because this is
        // invoked synchronously from onDispose on the UI thread, and cancel() can block a few
        // seconds — fire-and-forget, we don't wait for it.
        runningAgent?.let { agent ->
            Thread({ agent.cancel() }, "agent-run-close-cancel").apply { isDaemon = true }.start()
        }
        scope.cancel()
    }

    private companion object {
        const val SLASH_ENTRIES_CACHE_MS = 60_000L
        const val SLASH_DISCOVERY_RETRY_MS = 5_000L
    }
}

/**
 * How long an agent approval card waits before it is denied. Longer than chat's
 * `models.toolApprovalTimeoutMs`: nothing blocks while it waits, and the card can sit behind a
 * modal dialog. Agents that withdraw a request still clear the card sooner.
 */
internal val AGENT_APPROVAL_TIMEOUT: Duration = 10.minutes
