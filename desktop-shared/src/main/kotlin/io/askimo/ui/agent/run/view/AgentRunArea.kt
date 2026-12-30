/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.chat.dto.grouped
import io.askimo.core.config.AppConfig
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentMentionItem
import io.askimo.ui.agent.run.model.agentMentionProviders
import io.askimo.ui.agent.run.model.agentPickerStatus
import io.askimo.ui.agent.run.model.agentRunningBadgeAlpha
import io.askimo.ui.agent.run.model.failedTurnSetupAgent
import io.askimo.ui.agent.run.model.filterAgentSlashEntries
import io.askimo.ui.agent.run.model.findAgentMentionToken
import io.askimo.ui.agent.run.model.findAgentSlashToken
import io.askimo.ui.agent.run.model.removeAgentMentionToken
import io.askimo.ui.agent.run.model.replaceAgentSlashToken
import io.askimo.ui.agent.run.model.selectedAgentSetup
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.appPopupTheme
import io.askimo.ui.common.theme.clickableRounded
import io.askimo.ui.common.theme.transcriptTheme
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.util.Platform
import io.askimo.ui.voice.VoiceRecordingState
import io.askimo.ui.voice.rememberVoiceRecordingController
import io.askimo.ui.voice.voiceModelRequiredDialog
import io.askimo.ui.voice.voiceRecordingControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun agentReadinessDotColor(state: AgentReadiness?): Color = when (state) {
    AgentReadiness.READY -> MaterialTheme.colorScheme.tertiary
    AgentReadiness.NEEDS_SETUP -> MaterialTheme.colorScheme.secondary
    AgentReadiness.NOT_INSTALLED, null -> AppColors.surfaceColor(AppColors.Elevation.RECESSED)
}

/**
 * Autonomous run area — user selects an agent and describes a goal;
 * the agent decides which skills to apply based on the full skills catalog
 * injected as its system prompt context.
 */
