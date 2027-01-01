/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.config.AppConfig
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.appendVoiceTranscript
import io.askimo.ui.agent.run.model.draftWithCursorAtEnd
import io.askimo.ui.agent.run.model.insertNewLineAtCursor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Why the autopilot confirmation is showing: the user picked the mode, or sent in it unconfirmed. */
internal enum class AutopilotConfirmReason {
    SELECT,
    SEND,
}

/**
 * The goal input of the run area: sending, the autopilot confirmation, keyboard shortcuts, dictation
 * and resetting the composer. The draft lives on the view model so it survives the panel collapsing.
 */
@Stable
internal class AgentRunInputController(
    private val viewModel: () -> AgentRunViewModel,
    private val attachmentContext: () -> AgentAttachmentContext,
) {
    var autopilotConfirmReason by mutableStateOf<AutopilotConfirmReason?>(null)
        private set

    var isVoiceInputEnabled by mutableStateOf(false)
        private set

    private var isVoiceAutoSendEnabled by mutableStateOf(false)

    /** The draft from before live dictation started writing into it; null while not dictating live. */
    private var voiceLiveBaseText by mutableStateOf<String?>(null)

    private var cancelVoice: () -> Unit = {}
    private var toggleVoice: () -> Unit = {}

    val isRunButtonEnabled: Boolean
        get() = viewModel().let { it.isRunning || (it.isSelectedAgentReady && it.draftInput.text.isNotBlank()) }

    /** The recorder's transcript callback needs this controller, so the recorder is wired in after both exist. */
    fun bindVoiceRecording(cancel: () -> Unit, toggle: () -> Unit) {
        cancelVoice = cancel
        toggleVoice = toggle
    }

    fun updateVoiceSettings(isEnabled: Boolean, autoSend: Boolean) {
        isVoiceInputEnabled = isEnabled
        isVoiceAutoSendEnabled = autoSend
    }

    fun sendMessage() {
        val viewModel = viewModel()
        val agent = viewModel.selectedAgent ?: return
        val text = viewModel.draftInput.text.trim()
        if (text.isBlank() || !viewModel.isSelectedAgentReady || viewModel.isRunning) return
        // Checked before the draft is cleared so the text stays when the mode can't run.
        if (!viewModel.ensureModeSupported(agent)) return
        if (viewModel.isAutopilotConfirmationNeeded) {
            autopilotConfirmReason = AutopilotConfirmReason.SEND
            return
        }
        // Once the run starts the recorder is busy and ignores its button and shortcut, so a recording
        // still going would only stop at the auto-stop limit.
        cancelVoice()
        val attachments = attachmentContext().selectedAttachments
        viewModel.draftInput = TextFieldValue("")
        clearAttachments()
        viewModel.sendMessage(agent, text, attachments)
    }

    fun runOrStop() {
        val viewModel = viewModel()
        if (viewModel.isRunning) viewModel.cancelRun() else sendMessage()
    }

    fun selectMode(mode: AgentMode) {
        val viewModel = viewModel()
        if (mode == AgentMode.AUTOPILOT && !viewModel.isAutopilotConfirmed) {
            autopilotConfirmReason = AutopilotConfirmReason.SELECT
        } else {
            viewModel.selectMode(mode)
        }
    }

    fun confirmAutopilot() {
        val reason = autopilotConfirmReason ?: return
        autopilotConfirmReason = null
        when (reason) {
            AutopilotConfirmReason.SELECT -> viewModel().selectMode(AgentMode.AUTOPILOT, confirmed = true)

            AutopilotConfirmReason.SEND -> {
                viewModel().confirmAutopilot()
                sendMessage()
            }
        }
    }

    fun dismissAutopilotConfirmation() {
        autopilotConfirmReason = null
    }

    fun insertNewLine() {
        val viewModel = viewModel()
        viewModel.draftInput = insertNewLineAtCursor(viewModel.draftInput)
    }

    /** Opens the file search; returns false while a turn runs so the key goes on to the input. */
    fun searchFiles(): Boolean {
        if (viewModel().isRunning) return false
        attachmentContext().onSearchFiles()
        return true
    }

    /** Starts or stops dictation; returns false when voice input is off or a turn runs. */
    fun toggleVoiceRecording(): Boolean {
        if (!isVoiceInputEnabled || viewModel().isRunning) return false
        toggleVoice()
        return true
    }

    fun onVoiceTranscript(transcript: String) {
        val viewModel = viewModel()
        val text = appendVoiceTranscript(voiceLiveBaseText ?: viewModel.draftInput.text, transcript)
        viewModel.draftInput = draftWithCursorAtEnd(text)
        voiceLiveBaseText = null
        if (isVoiceAutoSendEnabled && text.isNotBlank() && !viewModel.isRunning) sendMessage()
    }

    /** Writes the growing transcript into the draft while recording, after the text typed before it. */
    fun onLiveTranscript(transcript: String, isRecording: Boolean) {
        if (!isRecording || transcript.isBlank()) return
        val viewModel = viewModel()
        val base = voiceLiveBaseText ?: viewModel.draftInput.text.also { voiceLiveBaseText = it }
        viewModel.draftInput = draftWithCursorAtEnd(appendVoiceTranscript(base, transcript))
    }

    /**
     * Forgets the live-dictation base once the recorder is idle. Leaving recording is too early: the
     * final transcript still needs the base while it is being transcribed.
     */
    fun onVoiceIdle() {
        voiceLiveBaseText = null
    }

    fun startNewConversation(requestKey: Int) {
        val viewModel = viewModel()
        if (!viewModel.shouldHandleNewConversationRequest(requestKey)) return
        clearComposer()
        viewModel.startNewConversation()
    }

    suspend fun preload(record: AgentRunRecord) {
        clearComposer()
        viewModel().preload(record)
    }

    /** A recording still going would land its transcript in, or even send, the reset or preloaded goal. */
    private fun clearComposer() {
        cancelVoice()
        viewModel().draftInput = TextFieldValue("")
        clearAttachments()
        attachmentContext().onResetActiveFileSelection()
    }

    private fun clearAttachments() {
        val context = attachmentContext()
        context.onAttachmentsChange(context.attachments.clear())
    }
}

/**
 * Remembers the input controller of [viewModel]. It reads the latest view model and attachments, so
 * callbacks kept by the voice recorder never act on a stale draft. Voice settings are read off the
 * UI thread because they come from the keychain.
 */
@Composable
internal fun rememberAgentRunInputController(
    viewModel: AgentRunViewModel,
    attachmentContext: AgentAttachmentContext,
): AgentRunInputController {
    val currentViewModel = rememberUpdatedState(viewModel)
    val currentAttachmentContext = rememberUpdatedState(attachmentContext)
    val controller = remember {
        AgentRunInputController(
            viewModel = { currentViewModel.value },
            attachmentContext = { currentAttachmentContext.value },
        )
    }
    LaunchedEffect(Unit) {
        val voice = withContext(Dispatchers.IO) { AppConfig.voice }
        controller.updateVoiceSettings(isEnabled = voice.isEnabled, autoSend = voice.shouldAutoSendTranscript)
    }
    return controller
}
