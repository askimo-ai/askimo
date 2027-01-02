/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.ui.agent.run.model.agentOwnedSkills
import io.askimo.ui.voice.VoiceRecordingController
import io.askimo.ui.voice.VoiceRecordingState

/** Hands the loaded skills to [viewModel] and reports the agent's own skills. */
@Composable
internal fun agentSkillsEffects(
    viewModel: AgentRunViewModel,
    skills: List<SkillDefinition>,
    skillsLoaded: Boolean,
    onAgentSkillsChanged: (List<AgentSlashEntry>) -> Unit,
) {
    LaunchedEffect(viewModel, skills, skillsLoaded, viewModel.selectedAgentId) {
        if (skillsLoaded) {
            viewModel.updateSkills(skills)
            viewModel.refreshSlashEntries()
        }
    }
    LaunchedEffect(viewModel.slashEntries) {
        onAgentSkillsChanged(agentOwnedSkills(viewModel.slashEntries))
    }
}

/**
 * Feeds live captions into the draft and stops dictation when the workspace changes. The recorder
 * is remembered without a workspace key, because recreating it mid-recording would orphan the
 * microphone, so a transcript in flight must be cancelled here instead.
 */
@Composable
internal fun agentVoiceInputEffects(
    input: AgentRunInputController,
    voice: VoiceRecordingController,
    workspaceId: String,
) {
    LaunchedEffect(voice.liveTranscript) {
        input.onLiveTranscript(voice.liveTranscript, isRecording = voice.voiceRecordingState == VoiceRecordingState.RECORDING)
    }
    LaunchedEffect(voice.voiceRecordingState) {
        if (voice.voiceRecordingState == VoiceRecordingState.IDLE) input.onVoiceIdle()
    }
    LaunchedEffect(workspaceId) {
        voice.cancelAll()
    }
}

/** Resets the composer when the parent asks for a new conversation, or when it opens a past run. */
@Composable
internal fun agentConversationResetEffects(
    input: AgentRunInputController,
    newConversationRequestKey: Int,
    preloadRecord: AgentRunRecord?,
    onPreloadConsumed: () -> Unit,
) {
    LaunchedEffect(newConversationRequestKey) {
        input.startNewConversation(newConversationRequestKey)
    }
    LaunchedEffect(preloadRecord) {
        if (preloadRecord != null) {
            input.preload(preloadRecord)
            onPreloadConsumed()
        }
    }
}
