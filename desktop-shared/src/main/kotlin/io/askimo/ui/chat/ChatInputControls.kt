/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.service.SuggestionService
import io.askimo.core.config.AppConfig
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.providers.ReasoningEffort
import io.askimo.core.util.TimeUtil
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.accessibleFocusable
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.voice.VoiceRecordingController
import io.askimo.ui.voice.VoiceRecordingState
import io.askimo.ui.voice.rememberVoiceRecordingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

// ── State helpers ────────────────────────────────────────────────────────────

/** Holds the inline autocomplete suggestion shown as ghost text after the input. */
internal class InlineSuggestionState {
    var suggestion by mutableStateOf<String?>(null)
}

/**
 * Suggests the remainder of a previously-sent message, like shell history autocomplete. Only when
 * the cursor is at the end of non-blank text; debounced so typing doesn't recompute on every key.
 */
@Composable
internal fun rememberInlineSuggestion(inputText: String, inputSelection: TextRange, sessionId: String?): InlineSuggestionState {
    val state = remember { InlineSuggestionState() }
    val suggestionService = remember { KoinJavaComponent.get<SuggestionService>(SuggestionService::class.java) }
    LaunchedEffect(inputText, inputSelection, sessionId) {
        // Clear a stale suggestion immediately so a suffix for old text can't be accepted.
        state.suggestion = null
        if (inputText.isNotBlank() && inputSelection.start == inputText.length) {
            delay(150.milliseconds)
            state.suggestion = withContext(Dispatchers.IO) { suggestionService.suggest(inputText, sessionId) }
        }
    }
    return state
}

/**
 * Dictation into the input field. [isEnabled] mirrors Settings > Voice; [toggle] does nothing while it's off.
 */
internal class ChatVoiceInput(val controller: VoiceRecordingController) {
    var isEnabled by mutableStateOf(false)
        internal set

    val toggle: () -> Unit = { if (isEnabled) controller.toggle() }
}

/**
 * Inserts transcripts into [inputState] and, when [AppConfig.voice] asks for it, sends them via [onAutoSend].
 * Live captions (streaming STT providers only) overwrite the field while recording.
 */
@Composable
internal fun rememberChatVoiceInput(
    inputState: TextFieldState,
    isLoading: Boolean,
    onAutoSend: () -> Unit,
    onVoiceToggleHandlerReady: ((enabled: Boolean, toggle: () -> Unit) -> Unit)?,
): ChatVoiceInput {
    val scope = rememberCoroutineScope()
    // The text typed before live captions started overwriting the field; null when not overwriting.
    var liveBaseText by remember { mutableStateOf<String?>(null) }

    val controller = rememberVoiceRecordingController(
        busy = isLoading,
        onTranscript = { transcript ->
            val newText = appendTranscript(liveBaseText ?: inputState.text.toString(), transcript)
            inputState.setTextAndPlaceCursorAtEnd(newText)
            liveBaseText = null
            scope.launch {
                val shouldAutoSend = withContext(Dispatchers.IO) { AppConfig.voice.shouldAutoSendTranscript }
                if (shouldAutoSend && newText.isNotBlank() && !isLoading) onAutoSend()
            }
        },
    )
    val voiceInput = remember(controller) { ChatVoiceInput(controller) }

    // AppConfig.voice hits the keychain, so read it off the UI thread.
    LaunchedEffect(Unit) {
        voiceInput.isEnabled = withContext(Dispatchers.IO) { AppConfig.voice }.isEnabled
    }
    LaunchedEffect(controller.liveTranscript) {
        val transcript = controller.liveTranscript
        if (controller.voiceRecordingState == VoiceRecordingState.RECORDING && transcript.isNotBlank()) {
            val base = liveBaseText ?: inputState.text.toString().also { liveBaseText = it }
            inputState.setTextAndPlaceCursorAtEnd(appendTranscript(base, transcript))
        }
    }
    // Reset only once IDLE: TRANSCRIBING still needs the snapshot for the in-flight transcript.
    LaunchedEffect(controller.voiceRecordingState) {
        if (controller.voiceRecordingState == VoiceRecordingState.IDLE) liveBaseText = null
    }
    LaunchedEffect(voiceInput.isEnabled) {
        onVoiceToggleHandlerReady?.invoke(voiceInput.isEnabled, voiceInput.toggle)
    }
    return voiceInput
}

/**
 * Placeholder that cycles through discoverability hints every 5 seconds while the input is empty and the
 * AI isn't responding.
 */
@Composable
internal fun rememberRotatingPlaceholder(placeholder: String, showCollectionHint: Boolean, isIdle: Boolean): String {
    val hints = buildList {
        add(placeholder)
        add(stringResource("chat.input.placeholder.hint.attach", KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString()))
        add(stringResource("chat.input.placeholder.hint.directive"))
        // Same condition as the Collections chip, so the hint never points at a hidden control.
        if (showCollectionHint) add(stringResource("chat.input.placeholder.hint.collection"))
    }
    var index by remember { mutableStateOf(0) }
    LaunchedEffect(isIdle) {
        if (isIdle) {
            while (true) {
                delay(5_000L.milliseconds)
                index = (index + 1) % hints.size
            }
        } else {
            index = 0
        }
    }
    return if (isIdle) hints[index % hints.size] else placeholder
}

/** Lets the user pick files and adds them as attachments, or reports the first one over the size limit. */
internal fun pickAttachments(
    scope: CoroutineScope,
    title: String,
    attachments: List<FileAttachmentDTO>,
    onAttachmentsChange: (List<FileAttachmentDTO>) -> Unit,
) {
    scope.launch {
        val paths = FileDialogUtils.pickFilePaths(title)
        if (paths.isNotEmpty()) addPickedFiles(paths, attachments, onAttachmentsChange)
    }
}

