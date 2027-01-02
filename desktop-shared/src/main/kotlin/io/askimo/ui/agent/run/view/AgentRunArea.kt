/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.agent.run.state.agentConversationResetEffects
import io.askimo.ui.agent.run.state.agentSkillsEffects
import io.askimo.ui.agent.run.state.agentVoiceInputEffects
import io.askimo.ui.agent.run.state.rememberAgentInputPickersState
import io.askimo.ui.agent.run.state.rememberAgentRunInputController
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.voice.rememberVoiceRecordingController
import io.askimo.ui.voice.voiceModelRequiredDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    onAgentSkillsChanged: (List<AgentSlashEntry>) -> Unit = {},
    attachmentContext: AgentAttachmentContext,
    homeHeader: (@Composable () -> Unit)? = null,
    onShowAgentChangeDiff: (String) -> Unit = {},
) {
    agentSkillsEffects(viewModel, skills, skillsLoaded, onAgentSkillsChanged)
    val pickers = rememberAgentInputPickersState(viewModel, attachmentContext)
    val input = rememberAgentRunInputController(viewModel, attachmentContext)
    val voice = rememberVoiceRecordingController(busy = viewModel.isRunning, onTranscript = input::onVoiceTranscript)
    input.bindVoiceRecording(cancel = voice::cancelAll, toggle = voice::toggle)
    agentVoiceInputEffects(input, voice, workspace.id)

    val inputFocusRequester = remember { FocusRequester() }
    LaunchedEffect(attachmentContext.focusInputRequestKey) {
        if (attachmentContext.focusInputRequestKey > 0) {
            val _ = runCatching { inputFocusRequester.requestFocus() }
        }
    }
    agentConversationResetEffects(input, newConversationRequestKey, preloadRecord, onPreloadConsumed)

    // Mirrors chatView's layout: a scrollable transcript takes the remaining vertical space, with a
    // single input pinned to the bottom. It scrolls to the bottom as new content streams in.
    val transcriptScroll = rememberScrollState()
    LaunchedEffect(viewModel.messages.size, viewModel.messages.lastOrNull()?.content, viewModel.timeline.size) {
        transcriptScroll.animateScrollTo(transcriptScroll.maxValue)
    }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor()),
    ) {
        viewModel.selectedAgentWarning?.let { warning ->
            agentWarningBanner(
                warning = warning,
                onFix = { fix -> coroutineScope.applyAgentWarningFix(fix, viewModel) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        viewModel.conversationTitle?.let { title ->
            agentConversationHeader(title = title, viewModel = viewModel, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        agentRunTranscript(
            viewModel = viewModel,
            workspace = workspace,
            scrollState = transcriptScroll,
            runHistory = runHistory,
            onSelectHistoryRecord = onSelectHistoryRecord,
            onDeleteHistoryRecord = onDeleteHistoryRecord,
            onTogglePinHistoryRecord = onTogglePinHistoryRecord,
            onRefreshHistory = onRefreshHistory,
            homeHeader = homeHeader,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        val windowId = LocalAskimoWindowId.current.value
        agentChangeReviewCard(
            review = viewModel.changeReview,
            onShowDiff = onShowAgentChangeDiff,
            onOpenFile = { file -> EventBus.post(OpenFileInEditorEvent(file.path, windowId = windowId)) },
            onDeny = viewModel::stopAndDeny,
        )
        viewModel.pendingAgentApprovals.firstOrNull()?.let { request ->
            agentApprovalCard(request = request, onResolve = { actionId -> viewModel.resolveAgentApproval(request.requestId, actionId) })
        }
        if (input.autopilotConfirmReason != null) {
            autopilotConfirmDialog(
                agentName = viewModel.selectedAgent?.name.orEmpty(),
                onConfirm = input::confirmAutopilot,
                onDismiss = input::dismissAutopilotConfirmation,
            )
        }
        agentRunInputArea(
            viewModel = viewModel,
            input = input,
            pickers = pickers,
            voice = voice,
            attachmentContext = attachmentContext,
            focusRequester = inputFocusRequester,
            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
        )
    }

    // Shown instead of starting a recording when the speech service needs a one-time model download.
    if (voice.isModelDownloadPromptRequested) {
        voiceModelRequiredDialog(onDismiss = voice::dismissModelDownloadPrompt)
    }
}

/** Runs the warning's fix off the UI thread, then re-checks the agents whether or not it worked. */
private fun CoroutineScope.applyAgentWarningFix(fix: () -> Unit, viewModel: AgentRunViewModel) {
    launch {
        try {
            withContext(Dispatchers.IO) { fix() }
        } finally {
            viewModel.refreshAgentStates()
        }
    }
}
