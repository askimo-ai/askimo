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
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentAttachmentPrompt
import io.askimo.core.agent.AgentCancelledException
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentPermissionGate
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunCancellation
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentUsage
import io.askimo.core.agent.AgentWarning
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.ExternalAgentLoader
import io.askimo.core.agent.changes.service.WorkspaceChangeTracker
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.agent.resolveEffectiveMode
import io.askimo.core.chat.TitleGenerator
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.chat.dto.grouped
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.AgentRunTitleUpdatedEvent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.user.AgentFailureOperation
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.run.action.refineAgentRunTitle
import io.askimo.ui.agent.run.model.agentFailureEvent
import io.askimo.ui.agent.run.model.agentModeLabelKey
import io.askimo.ui.agent.run.model.agentTurnRecord
import io.askimo.ui.agent.run.model.buildAgenticSystemPrompt
import io.askimo.ui.agent.run.model.finishStreamingAiMessage
import io.askimo.ui.agent.run.model.isAuthenticationRequired
import io.askimo.ui.agent.run.model.resolveSendableAttachments
import io.askimo.ui.agent.run.model.skillsExplicitlyInvoked
import io.askimo.ui.common.preferences.ApplicationPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val log = currentFileLogger()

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
    approvalTimeout: Duration = AGENT_APPROVAL_TIMEOUT,
    private val cancelTimeout: Duration = AGENT_CANCEL_TIMEOUT,
    changeTrackerFactory: (Path) -> WorkspaceChangeTracker? = AgentChangeReview.DEFAULT_TRACKER_FACTORY,
) {
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val workDir: File = File(workspace.path)

    /** The files agents changed in this workspace, waiting to be accepted or denied. */
    val changeReview = AgentChangeReview(workDir, changeTrackerFactory)

    @Volatile
    private var skills: List<SkillDefinition> = skills

    @Volatile
    private var areSkillsLoaded = initialSkillsLoaded

    private val skillDiscoveryRefresh = SkillDiscoveryRefreshState()

    var selectedAgentWarning by mutableStateOf<AgentWarning?>(null)
        private set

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

    private val slashEntriesState = AgentSlashEntriesState(
        scope = scope,
        workDir = workDir,
        isReady = { agent -> agentStateMap[agent.id] == AgentReadiness.READY },
        onDiscoveryFailed = { agent, error -> notifyAgentFailure(agent, AgentFailureOperation.SLASH_DISCOVERY, error) },
    )

    val slashEntries: List<AgentSlashEntry>
        get() = slashEntriesState.entries

    val isLoadingSlashEntries: Boolean
        get() = slashEntriesState.isLoading

    val slashDiscoveryError: String?
        get() = slashEntriesState.discoveryError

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
        slashEntriesState.forgetAgent()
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
        slashEntriesState.invalidateSkills()
        if (!skillDiscoveryRefresh.deferIfRunning(isRunning)) refreshSlashEntries(force = true)
    }

    fun refreshSlashEntries(force: Boolean = false) {
        slashEntriesState.refresh(selectedAgent, skills, force)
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

    private val turnTimeline = AgentTurnTimeline()

    /** Chronologically-ordered timeline for the *current* turn only — see [TurnTimelineEntry]. */
    val timeline: List<TurnTimelineEntry>
        get() = turnTimeline.entries

    /** Completed turns' groups, keyed by that turn's finalized AI message id. */
    var completedGroups by mutableStateOf(emptyMap<String, List<TurnTimelineGroup>>())
        private set

    /** True until the first token/tool-call/thinking chunk arrives — drives the "Thinking…" row. */
    var isWaitingForFirstEvent by mutableStateOf(false)
        private set

    private val approvals = AgentApprovalQueue(
        scope = scope,
        timeout = approvalTimeout,
        isTurnActive = { turnId -> isRunning && turnTimeline.isCurrent(turnId) },
        gateLogId = { permissionGate.logId },
    )

    /** Ordered permission requests awaiting a decision in the agent run UI. */
    val pendingAgentApprovals: List<AgentApprovalRequest>
        get() = approvals.pending

    var elapsedSeconds by mutableStateOf(0)
        private set

    /** Askimo-side identifier grouping every turn of the current conversation in history. */
    var activeConversationId by mutableStateOf(UUID.randomUUID().toString())
        private set

    /**
     * Human-readable title for the current conversation — set synchronously to a deterministic
     * truncation of the first turn's input the instant a new conversation starts (see
     * [TitleGenerator.fallbackTitle]), then optionally replaced by a short AI-generated title
     * once [refineAgentRunTitle] completes. Null only when there is no active conversation yet.
     */
    var conversationTitle by mutableStateOf<String?>(null)
        private set

    val hasActiveConversation: Boolean
        get() = messages.isNotEmpty()

    private var elapsedTimerJob: Job? = null

    // The agent instance actually running the current turn, and the coroutine `Job` executing
    // it — both needed by `cancelRun()`. `runningAgent` may differ transiently from
    // `selectedAgent` only in theory (selection is locked once a turn starts, see
    // `isAgentSelectionLocked`), but kept separate so cancellation never depends on selection
    // state still matching what's actually in flight.
    private var runningAgent: ExternalAgent? = null
    private var runningCancellation: AgentRunCancellation? = null
    private var currentRunJob: Job? = null

    // The current turn's event stream, set in [startTurn] and read by cancelRun()'s
    // forced-timeout path. Code acting on *one specific turn's* stream — including that turn's
    // own completion path — must keep a local reference instead of re-reading this field: the
    // next turn can replace it as soon as `isRunning` flips back to false.
    private var activeTurnStream: AgentTurnStream? = null

    // Safety-net timer started by cancelRun() — forces UI state back to "not running" if
    // the turn's coroutine somehow never observes the cancellation and finalizes on its
    // own (e.g. the OS process refuses to die). Cancelled once the run finishes normally.
    private var cancelTimeoutJob: Job? = null

    fun resolveAgentApproval(requestId: String, actionId: String) {
        approvals.resolve(requestId, actionId)
    }

    /**
     * Puts [path] back as it was before the agent changed it, or every listed file when `null`. While a turn runs,
     * stops the agent first and puts the files back once the turn has ended, so the agent can't write them again.
     */
    fun stopAndDeny(path: String?) {
        scope.launch {
            when {
                changeReview.denyAfterTurn(path) -> cancelRun()
                path == null -> changeReview.denyAll()
                else -> changeReview.deny(path)
            }
        }
    }

    /**
     * Best-effort request to stop the turn currently in flight. Delegates to
     * [ExternalAgent.cancel] (kills the OS process) off the calling thread, since that can
     * block for a few seconds. No-op if nothing is running.
     *
     * Does **not** cancel [currentRunJob] directly — that would abort the turn's coroutine
     * before it can set [isRunning] to `false` and finalize/persist the turn, leaving the UI
     * stuck as "running" forever. Instead, killing the process makes `run()` return a failure
     * wrapping [AgentCancelledException], which [completeTurn] handles like any other ending
     * (tagged `isCancelled = true`). The timeout below is only a last-resort fallback in case
     * that path is somehow never reached.
     */
    fun cancelRun() {
        if (!isRunning) return
        val agent = runningAgent ?: return
        val cancellation = runningCancellation
        log.debug("Cancel requested for active agent run (agent={})", agent.id)
        // Captured so the delayed fallback below can verify it's still acting on *this* turn
        // once it fires — see the guard inside scope.launch.
        val turnId = turnTimeline.currentTurn
        scope.launch {
            approvals.denyTurn(turnId)
            withContext(Dispatchers.IO) {
                if (cancellation != null) agent.cancel(cancellation) else agent.cancel()
            }
        }
        cancelTimeoutJob?.cancel()
        cancelTimeoutJob = scope.launch {
            delay(cancelTimeout)
            // isRunning alone just means "some turn is active" — it could be a newer turn that
            // started after this one's own completion ran. The turnId check keeps this
            // fallback from cancelling/finalizing that newer turn instead.
            if (isRunning && turnTimeline.isCurrent(turnId)) {
                log.warn("Agent run did not finalize within {} of cancel(); forcing job cancellation", cancelTimeout)
                forceFinishCancelledTurn(agent, turnId)
            }
            // Clear this job reference regardless of whether the branch above fired, so state
            // stays consistent with the normal completion path (which also nulls it out) instead
            // of leaving a reference to an already-completed job hanging around.
            cancelTimeoutJob = null
        }
    }

    /** Finishes a turn whose agent did not stop after [cancelRun], and saves it as cancelled. */
    private suspend fun forceFinishCancelledTurn(agent: ExternalAgent, turnId: Long) {
        approvals.denyTurn(turnId)
        val runJob = currentRunJob
        runJob?.cancel()
        // Invalidate this turn so any event still in flight (not a child of currentRunJob, so
        // cancelling it above does not stop them) can no longer change the timeline once it is
        // read below.
        turnTimeline.nextTurn()
        // Await the turn's full drain before the snapshot below — otherwise an already-received
        // (but not yet applied) token could still land after this "final" read.
        val stream = activeTurnStream
        stream?.drain()
        val finalTimeline = turnTimeline.finish()
        val response = stream?.liveResponse.orEmpty()
        finishReply(response, finalTimeline, isFailed = false, isCancelled = true)
        val userMessage = messages.lastOrNull { it.isUser }
        val record = agentTurnRecord(
            workspaceId = workspace.id,
            conversationId = activeConversationId,
            title = conversationTitle ?: TitleGenerator.fallbackTitle(response),
            userInput = userMessage?.content.orEmpty(),
            attachments = userMessage?.attachments.orEmpty(),
            response = response,
            error = null,
            isCancelled = true,
            agentId = agent.id,
            agentSessionId = activeAgentSessionId,
            timeline = finalTimeline,
        )
        scope.launch(Dispatchers.IO) {
            historyRepo.save(record)
            onRunCompleted()
        }
        isRunning = false
        isWaitingForFirstEvent = false
        runningAgent = null
        runningCancellation = null
        currentRunJob = null
        if (skillDiscoveryRefresh.hasPending && runJob != null) {
            scope.launch {
                runJob.join()
                if (skillDiscoveryRefresh.consumeIfReady(isRunning)) refreshSlashEntries(force = true)
            }
        } else {
            if (skillDiscoveryRefresh.consumeIfReady(isRunning)) refreshSlashEntries(force = true)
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
                    slashEntriesState.onAgentSetUp(agentId)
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
        activeAgentSessionId = null
        activeConversationId = UUID.randomUUID().toString()
        conversationTitle = null
        isAgentSelectionLocked = false
        resetConversationPermissions(reason = "new")
        changeReview.startConversation(scope)
        authRequiredAgentIds.clear()
        refreshAgentStates()
        // Bumped synchronously (not suspend) so any callback still in flight from a
        // superseded turn is rejected by the timeline's turn check even before this
        // instance's own coroutine below actually clears the list.
        turnTimeline.nextTurn()
        // Not a suspend function (called directly from Compose click handlers), so the
        // mutex-guarded clear is dispatched onto this instance's own scope rather than awaited.
        scope.launch { turnTimeline.reset() }
    }

    /** Reconstructs the full multi-turn conversation for a re-opened history entry. */
    suspend fun preload(record: AgentRunRecord) {
        val turns = withContext(Dispatchers.IO) { historyRepo.findByConversationId(record.conversationId) }
        messages = turns.flatMap { it.toTurnMessages() }
        turnTimeline.nextTurn()
        turnTimeline.reset()
        // Reconstruct each turn's ordered tool/text groups from its persisted
        // `contentBlocks` — thinking/status were never persisted, so those groups simply
        // won't reappear here (only for turns still live in this session).
        completedGroups = turns.associate { r -> "${r.id}-ai" to r.contentBlocks.grouped() }.filterValues { it.isNotEmpty() }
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
        changeReview.startConversation(scope).join()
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
        val turnSkills = if (agent.kind == AgentKind.COPILOT) skillsExplicitlyInvoked(input, skills) else skills
        val request = AgentTurnRequest(
            agent = agent,
            input = input,
            attachments = attachments,
            isNewConversation = isNewConversation,
            resumeSessionId = if (isNewConversation) null else activeAgentSessionId,
            skills = turnSkills,
            // Built per agent: with native skill discovery (e.g. Claude Code) this collapses to a
            // one-line instruction, since runTurn materializes every skill where the agent's own
            // Skill tool finds it — no catalog/content duplication needed.
            systemPrompt = buildAgenticSystemPrompt(turnSkills, agentHasNativeSkillDiscovery = agent.isNativeSkillDiscoverySupported),
            agentInput = AgentAttachmentPrompt.compose(input, attachments),
            runOptions = AgentRunOptions(
                mode = selectedMode,
                permissionGate = permissionGate,
                cancellation = AgentRunCancellation(),
            ),
        )
        val stream = startTurn(request)
        currentRunJob = scope.launch {
            stream.start(scope)
            // Clear the timeline for this turn now that the turn id is bumped — any pending
            // callback from a superseded turn fails the turn check regardless of whether this
            // clear has run yet.
            turnTimeline.reset()
            // runTracked may still lower the mode (see showModeChange); this tracks the mode the turn really ran in.
            var turnMode = resolveEffectiveMode(request.runOptions.mode, agent.supportedModes)
            val changeTurn = changeReview.beginTurn()
            val changeWatch = changeReview.watch(changeTurn, scope) { turnMode }
            val result = try {
                withContext(Dispatchers.IO) {
                    runTurn(request, stream, onToolCall = { changeWatch.onActivity() }) { mode -> turnMode = mode }
                }
            } finally {
                // Also after a forced cancel, so the review leaves its running state.
                withContext(NonCancellable) {
                    changeWatch.stop()
                    changeReview.finishTurn(changeTurn, turnMode)
                }
            }
            completeTurn(request, stream, result, turnMode)
        }
    }

    /** Shows the user's message and marks the turn as running; returns the turn's event stream. */
    private fun startTurn(request: AgentTurnRequest): AgentTurnStream {
        modeNotice = null
        lastSuccessfulTurnMode = null
        isRunning = true
        isWaitingForFirstEvent = true
        // Bumped synchronously (this function isn't suspend) before any callback exists, so a
        // callback still in flight from the previous turn is rejected the moment it runs — even
        // though the timeline itself is cleared slightly later, inside the turn's coroutine.
        val turnId = turnTimeline.nextTurn()
        log.debug(
            "Agent approval: agent={} turn={} gate={} newConversation={} resume={} requested={}",
            request.agent.id,
            turnId,
            request.runOptions.permissionGate.logId,
            request.isNewConversation,
            !request.resumeSessionId.isNullOrBlank(),
            request.runOptions.mode,
        )
        if (request.isNewConversation) {
            messages = emptyList()
            activeAgentSessionId = null
            activeConversationId = UUID.randomUUID().toString()
            // Instant, deterministic title — never blank. May be replaced by a short
            // AI-generated title once refineAgentRunTitle() completes.
            conversationTitle = TitleGenerator.fallbackTitle(request.input)
        }
        messages = messages + AgentTurnMessageDTO(
            id = "user-${System.nanoTime()}",
            content = request.input,
            isUser = true,
            timestamp = Clock.System.now(),
            attachments = request.attachments,
        )
        // Lock the agent picker the moment this conversation has a turn in it — switching
        // agents mid-conversation would break session resume for the CLI actually running it.
        isAgentSelectionLocked = true
        startElapsedTimer()
        runningAgent = request.agent
        runningCancellation = request.runOptions.cancellation
        return AgentTurnStream(turnId, turnTimeline, onEvent = { isWaitingForFirstEvent = false })
            .also { activeTurnStream = it }
    }

    /** Runs the agent for one turn, blocking; call it off the UI thread. */
    private suspend fun runTurn(
        request: AgentTurnRequest,
        stream: AgentTurnStream,
        onToolCall: () -> Unit,
        onModeChanged: (AgentMode) -> Unit,
    ): Result<String> {
        val agent = request.agent
        // Attached files are read by the agent from disk, so push any unsaved editor
        // edits for them out first.
        request.attachments.forEach { attachment ->
            val path = File(workDir, attachment.relativePath).path
            if (AgentWorkspaceDocumentSessions.saveIfDirty(path) == AgentWorkspaceSaveResult.FAILED) {
                log.warn("Could not save attached file {} before sending it to the agent", attachment.relativePath)
            }
        }
        // Materialize every skill of the turn into the agent's own native skill-discovery
        // location (e.g. Claude Code's `.claude/skills/<name>/`) so its built-in Skill tool can
        // find and invoke them — not just rely on the skill text in the system prompt, which
        // the agent can only read as background instructions, not "run" as a discrete skill.
        val materialized = request.skills.map { skill -> agent.materializeSkill(skill, workDir) }
        try {
            return agent.runTracked(
                systemPrompt = request.systemPrompt,
                userInput = request.agentInput,
                workDir = workDir,
                resumeSessionId = request.resumeSessionId,
                onToken = stream::onToken,
                onToolCall = { call ->
                    stream.onToolCall(call)
                    onToolCall()
                },
                onStatus = stream::onStatus,
                onThinking = stream::onThinking,
                onApprovalRequest = { approvalRequest -> approvals.enqueue(stream.turnId, approvalRequest) },
                options = request.runOptions,
                onModeChanged = { mode, reason ->
                    onModeChanged(mode)
                    showModeChange(request, stream, mode, reason)
                },
            )
        } finally {
            // Cleanup runs regardless of whether the turn completed, failed, or was
            // cancelled — it's independent of the agent process's outcome.
            materialized.forEach { it.close() }
        }
    }

    private fun showModeChange(request: AgentTurnRequest, stream: AgentTurnStream, mode: AgentMode, reason: String?) {
        val notice = reason ?: LocalizationManager.getString(
            "agents.mode.downgraded",
            request.agent.name,
            modeLabel(request.runOptions.mode),
            modeLabel(mode),
        )
        stream.enqueue {
            if (turnTimeline.isCurrent(stream.turnId)) {
                modeNotice = notice
                // A policy refusal (reason given) applies to later turns too, so show the
                // mode the agent can really use instead of retrying every turn.
                if (reason != null) selectedMode = mode
                turnTimeline.append(stream.turnId, TurnTimelineEntry.Status(notice))
            }
        }
    }

    /** Finishes a turn once the agent returned: ends the reply, saves the record and refines a new conversation's title. */
    private suspend fun completeTurn(request: AgentTurnRequest, stream: AgentTurnStream, result: Result<String>, turnMode: AgentMode?) {
        val agent = request.agent
        val turnId = stream.turnId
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
        if (result.isSuccess && turnTimeline.isCurrent(turnId)) lastSuccessfulTurnMode = turnMode
        // A cancellation is a deliberate user action, not a failure — never surface it via
        // the same error path a genuine failure would take.
        val errorText = exception?.message?.takeIf { !isCancelled }
        approvals.denyTurn(turnId)
        isRunning = false
        isWaitingForFirstEvent = false
        if (skillDiscoveryRefresh.consumeIfReady(isRunning)) refreshSlashEntries(force = true)
        // Await full drain before the final snapshot below — run() returning doesn't mean every
        // received event has applied yet. Drains this turn's own stream, not the
        // `activeTurnStream` field: `isRunning` just flipped false, so the next turn may already
        // have replaced it — see AgentRunViewModelTurnSessionJoinRaceTest.
        stream.drain()
        val finalTimeline = turnTimeline.finish()
        releaseTurn(turnId, request.runOptions)

        // Capture (or keep) the session id so the next follow-up turn can resume this
        // exact conversation — including after a cancellation, since the underlying CLI
        // session may already have been established before the process was killed. Falls
        // back to the id we resumed with in case this agent's CLI doesn't re-emit one on
        // every turn.
        activeAgentSessionId = agent.lastExecutionSessionId ?: request.resumeSessionId

        // Best-effort token usage / duration reported by the agent's own stream for this
        // turn (e.g. Claude's "result" event). Null fields are hidden by
        // MessageComponents' token-usage row — not every agent exposes this.
        val usage = agent.lastExecutionUsage
        val response = stream.response
        finishReply(response.ifBlank { errorText.orEmpty() }, finalTimeline, isFailed = errorText != null, isCancelled = isCancelled, usage = usage)
        val record = agentTurnRecord(
            workspaceId = workspace.id,
            conversationId = activeConversationId,
            title = conversationTitle ?: TitleGenerator.fallbackTitle(request.input),
            userInput = request.input,
            attachments = request.attachments,
            response = response,
            error = errorText,
            isCancelled = isCancelled,
            agentId = agent.id,
            agentSessionId = activeAgentSessionId,
            timeline = finalTimeline,
            usage = usage,
        )
        withContext(Dispatchers.IO) { historyRepo.save(record) }
        onRunCompleted()

        // Best-effort AI title refinement — only for the first turn of a conversation,
        // fired after the fallback title/record are already persisted so it never blocks
        // (or risks corrupting) the visible run.
        if (request.isNewConversation) {
            scope.launch(Dispatchers.IO) { refineAgentRunTitle(historyRepo, record.conversationId, request.input) }
        }
    }

    /** Clears the running agent, job and cancel timer, unless a newer turn already claimed them. */
    private fun releaseTurn(turnId: Long, runOptions: AgentRunOptions) {
        // A newer turn may have started in the window after `isRunning = false`; unconditionally
        // nulling here would null *that* turn's active agent/job and cancel its own safety-net
        // timer, making its cancelRun() a silent no-op. See AgentRunViewModelTurnIsolationTest.
        if (turnTimeline.isCurrent(turnId)) {
            runningAgent = null
            runningCancellation = null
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
    }

    /**
     * Ends the streaming reply and keeps the turn's tool/thinking/text trail visible for the rest
     * of the session — in memory only, never written to the record.
     */
    private fun finishReply(content: String, timeline: List<TurnTimelineEntry>, isFailed: Boolean, isCancelled: Boolean, usage: AgentUsage? = null) {
        val messageId = "ai-${System.nanoTime()}"
        messages = messages.finishStreamingAiMessage(messageId, content, isFailed = isFailed, isCancelled = isCancelled, usage = usage)
        if (timeline.isNotEmpty()) {
            completedGroups = completedGroups + (messageId to timeline.grouped())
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
     * Cancels every coroutine this instance owns (title events, in-flight runs, the elapsed
     * timer). Owns its own [CoroutineScope] instead of the composable's `rememberCoroutineScope()`
     * — that scope outlives a single instance, so reusing it would leak coroutines whenever a
     * workspace switch replaces this instance (see `agenticRunArea`'s `remember(workspace.id)`).
     * Callers must invoke this on disposal, e.g. `DisposableEffect(viewModel) { onDispose { viewModel.close() } }`.
     */
    fun close() {
        approvals.close()
        changeReview.close()
        // Kill any orphaned OS process, same as cancelRun(). Runs on a plain thread (not
        // scope.launch, since scope.cancel() below would race with/abandon it) because this is
        // invoked synchronously from onDispose on the UI thread, and cancel() can block a few
        // seconds — fire-and-forget, we don't wait for it.
        runningAgent?.let { agent ->
            Thread({ agent.cancel() }, "agent-run-close-cancel").apply { isDaemon = true }.start()
        }
        scope.cancel()
    }
}

/** One turn's inputs, fixed when the turn starts. */
private class AgentTurnRequest(
    val agent: ExternalAgent,
    val input: String,
    val attachments: List<AgentAttachment>,
    val isNewConversation: Boolean,
    val resumeSessionId: String?,
    val skills: List<SkillDefinition>,
    val systemPrompt: String,
    val agentInput: String,
    val runOptions: AgentRunOptions,
)

/** The user message and AI reply a saved turn shows when its conversation is re-opened. */
private fun AgentRunRecord.toTurnMessages(): List<AgentTurnMessageDTO> = listOf(
    AgentTurnMessageDTO(
        id = "$id-user",
        content = userInput,
        isUser = true,
        timestamp = createdAt,
        attachments = attachments,
    ),
    AgentTurnMessageDTO(
        id = "$id-ai",
        content = response.ifBlank { error.orEmpty() },
        isUser = false,
        timestamp = createdAt,
        isFailed = error != null,
        isCancelled = isCancelled,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        totalTokens = totalTokens,
        durationMs = durationMs,
    ),
)

/**
 * How long an agent approval card waits before it is denied. Longer than chat's
 * `models.toolApprovalTimeoutMs`: nothing blocks while it waits, and the card can sit behind a
 * modal dialog. Agents that withdraw a request still clear the card sooner.
 */
internal val AGENT_APPROVAL_TIMEOUT: Duration = 10.minutes

/** How long [AgentRunViewModel.cancelRun] waits for the agent to stop before it finishes the turn itself. */
internal val AGENT_CANCEL_TIMEOUT: Duration = 8.seconds