@Composable
internal fun agenticRunArea(
    skills: List<SkillDefinition>,
    skillsLoaded: Boolean = true,
    workspace: Workspace,
    viewModel: AgentRunViewModel,
    preloadRecord: AgentRunRecord? = null,
    onPreloadConsumed: () -> Unit = {},
    newConversationRequestKey: Int = 0,
    runHistory: List<AgentRunRecord> = emptyList(),
    onSelectHistoryRecord: (AgentRunRecord) -> Unit = {},
    onDeleteHistoryRecord: (AgentRunRecord) -> Unit = {},
    onTogglePinHistoryRecord: (AgentRunRecord) -> Unit = {},
    onRefreshHistory: () -> Unit = {},
    onNavigateToSkillsSettings: () -> Unit = {},
    onAgentSkillCountChanged: (Int) -> Unit = {},
    attachmentContext: AgentAttachmentContext,
    homeHeader: (@Composable () -> Unit)? = null,
) {
    LaunchedEffect(viewModel, skills, skillsLoaded, viewModel.selectedAgentId) {
        if (skillsLoaded) {
            viewModel.updateSkills(skills)
            viewModel.refreshSlashEntries()
        }
    }
    LaunchedEffect(viewModel.slashEntries) {
        onAgentSkillCountChanged(
            viewModel.slashEntries.count { entry ->
                entry.source in setOf(
                    AgentSlashSource.AGENT_PROJECT,
                    AgentSlashSource.AGENT_PERSONAL,
                    AgentSlashSource.AGENT_PLUGIN,
                    AgentSlashSource.AGENT_BUILTIN,
                )
            },
        )
    }

    // The draft stays on the workspace-scoped view model so it survives panel collapse.
    val inputText = viewModel.draftInput
    val inputFocusRequester = remember { FocusRequester() }
    var isAgentDropdownExpanded by remember { mutableStateOf(false) }
    val agentRunningTransition = rememberInfiniteTransition(label = "agentRunningPulse")
    val agentRunningBadgePulseAlpha by agentRunningTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "agentRunningBadgePulseAlpha",
    )
    var dismissedSlashToken by remember { mutableStateOf<String?>(null) }
    var slashPickerSelectedIndex by remember { mutableStateOf(0) }
    val slashToken = remember(inputText) { findAgentSlashToken(inputText) }
    val slashTokenKey = slashToken?.let { "${it.start}:${it.query}" }
    val filteredSlashEntries = remember(viewModel.slashEntries, slashToken?.query) {
        slashToken?.let { filterAgentSlashEntries(viewModel.slashEntries, it.query) }.orEmpty()
    }
    val isSlashPickerExpanded = slashToken != null && slashTokenKey != dismissedSlashToken

    LaunchedEffect(slashToken?.start, slashToken?.query, viewModel.selectedAgentId) {
        if (slashToken != null) viewModel.refreshSlashEntries()
    }
    LaunchedEffect(slashToken?.start, slashToken?.query, filteredSlashEntries) {
        slashPickerSelectedIndex = 0
    }

    fun insertSlashEntry(entry: AgentSlashEntry) {
        val token = slashToken ?: return
        if (!entry.isInvocable) return
        viewModel.draftInput = replaceAgentSlashToken(inputText, token, entry)
        dismissedSlashToken = null
    }

    val mentionProviders = remember(attachmentContext) { agentMentionProviders(attachmentContext) }
    val mentionToken = remember(inputText, mentionProviders) {
        findAgentMentionToken(inputText, mentionProviders.mapTo(mutableSetOf()) { it.trigger })
    }
    val mentionProvider = mentionToken?.let { token -> mentionProviders.firstOrNull { it.trigger == token.trigger } }
    val mentionItems = remember(mentionProvider, mentionToken?.query) {
        mentionToken?.let { mentionProvider?.items(it.query) }.orEmpty()
    }
    var dismissedMentionToken by remember { mutableStateOf<String?>(null) }
    var mentionSelectedIndex by remember { mutableStateOf(0) }
    val isMentionPickerExpanded = !isSlashPickerExpanded && mentionItems.isNotEmpty() && mentionToken?.key != dismissedMentionToken

    LaunchedEffect(mentionToken?.key) {
        mentionSelectedIndex = mentionItems.indexOfFirst { it.isEnabled }.coerceAtLeast(0)
    }

    fun selectMention(item: AgentMentionItem) {
        val token = mentionToken ?: return
        if (!item.isEnabled) return
        mentionProvider?.select(item)
        viewModel.draftInput = removeAgentMentionToken(inputText, token)
        dismissedMentionToken = null
    }

    fun moveMentionSelection(step: Int) {
        if (mentionItems.isEmpty()) return
        mentionSelectedIndex = (mentionSelectedIndex + step).coerceIn(0, mentionItems.lastIndex)
    }

    val coroutineScope = rememberCoroutineScope()

    // Reassigned once voiceRecordingController exists (declared below) — see sendMessage().
    // Kept as a mutable cell rather than reordering declarations because sendMessage() and
    // voiceRecordingController's onTranscript callback need to reference *each other*
    // (Kotlin doesn't support forward-referencing a local val/fun from an earlier lambda).
    var cancelVoiceRecordingOnSend: () -> Unit = {}

    var autopilotConfirmReason by remember { mutableStateOf<AutopilotConfirmReason?>(null) }

    // sendMessage() is also invoked from the voice controller's remembered callback, so read the
    // attachments through a snapshot-backed holder instead of capturing a stale composition value.
    val currentAttachmentContext by rememberUpdatedState(attachmentContext)

    fun clearAttachments() {
        val context = currentAttachmentContext
        context.onAttachmentsChange(context.attachments.clear())
    }

    fun sendMessage() {
        val agent = viewModel.selectedAgent ?: return
        val text = inputText.text.trim()
        if (text.isBlank() || !viewModel.isSelectedAgentReady || viewModel.isRunning) return
        // Checked before the draft is cleared so the text stays when the mode can't run.
        if (!viewModel.ensureModeSupported(agent)) return
        if (viewModel.isAutopilotConfirmationNeeded) {
            autopilotConfirmReason = AutopilotConfirmReason.SEND
            return
        }
        // Starting a run means the user is done dictating — cancel any in-progress recording or
        // in-flight transcription now, while the mic button/shortcut can still reach it. Once
        // viewModel.isRunning flips true below, `busy = true` makes toggle() (button + shortcut)
        // a no-op, so an active recording would otherwise be stuck with no manual-stop path until
        // the 120s auto-stop.
        cancelVoiceRecordingOnSend()
        val attachments = currentAttachmentContext.selectedAttachments
        viewModel.draftInput = TextFieldValue("")
        clearAttachments()
        viewModel.sendMessage(agent, text, attachments)
    }

    // ── Voice input (🎤) ─────────────────────────────────────────────────────
    // Cache both flags off the UI thread — AppConfig.voice hits the OS keychain, mirroring
    // chatInputField's caching. Hidden entirely when disabled; unlike before, a not-yet-downloaded
    // LOCAL_WHISPER_FFM model no longer hides the mic — attempting to record instead shows
    // voiceModelRequiredDialog (see voiceRecordingController.modelDownloadPromptRequested below).
    var isVoiceInputEnabled by remember { mutableStateOf(false) }
    var isVoiceAutoSendEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val voice = withContext(Dispatchers.IO) { AppConfig.voice }
        isVoiceInputEnabled = voice.isEnabled
        isVoiceAutoSendEnabled = voice.shouldAutoSendTranscript
    }

    // Snapshot of inputText.text taken the moment live dictation first starts overwriting the
    // field (see the liveTranscript LaunchedEffect below) — null whenever we're not currently
    // live-overwriting it. See ChatInputField's matching field for the full rationale; only
    // matters for a streaming-capable STT provider (currently whisper.cpp via FFM).
    var voiceLiveBaseText by remember { mutableStateOf<String?>(null) }

    // Shared voice-recording lifecycle (mic capture, waveform, auto-stop timer, STT)
    val voiceRecordingController = rememberVoiceRecordingController(
        busy = viewModel.isRunning,
        onTranscript = { transcript ->
            val currentText = voiceLiveBaseText ?: inputText.text
            val newText = if (currentText.isBlank()) transcript else "$currentText $transcript"
            viewModel.draftInput = TextFieldValue(text = newText, selection = TextRange(newText.length))
            voiceLiveBaseText = null

            // Fully hands-free mode: run immediately instead of waiting for the user to press
            // Run. Off by default — see AppConfig.voice.autoSendTranscript.
            if (isVoiceAutoSendEnabled && newText.isNotBlank() && !viewModel.isRunning) {
                sendMessage()
            }
        },
    )
    val toggleVoiceRecording: () -> Unit = {
        if (isVoiceInputEnabled) voiceRecordingController.toggle()
    }
    cancelVoiceRecordingOnSend = { voiceRecordingController.cancelAll() }

    fun handleAgentInputShortcut(keyEvent: androidx.compose.ui.input.key.KeyEvent): Boolean {
        val shortcut = KeyMapManager.handleKeyEvent(keyEvent)
        return when {
            shortcut == KeyMapManager.AppShortcut.NEW_LINE -> {
                val cursor = inputText.selection.start
                val newText = inputText.text.substring(0, cursor) + "\n" + inputText.text.substring(cursor)
                viewModel.draftInput = TextFieldValue(text = newText, selection = TextRange(cursor + 1))
                true
            }

            shortcut == KeyMapManager.AppShortcut.SEND_MESSAGE -> {
                if (inputText.text.isNotBlank() && viewModel.isSelectedAgentReady && !viewModel.isRunning) sendMessage()
                true
            }

            shortcut == KeyMapManager.AppShortcut.ATTACH_FILE -> {
                if (!viewModel.isRunning) {
                    currentAttachmentContext.onSearchFiles()
                    true
                } else {
                    false
                }
            }

            shortcut == KeyMapManager.AppShortcut.TOGGLE_VOICE_RECORDING -> {
                if (isVoiceInputEnabled && !viewModel.isRunning) {
                    toggleVoiceRecording()
                    true
                } else {
                    false
                }
            }

            else -> false
        }
    }

    // Live captions, Siri/Alexa-style — writes the growing transcript straight into the input
    // field as it arrives, instead of only after the recording stops. Only ever fires for a
    // streaming-capable STT provider (currently whisper.cpp via FFM); liveTranscript stays blank
    // for every other provider, so this is a no-op for them.
    LaunchedEffect(voiceRecordingController.liveTranscript) {
        val transcript = voiceRecordingController.liveTranscript
        if (voiceRecordingController.voiceRecordingState == VoiceRecordingState.RECORDING && transcript.isNotBlank()) {
            val base = voiceLiveBaseText ?: inputText.text.also { voiceLiveBaseText = it }
            val combined = if (base.isBlank()) transcript else "$base $transcript"
            viewModel.draftInput = TextFieldValue(text = combined, selection = TextRange(combined.length))
        }
    }

    // Reset the live-overwrite snapshot only once IDLE (not just "left RECORDING") — leaving
    // RECORDING also fires the instant stopping transitions to TRANSCRIBING, which raced with the
    // in-flight onTranscript still needing this snapshot and caused it to double the transcript.
    LaunchedEffect(voiceRecordingController.voiceRecordingState) {
        if (voiceRecordingController.voiceRecordingState == VoiceRecordingState.IDLE) {
            voiceLiveBaseText = null
        }
    }

    // The controller is remembered without a `workspace.id` key (recreating it mid-recording
    // would just orphan the AudioRecorder), so guard against any of the identities it can be
    // implicitly tied to — workspace switch, "New chat", or preloading a past run — instead.
    // Each of these clears/replaces `inputText` without the controller knowing, so a still
    // in-flight recording/transcription must be torn down here or its (stale) transcript could
    // land in — and even auto-run against — the newly reset/preloaded goal.
    LaunchedEffect(workspace.id) {
        voiceRecordingController.cancelAll()
    }

    LaunchedEffect(attachmentContext.focusInputRequestKey) {
        if (attachmentContext.focusInputRequestKey > 0) {
            val _ = runCatching { inputFocusRequester.requestFocus() }
        }
    }

    // Parent-driven reset keeps the header independent from the run view model.
    LaunchedEffect(newConversationRequestKey) {
        if (viewModel.shouldHandleNewConversationRequest(newConversationRequestKey)) {
            voiceRecordingController.cancelAll()
            viewModel.draftInput = TextFieldValue("")
            clearAttachments()
            currentAttachmentContext.onResetActiveFileSelection()
            viewModel.startNewConversation()
        }
    }

    LaunchedEffect(preloadRecord) {
        if (preloadRecord != null) {
            voiceRecordingController.cancelAll()
            viewModel.draftInput = TextFieldValue("")
            clearAttachments()
            currentAttachmentContext.onResetActiveFileSelection()
            viewModel.preload(preloadRecord)
            onPreloadConsumed()
        }
    }

    // ── UI ───────────────────────────────────────────────────────────────────
    // Mirrors chatView's layout: a scrollable transcript takes the remaining
    // vertical space, with a single chat input pinned to the bottom.
    val transcriptScroll = rememberScrollState()

    // Auto-scroll to the bottom as new content streams in.
    LaunchedEffect(viewModel.messages.size, viewModel.messages.lastOrNull()?.content, viewModel.timeline.size) {
        transcriptScroll.animateScrollTo(transcriptScroll.maxValue)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor()),
    ) {
        val nonBlockingWarning = viewModel.selectedAgentWarning
        if (nonBlockingWarning != null) {
            val warningText = stringResource(nonBlockingWarning.messageKey, *nonBlockingWarning.args.toTypedArray())
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.small),
                color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
                shape = MaterialTheme.shapes.small,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.medium, vertical = Spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        text = warningText,
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    val fixLabelKey = nonBlockingWarning.fixActionLabelKey
                    val onFix = nonBlockingWarning.onFix
                    if (fixLabelKey != null && onFix != null) {
                        TextButton(
                            onClick = {
                                coroutineScope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { onFix() }
                                    } finally {
                                        viewModel.refreshAgentStates()
                                    }
                                }
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(text = stringResource(fixLabelKey), style = AppTextStyles.caption)
                        }
                    }
                }
            }
        }

        viewModel.conversationTitle?.let { titleText ->
            Column(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.small),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    themedTooltip(text = stringResource("agents.view.back.to.history")) {
                        IconButton(
                            onClick = { viewModel.startNewConversation() },
                            enabled = !viewModel.isRunning,
                            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource("agents.view.back.to.history"),
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    viewModel.selectedAgentRaw?.let { agent ->
                        themedTooltip(text = agent.name) {
                            agentIdentityBadge(
                                kind = agent.kind,
                                readiness = viewModel.agentStateMap[agent.id],
                            )
                        }
                    }
                    themedTooltip(text = titleText, modifier = Modifier.weight(1f)) {
                        Text(
                            text = titleText,
                            style = AppTextStyles.viewTitle,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(transcriptScroll)
                    .padding(end = Spacing.small),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                        .fillMaxWidth()
                        .padding(start = Spacing.medium, end = Spacing.extraSmall, top = Spacing.small, bottom = Spacing.large),
                    verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                ) {
                    // ── Agent setup hint (needs auth) ────────────────────────────────────
                    if (viewModel.agentStateMap[viewModel.selectedAgentRaw?.id] == AgentReadiness.NEEDS_SETUP) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Column(modifier = Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                Text(
                                    text = viewModel.selectedAgentRaw?.configurationHint.orEmpty(),
                                    style = AppTextStyles.caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                    viewModel.selectedAgentRaw?.let { agent -> agentSetupButton(agent) }
                                    TextButton(
                                        onClick = {
                                            viewModel.selectedAgentRaw?.let { agent ->
                                                viewModel.refreshAgentStates(recheckAgentId = agent.id)
                                            }
                                        },
                                    ) {
                                        Text(stringResource("agents.footer.check.again"), style = AppTextStyles.caption)
                                    }
                                }
                            }
                        }
                    }

                    // ── Conversation transcript — shared bubble/timeline building blocks with
                    // ChatView, but a slimmer orchestration composable (see AgentMessageList.kt) ──
                    if (viewModel.messages.isNotEmpty() || viewModel.isRunning) {
                        // Live, chronologically-ordered view of the *current* turn — tool
                        // calls, thinking, response text, and status, interleaved exactly as
                        // the agent's stream reported them, with consecutive same-kind items
                        // collapsed into one group — is rendered by agentMessageList itself
                        // (liveTimelineGroups/isRunning below), keeping streaming content in
                        // chronological order.
                        transcriptTheme {
                            agentMessageList(
                                messages = viewModel.messages,
                                workspaceRoot = remember(workspace.path) { File(workspace.path) },
                                isRunning = viewModel.isRunning,
                                isWaitingForFirstEvent = viewModel.isWaitingForFirstEvent,
                                thinkingElapsedSeconds = viewModel.elapsedSeconds,
                                liveTimelineGroups = viewModel.timeline.grouped(),
                                completedGroupsByMessageId = viewModel.completedGroups,
                                setupAgent = failedTurnSetupAgent(viewModel.messages, viewModel.selectedAgentRaw),
                            )
                        }
                    } else {
                        // ── Home screen: this workspace's run history — shown before the
                        // first message is sent, or after returning here via the back
                        // button. Replaces the old side-panel "History" tab so past runs
                        // are the first thing visible, not hidden behind a tab click.
                        homeHeader?.invoke()
                        var isSessionSearchVisible by remember { mutableStateOf(false) }
                        var sessionQuery by remember(workspace.id) { mutableStateOf("") }
                        val filteredHistory = remember(runHistory, sessionQuery) {
                            filterRunHistory(runHistory, sessionQuery)
                        }
                        agentRunSessionsHeader(
                            isSearchVisible = isSessionSearchVisible,
                            query = sessionQuery,
                            onQueryChange = { sessionQuery = it },
                            onToggleSearch = {
                                isSessionSearchVisible = !isSessionSearchVisible
                                if (!isSessionSearchVisible) sessionQuery = ""
                            },
                            onRefresh = onRefreshHistory,
                        )
                        if (sessionQuery.isNotBlank() && filteredHistory.isEmpty()) {
                            Text(
                                text = stringResource("agents.view.sessions.search.empty", sessionQuery),
                                style = AppTextStyles.caption,
                                color = AppColors.tertiaryIconColor(),
                            )
                        } else {
                            agentRunHistoryList(
                                runHistory = filteredHistory,
                                agentNameById = { agentId -> viewModel.allAgents.firstOrNull { it.id == agentId }?.name },
                                onSelectRecord = onSelectHistoryRecord,
                                onDeleteRecord = onDeleteHistoryRecord,
                                onTogglePinRecord = onTogglePinHistoryRecord,
                            )
                        }
                    }
                }
            }

            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(transcriptScroll),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
                style = AppComponents.scrollbarStyle(),
            )
        }

        viewModel.pendingAgentApprovals.firstOrNull()?.let { request ->
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    modifier = Modifier
                        .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                    colors = AppColors.cardColors(AppColors.Elevation.ACCENT),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Spacing.medium),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                        ) {
                            Text(
                                text = stringResource("chat.tool.approval.prompt", request.toolName),
                                style = AppTextStyles.caption,
                            )
                            request.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                                Text(
                                    text = detail.take(600),
                                    style = AppTextStyles.caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            request.actions
                                .sortedBy { action ->
                                    when (action.effect) {
                                        AgentApprovalEffect.DENY -> 0
                                        AgentApprovalEffect.ALLOW_SESSION -> 1
                                        AgentApprovalEffect.ALLOW -> 2
                                        AgentApprovalEffect.OTHER -> 3
                                    }
                                }
                                .forEach { action ->
                                    val onClick = {
                                        viewModel.resolveAgentApproval(request.requestId, action.id)
                                    }
                                    if (action.effect == AgentApprovalEffect.ALLOW) {
                                        primaryButton(onClick = onClick) {
                                            Text(stringResource(action.labelKey))
                                        }
                                    } else {
                                        secondaryButton(onClick = onClick) {
                                            Text(stringResource(action.labelKey))
                                        }
                                    }
                                }
                        }
                    }
                }
            }
        }

        autopilotConfirmReason?.let { reason ->
            autopilotConfirmDialog(
                agentName = viewModel.selectedAgent?.name.orEmpty(),
                onConfirm = {
                    autopilotConfirmReason = null
                    when (reason) {
                        AutopilotConfirmReason.SELECT -> viewModel.selectMode(AgentMode.AUTOPILOT, confirmed = true)

                        AutopilotConfirmReason.SEND -> {
                            viewModel.confirmAutopilot()
                            sendMessage()
                        }
                    }
                },
                onDismiss = { autopilotConfirmReason = null },
            )
        }

        // ── Persistent chat input — pinned to the bottom ────────────────────────
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.small, bottom = Spacing.large),
            ) {
                agentModeStatusBar(
                    notice = viewModel.modeNotice,
                    canImplementPlan = viewModel.canImplementPlan,
                    onDismissNotice = viewModel::dismissModeNotice,
                    onImplementPlan = viewModel::implementPlan,
                )
                val agentInputInteractionSource = remember { MutableInteractionSource() }
                val isAgentInputFocused by agentInputInteractionSource.collectIsFocusedAsState()
                val agentInputBorderColor = if (isAgentInputFocused) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(if (isAgentInputFocused) 2.dp else 1.dp, agentInputBorderColor, RoundedCornerShape(4.dp))
                        .clip(RoundedCornerShape(4.dp)),
                ) {
                    if (!attachmentContext.attachments.isEmpty || attachmentContext.activeAttachment != null) {
                        agentAttachmentChips(
                            attachments = attachmentContext.pinnedAttachments,
                            activeAttachment = attachmentContext.activeAttachment,
                            isActiveAttachmentPinned = attachmentContext.isActiveAttachmentPinned,
                            isActiveAttachmentSelected = attachmentContext.isActiveFileSelected,
                            canPinActiveAttachment = attachmentContext.canPinActiveAttachment,
                            enabled = !viewModel.isRunning,
                            onRemove = { attachmentContext.onAttachmentsChange(attachmentContext.attachments.remove(it)) },
                            onToggleActiveAttachment = attachmentContext.onActiveFileToggle,
                            onPinActiveAttachment = attachmentContext::pinActiveAttachment,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = Spacing.small, end = Spacing.small, top = Spacing.small),
                        )
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { viewModel.draftInput = it },
                            placeholder = { Text(stringResource("agents.agentic.goal.placeholder"), style = AppTextStyles.input) },
                            textStyle = AppTextStyles.input,
                            enabled = !viewModel.isRunning,
                            modifier = Modifier.fillMaxWidth()
                                .focusRequester(inputFocusRequester)
                                .onImeAwarePreviewKeyEvent(inputText.composition) { keyEvent ->
                                    if (isSlashPickerExpanded) {
                                        when (keyEvent.key) {
                                            Key.DirectionDown -> {
                                                if (filteredSlashEntries.isNotEmpty()) {
                                                    slashPickerSelectedIndex = (slashPickerSelectedIndex + 1).coerceAtMost(filteredSlashEntries.lastIndex)
                                                }
                                                true
                                            }

                                            Key.DirectionUp -> {
                                                if (filteredSlashEntries.isNotEmpty()) {
                                                    slashPickerSelectedIndex = (slashPickerSelectedIndex - 1).coerceAtLeast(0)
                                                }
                                                true
                                            }

                                            Key.Enter, Key.Tab -> {
                                                filteredSlashEntries.getOrNull(slashPickerSelectedIndex)?.let(::insertSlashEntry)
                                                true
                                            }

                                            Key.Escape -> {
                                                dismissedSlashToken = slashTokenKey
                                                true
                                            }

                                            else -> handleAgentInputShortcut(keyEvent)
                                        }
                                    } else if (isMentionPickerExpanded) {
                                        when (keyEvent.key) {
                                            Key.DirectionDown -> {
                                                moveMentionSelection(1)
                                                true
                                            }

                                            Key.DirectionUp -> {
                                                moveMentionSelection(-1)
                                                true
                                            }

                                            Key.Enter, Key.Tab -> {
                                                mentionItems.getOrNull(mentionSelectedIndex)?.let(::selectMention)
                                                true
                                            }

                                            Key.Escape -> {
                                                dismissedMentionToken = mentionToken?.key
                                                true
                                            }

                                            else -> handleAgentInputShortcut(keyEvent)
                                        }
                                    } else {
                                        handleAgentInputShortcut(keyEvent)
                                    }
                                },
                            minLines = 4,
                            maxLines = 10,
                            interactionSource = agentInputInteractionSource,
                            // Border is provided by the outer container above; keep this one
                            // transparent (same pattern as chatInputField).
                            colors = AppColors.outlinedTextFieldColors(
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                            ),
                        )

                        if (isSlashPickerExpanded) {
                            AppComponents.anchoredPopup(
                                positionProvider = remember { AboveAnchorPopupPositionProvider(0) },
                                onDismissRequest = { dismissedSlashToken = slashTokenKey },
                                properties = PopupProperties(focusable = false),
                                modifier = Modifier.widthIn(max = 560.dp),
                            ) {
                                agentSlashPickerContent(
                                    entries = filteredSlashEntries,
                                    selectedIndex = slashPickerSelectedIndex,
                                    isLoading = viewModel.isLoadingSlashEntries,
                                    discoveryError = viewModel.slashDiscoveryError,
                                    showCopilotManagementHint = viewModel.selectedAgentRaw?.kind == AgentKind.COPILOT,
                                    onSelect = { index, entry ->
                                        slashPickerSelectedIndex = index
                                        insertSlashEntry(entry)
                                    },
                                    onManageAskimoSkills = onNavigateToSkillsSettings,
                                )
                            }
                        }

                        if (isMentionPickerExpanded) {
                            AppComponents.anchoredPopup(
                                positionProvider = remember { AboveAnchorPopupPositionProvider(0) },
                                onDismissRequest = { dismissedMentionToken = mentionToken?.key },
                                properties = PopupProperties(focusable = false),
                            ) {
                                agentMentionPickerContent(
                                    title = stringResource("agents.mention.openFiles.title"),
                                    items = mentionItems,
                                    selectedIndex = mentionSelectedIndex,
                                    onSelect = { index, item ->
                                        mentionSelectedIndex = index
                                        selectMention(item)
                                        val _ = runCatching { inputFocusRequester.requestFocus() }
                                    },
                                )
                            }
                        }
                    }

                    // ── Controls bar: [attach] [mode] [agent] [setup] <spacer> [voice] [send] — a
                    // separate bar below the text, not an overlay on top of it (see above) ──
                    agentInputControlsBar(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = Spacing.small, end = Spacing.small, bottom = Spacing.extraSmall),
                        leading = {
                            agentAttachButton(
                                context = attachmentContext,
                                enabled = !viewModel.isRunning,
                            )

                            agentModePicker(
                                selectedMode = viewModel.selectedMode,
                                effectiveMode = viewModel.effectiveMode,
                                agent = viewModel.selectedAgent,
                                enabled = !viewModel.isRunning,
                                onSelect = { mode ->
                                    if (mode == AgentMode.AUTOPILOT && !viewModel.isAutopilotConfirmed) {
                                        autopilotConfirmReason = AutopilotConfirmReason.SELECT
                                    } else {
                                        viewModel.selectMode(mode)
                                    }
                                },
                            )

                            // Compact agent picker — locked once the conversation has a turn in it
                            // (fresh run or re-opened history), so it can't be switched mid-session.
                            val isAgentPickerEnabled = viewModel.allAgents.isNotEmpty() &&
                                !viewModel.isRunning &&
                                !viewModel.isAgentSelectionLocked
                            val selectedAgent = viewModel.selectedAgentRaw
                            val selectedAgentReadiness = selectedAgent?.let { viewModel.agentStateMap[it.id] }
                            val selectedAgentStatus = when {
                                selectedAgent == null -> stringResource("agents.view.agent.not.installed")

                                selectedAgentReadiness == AgentReadiness.NOT_INSTALLED ->
                                    stringResource("agents.view.agent.not.installed")

                                selectedAgentReadiness == AgentReadiness.NEEDS_SETUP -> stringResource("agents.footer.needs.setup")

                                selectedAgentReadiness == AgentReadiness.READY -> stringResource("agents.footer.ready")

                                else -> stringResource("agents.footer.checking")
                            }
                            val visibleSelectedAgentStatus =
                                agentPickerStatus(viewModel.isRunning, selectedAgentStatus)
                            val isSelectedAgentReady = selectedAgentReadiness == AgentReadiness.READY && !viewModel.isRunning
                            val agentPickerTooltip = buildString {
                                append(selectedAgent?.name ?: stringResource("agents.view.no.agent"))
                                if (visibleSelectedAgentStatus.isNotBlank()) {
                                    append(" · ")
                                    append(visibleSelectedAgentStatus)
                                }
                                if (viewModel.isAgentSelectionLocked) {
                                    append("\n")
                                    append(stringResource("agents.view.agent.locked"))
                                }
                            }
                            Box {
                                themedTooltip(text = agentPickerTooltip) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
                                        border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
                                        modifier = Modifier
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = agentPickerTooltip
                                            }
                                            .clickableRounded(
                                                shape = MaterialTheme.shapes.small,
                                                enabled = isAgentPickerEnabled,
                                                onClick = { isAgentDropdownExpanded = true },
                                            )
                                            .pointerHoverIcon(if (isAgentPickerEnabled) PointerIcon.Hand else PointerIcon.Default),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                        ) {
                                            if (selectedAgent != null) {
                                                agentIdentityBadge(
                                                    kind = selectedAgent.kind,
                                                    readiness = selectedAgentReadiness,
                                                    modifier = Modifier.alpha(
                                                        agentRunningBadgeAlpha(
                                                            viewModel.isRunning,
                                                            agentRunningBadgePulseAlpha,
                                                        ),
                                                    ),
                                                )
                                            } else {
                                                Text(
                                                    text = "?",
                                                    style = AppTextStyles.hint,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            if (!isSelectedAgentReady && visibleSelectedAgentStatus.isNotBlank()) {
                                                Text(
                                                    text = visibleSelectedAgentStatus,
                                                    style = AppTextStyles.hint,
                                                    color = if (
                                                        !viewModel.isRunning &&
                                                        selectedAgentReadiness in setOf(
                                                            AgentReadiness.NOT_INSTALLED,
                                                            AgentReadiness.NEEDS_SETUP,
                                                        )
                                                    ) {
                                                        MaterialTheme.colorScheme.error
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    maxLines = 1,
                                                )
                                            }
                                            if (isAgentPickerEnabled) {
                                                Icon(
                                                    Icons.Default.ExpandMore,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(12.dp),
                                                    tint = AppColors.secondaryIconColor(),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (isAgentDropdownExpanded) {
                                    val gapPx = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
                                    AppComponents.anchoredPopup(
                                        positionProvider = remember(gapPx) { AboveAnchorPopupPositionProvider(gapPx) },
                                        onDismissRequest = { isAgentDropdownExpanded = false },
                                    ) {
                                        Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                                            viewModel.allAgents.forEach { agent ->
                                                val agentState = viewModel.agentStateMap[agent.id]
                                                val agentStatus = when {
                                                    agent.id == selectedAgent?.id && viewModel.isRunning -> ""

                                                    agentState == AgentReadiness.NOT_INSTALLED ->
                                                        stringResource("agents.view.agent.not.installed")

                                                    agentState == AgentReadiness.NEEDS_SETUP ->
                                                        stringResource("agents.footer.needs.setup")

                                                    agentState == AgentReadiness.READY -> stringResource("agents.footer.ready")

                                                    else -> stringResource("agents.footer.checking")
                                                }
                                                DropdownMenuItem(
                                                    text = {
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            agentIdentityBadge(
                                                                kind = agent.kind,
                                                                readiness = agentState,
                                                                modifier = Modifier.alpha(
                                                                    agentRunningBadgeAlpha(
                                                                        agent.id == selectedAgent?.id && viewModel.isRunning,
                                                                        agentRunningBadgePulseAlpha,
                                                                    ),
                                                                ),
                                                            )
                                                            Text(
                                                                text = agent.name,
                                                            )
                                                            if (agentStatus.isNotBlank()) {
                                                                Text(text = agentStatus, style = AppTextStyles.hint)
                                                            }
                                                            if (agent.id == selectedAgent?.id) {
                                                                Icon(
                                                                    imageVector = Icons.Default.Check,
                                                                    contentDescription = null,
                                                                    modifier = Modifier.size(16.dp),
                                                                    tint = AppColors.secondaryIconColor(),
                                                                )
                                                            }
                                                        }
                                                    },
                                                    onClick = {
                                                        if (isAgentPickerEnabled) {
                                                            viewModel.selectAgent(agent.id)
                                                        }
                                                        isAgentDropdownExpanded = false
                                                    },
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            selectedAgentSetup(selectedAgent, selectedAgentReadiness)?.let { agent -> agentSetupIconButton(agent) }
                        },
                        trailing = {
                            // ── Voice input (🎤) — hidden entirely when disabled in Settings > Voice ──
                            // Placed right beside Send. Live captions (when supported —
                            // see StreamingSpeechToTextService) are written directly into the input field.
                            if (isVoiceInputEnabled) {
                                voiceRecordingControls(
                                    controller = voiceRecordingController,
                                    enabled = !viewModel.isRunning,
                                )
                            }

                            // Send / Stop button — while a turn is running this becomes an active
                            // "Stop" control (previously just a disabled decorative Refresh icon)
                            // so the user can interrupt a long-running/stuck agent process.
                            IconButton(
                                onClick = {
                                    if (viewModel.isRunning) {
                                        viewModel.cancelRun()
                                    } else {
                                        sendMessage()
                                    }
                                },
                                enabled = viewModel.isRunning ||
                                    (viewModel.isSelectedAgentReady && inputText.text.isNotBlank()),
                                colors = AppColors.primaryIconButtonColors(),
                                modifier = Modifier
                                    .size(36.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = if (viewModel.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = if (viewModel.isRunning) {
                                        stringResource("agents.view.stop")
                                    } else {
                                        stringResource("agents.agentic.run")
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    // ── Voice model-required dialog ──────────────────────────────────────────
    // See ChatInputField.kt's matching dialog for the full rationale — shown instead of
    // starting a recording when the configured STT provider needs a one-time model download.
    if (voiceRecordingController.isModelDownloadPromptRequested) {
        voiceModelRequiredDialog(onDismiss = voiceRecordingController::dismissModelDownloadPrompt)
    }
}

/**
 * Keeps input controls visible at narrow widths. When both groups fit, they share one row with
 * the leading controls on the left and the trailing controls on the right. Otherwise, the
 * trailing group moves to a second, right-aligned row; either group can wrap its own contents.
 */
@Composable
private fun agentInputControlsBar(
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val gapDp = Spacing.extraSmall
    Layout(
        content = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(gapDp),
                verticalArrangement = Arrangement.spacedBy(gapDp),
                itemVerticalAlignment = Alignment.CenterVertically,
                content = { leading() },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(gapDp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(gapDp),
                itemVerticalAlignment = Alignment.CenterVertically,
                content = { trailing() },
            )
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val gap = gapDp.roundToPx()
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val leadingPlaceable = measurables[0].measure(childConstraints)
        val trailingPlaceable = measurables[1].measure(childConstraints)
        val oneLineWidth = leadingPlaceable.width + gap + trailingPlaceable.width
        val width = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            oneLineWidth.coerceAtLeast(constraints.minWidth)
        }
        val canFitOneLine = oneLineWidth <= width
        val height = if (canFitOneLine) {
            maxOf(leadingPlaceable.height, trailingPlaceable.height)
        } else {
            leadingPlaceable.height + gap + trailingPlaceable.height
        }
        val constrainedHeight = height.coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(width, constrainedHeight) {
            val trailingX = width - trailingPlaceable.width
            if (canFitOneLine) {
                leadingPlaceable.placeRelative(0, (constrainedHeight - leadingPlaceable.height) / 2)
                trailingPlaceable.placeRelative(trailingX, (constrainedHeight - trailingPlaceable.height) / 2)
            } else {
                leadingPlaceable.placeRelative(0, 0)
                trailingPlaceable.placeRelative(trailingX, leadingPlaceable.height + gap)
            }
        }
    }
}

// ── Skills-as-context pill ──────────────────────────────────────────────────
@Composable
internal fun skillsContextPill(
    skills: List<SkillDefinition>,
    agentSkillCount: Int = 0,
    onNavigateToSkillsSettings: () -> Unit,
    maxVisibleSkills: Int = 4,
) {
    var isSkillsListExpanded by remember { mutableStateOf(false) }

    if (skills.isNotEmpty() || agentSkillCount > 0) {
        var pillHeightPx by remember { mutableStateOf(0) }
        Box {
            Surface(
                color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .clickableRounded(shape = MaterialTheme.shapes.small, onClick = { isSkillsListExpanded = true })
                    .pointerHoverIcon(PointerIcon.Hand)
                    .onGloballyPositioned { coordinates -> pillHeightPx = coordinates.size.height },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Icon(
                        Icons.Default.Extension,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        if (skills.isNotEmpty()) {
                            Text(
                                text = stringResource("agents.agentic.skills.available", skills.size),
                                style = AppTextStyles.hint,
                            )
                        }
                        if (agentSkillCount > 0) {
                            Text(
                                text = stringResource("agents.agentic.agent.skills.available", agentSkillCount),
                                style = AppTextStyles.hint,
                            )
                        }
                    }
                    val maxVisible = maxVisibleSkills.coerceAtLeast(0)
                    skills.take(maxVisible).forEach { skill ->
                        Surface(
                            color = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                            shape = MaterialTheme.shapes.extraSmall,
                        ) {
                            Text(
                                text = skill.name,
                                style = AppTextStyles.hint,
                                modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
                                maxLines = 1,
                            )
                        }
                    }
                    if (skills.size > maxVisible) {
                        Text(
                            text = "+${skills.size - maxVisible}",
                            style = AppTextStyles.hint,
                        )
                    }
                    Icon(
                        Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (isSkillsListExpanded) {
                freezeTerminalWhileShown()
                val skillsListState = rememberLazyListState()
                Popup(
                    alignment = Alignment.TopStart,
                    offset = IntOffset(0, pillHeightPx + with(LocalDensity.current) { 4.dp.roundToPx() }),
                    onDismissRequest = { isSkillsListExpanded = false },
                    properties = PopupProperties(focusable = true),
                ) {
                    appPopupTheme {
                        Surface(
                            modifier = Modifier.width(380.dp),
                            color = AppColors.popupContainerColor(),
                            border = AppColors.popupBorderStroke(),
                            shape = RoundedCornerShape(8.dp),
                            tonalElevation = AppColors.popupSurfaceTonalElevation,
                            shadowElevation = AppColors.popupElevation,
                        ) {
                            Column {
                                if (agentSkillCount > 0) {
                                    Text(
                                        text = stringResource("agents.agentic.agent.skills.available", agentSkillCount),
                                        style = AppTextStyles.hint,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                    )
                                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                                }
                                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                                    LazyColumn(
                                        state = skillsListState,
                                        modifier = Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(
                                            top = Spacing.extraSmall,
                                            bottom = Spacing.extraSmall,
                                            end = 10.dp,
                                        ),
                                    ) {
                                        items(skills) { skill ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable(onClick = { isSkillsListExpanded = false })
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                                verticalAlignment = Alignment.Top,
                                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                            ) {
                                                Icon(
                                                    Icons.Default.Extension,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp).padding(top = Spacing.micro),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Column {
                                                    Text(
                                                        text = skill.name,
                                                        style = AppTextStyles.bodyCompact,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (skill.description.isNotBlank()) {
                                                        Text(
                                                            text = skill.description,
                                                            style = AppTextStyles.hint,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    VerticalScrollbar(
                                        adapter = rememberScrollbarAdapter(skillsListState),
                                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
                                        style = AppComponents.scrollbarStyle(),
                                    )
                                }

                                // ── Sticky footer — always visible, outside the scroll area ──
                                HorizontalDivider(color = AppColors.codeBlockBorderColor())
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            onClick = {
                                                isSkillsListExpanded = false
                                                onNavigateToSkillsSettings()
                                            },
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = Spacing.medium, vertical = Spacing.medium),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource("agents.view.manage"),
                                        style = AppTextStyles.body,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        Surface(
            color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
            shape = MaterialTheme.shapes.small,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Icon(
                    Icons.Default.Extension,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = AppColors.tertiaryIconColor(),
                )
                Text(
                    text = stringResource("agents.agentic.no.skills.hint"),
                    style = AppTextStyles.hint,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onNavigateToSkillsSettings,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text(text = stringResource("agents.view.manage"), style = AppTextStyles.hint)
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.agentSlashPickerContent(
    entries: List<AgentSlashEntry>,
    selectedIndex: Int,
    isLoading: Boolean,
    discoveryError: String?,
    showCopilotManagementHint: Boolean,
    onSelect: (Int, AgentSlashEntry) -> Unit,
    onManageAskimoSkills: () -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .padding(vertical = Spacing.extraSmall),
    ) {
        Text(
            text = stringResource("agents.slash.title"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
        )
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        if (isLoading) {
            Text(
                text = stringResource("agents.slash.loading"),
                style = AppTextStyles.hint,
                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
            )
        }
        if (discoveryError != null) {
            Text(
                text = stringResource("agents.slash.discovery.failed", discoveryError),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (entries.isEmpty()) {
            Text(
                text = stringResource("agents.slash.empty"),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
            )
        } else {
            val listState = rememberLazyListState()
            Box(modifier = Modifier.heightIn(max = 320.dp)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = Spacing.extraSmall),
                ) {
                    itemsIndexed(
                        items = entries,
                        key = { _, entry -> "${entry.source.name}-${entry.name}" },
                    ) { index, entry ->
                        val source = entry.source
                        val isSelected = index == selectedIndex
                        val isEnabled = entry.isInvocable
                        val contentColor = if (isEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            AppColors.disabledContentColor()
                        }
                        val supportingColor = if (isEnabled) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            AppColors.disabledContentColor()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isSelected) {
                                        AppColors.surfaceColor(AppColors.Elevation.SELECTED)
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .clickable(
                                    enabled = isEnabled,
                                    onClick = { onSelect(index, entry) },
                                )
                                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            Icon(
                                Icons.Default.Extension,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp).padding(top = Spacing.micro),
                                tint = supportingColor,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "/${entry.name}",
                                        style = AppTextStyles.bodyCompact,
                                        color = contentColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    slashSourceBadge(source)
                                }
                                if (entry.description.isNotBlank()) {
                                    Text(
                                        text = entry.description,
                                        style = AppTextStyles.hint,
                                        color = supportingColor,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (entry.inputHint.isNotBlank()) {
                                    Text(
                                        text = stringResource("agents.slash.input.hint", entry.inputHint),
                                        style = AppTextStyles.hint,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                entry.location?.let { location ->
                                    Text(
                                        text = location,
                                        style = AppTextStyles.hint,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clickable { Platform.openInFileManager(File(location)) }
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    )
                                }
                                if (source == AgentSlashSource.AGENT_BUILTIN) {
                                    Text(
                                        text = stringResource("agents.slash.builtin.auto"),
                                        style = AppTextStyles.hint,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
                    style = AppComponents.scrollbarStyle(),
                )
            }
        }

        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onManageAskimoSkills)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource("agents.slash.manage.askimo"),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.primary,
            )
            if (showCopilotManagementHint) {
                Text(
                    text = stringResource("agents.slash.manage.copilot"),
                    style = AppTextStyles.hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun slashSourceBadge(source: AgentSlashSource) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = stringResource(source.labelKey()),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
        )
    }
}

private fun AgentSlashSource.labelKey(): String = when (this) {
    AgentSlashSource.ASKIMO -> "agents.slash.source.askimo"
    AgentSlashSource.AGENT_PROJECT -> "agents.slash.source.project"
    AgentSlashSource.AGENT_PERSONAL -> "agents.slash.source.personal"
    AgentSlashSource.AGENT_PLUGIN -> "agents.slash.source.plugin"
    AgentSlashSource.AGENT_BUILTIN -> "agents.slash.source.builtin"
    AgentSlashSource.COMMAND -> "agents.slash.source.command"
}

private enum class AutopilotConfirmReason { SELECT, SEND }