private fun addPickedFiles(paths: List<String>, attachments: List<FileAttachmentDTO>, onAttachmentsChange: (List<FileAttachmentDTO>) -> Unit) {
    try {
        val maxFileSizeBytes = AppConfig.indexing.maxFileBytes
        when (val picked = checkPickedFiles(paths.map { File(it) }, maxFileSizeBytes)) {
            is PickedFiles.Accepted -> onAttachmentsChange(attachments + picked.attachments)

            is PickedFiles.TooLarge -> EventBus.post(
                AppErrorEvent(
                    title = "File Too Large",
                    message = "File '${picked.file.name}' is too large (${formatFileSize(picked.file.length())}). " +
                        "Maximum allowed size is ${formatFileSize(maxFileSizeBytes)}.",
                ),
            )
        }
    } catch (e: Exception) {
        log.error("Error adding file attachments: ${e.message ?: e.javaClass.simpleName}", e)
    }
}

// ── Controls ─────────────────────────────────────────────────────────────────

/** Shown above the input while a sent message is being edited. */
@Composable
internal fun editModeBanner(editingMessage: ChatMessageDTO, onCancelEdit: () -> Unit) {
    val contentColor = AppColors.contentColorFor(AppColors.Elevation.ACCENT)
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.small),
        colors = AppColors.cardColors(AppColors.Elevation.ACCENT),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = contentColor)
                Text(
                    text = editingMessage.timestamp?.let { stringResource("message.editing.banner.from", TimeUtil.formatDisplay(it)) }
                        ?: stringResource("message.editing.banner"),
                    style = AppTextStyles.body,
                    color = contentColor,
                )
            }
            IconButton(onClick = onCancelEdit, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                Icon(Icons.Default.Close, contentDescription = stringResource("message.cancel.edit"), modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
internal fun attachFileButton(isLoading: Boolean, onClick: () -> Unit) {
    themedTooltip(text = stringResource("chat.attach.file", KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString())) {
        IconButton(onClick = onClick, enabled = !isLoading, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(
                Icons.Default.AttachFile,
                contentDescription = stringResource("chat.attach.file.menu"),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Toggles image mode, for models without native image generation. */
@Composable
internal fun imageModeButton(isImageMode: Boolean, isLoading: Boolean, onClick: () -> Unit) {
    val label = stringResource("chat.create.image.menu")
    themedTooltip(text = label) {
        IconButton(
            onClick = onClick,
            enabled = !isLoading,
            colors = if (isImageMode) AppColors.primaryIconButtonColors() else IconButtonDefaults.iconButtonColors(),
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.Image,
                contentDescription = label,
                tint = if (isImageMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Shown while image mode is on; its close icon goes back to chat mode. */
@Composable
internal fun imageModeChip(onCancel: () -> Unit) {
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier.padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.micro, bottom = Spacing.micro),
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = stringResource("chat.create.image.mode"), style = AppTextStyles.hint, color = contentColor)
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource("chat.create.image.mode.cancel"),
                modifier = Modifier.size(14.dp).clickable(onClick = onCancel).pointerHoverIcon(PointerIcon.Hand),
                tint = contentColor,
            )
        }
    }
}

/** Shows the reasoning effort; opens a menu to change it. */
@Composable
internal fun reasoningEffortChip(effort: ReasoningEffort, isLoading: Boolean, onEffortSelected: (ReasoningEffort) -> Unit) {
    var isMenuVisible by remember { mutableStateOf(false) }
    Box {
        themedTooltip(text = stringResource("chat.reasoning.effort.tooltip")) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .clickable(
                        enabled = !isLoading,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { isMenuVisible = true },
                    )
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.micro),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = stringResource("chat.reasoning.effort.label") + ":", style = AppTextStyles.hint, color = AppColors.secondaryIconColor())
                    Text(
                        text = effort.value.replaceFirstChar { it.uppercase() },
                        style = AppTextStyles.hint,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        dropdownMenu(expanded = isMenuVisible, onDismissRequest = { isMenuVisible = false }) {
            ReasoningEffort.entries.forEach { option ->
                reasoningEffortMenuItem(option) {
                    onEffortSelected(option)
                    isMenuVisible = false
                }
            }
        }
    }
}

@Composable
private fun reasoningEffortMenuItem(effort: ReasoningEffort, onClick: () -> Unit) {
    themedTooltip(text = stringResource("chat.reasoning.effort.${effort.value}.description")) {
        DropdownMenuItem(
            text = { Text(text = stringResource("chat.reasoning.effort.${effort.value}")) },
            trailingIcon = null,
            onClick = onClick,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            colors = AppColors.menuItemColors(),
        )
    }
}

/** Stops the response while the AI is busy; otherwise sends (or, when editing, updates and regenerates). */
@Composable
internal fun sendOrStopButton(isBusy: Boolean, isEditing: Boolean, canSend: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    if (isBusy) {
        IconButton(onClick = onStop, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(Icons.Default.Stop, contentDescription = "Chat stop", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
        }
        return
    }
    val label = stringResource(if (isEditing) "message.update.regenerate" else "message.send")
    val sendInteractionSource = remember { MutableInteractionSource() }
    themedTooltip(text = label) {
        IconButton(
            onClick = onSend,
            enabled = canSend,
            colors = IconButtonDefaults.filledIconButtonColors(),
            interactionSource = sendInteractionSource,
            modifier = Modifier.size(28.dp).accessibleFocusable(sendInteractionSource).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(if (isEditing) Icons.Default.Check else Icons.Default.ArrowUpward, contentDescription = label, modifier = Modifier.size(18.dp))
        }
    }
}
