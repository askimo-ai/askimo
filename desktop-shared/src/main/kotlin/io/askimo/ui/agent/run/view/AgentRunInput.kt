/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.agent.domain.AgentKind
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.selectedAgentSetup
import io.askimo.ui.agent.run.state.AgentInputPickersState
import io.askimo.ui.agent.run.state.AgentPickerKey
import io.askimo.ui.agent.run.state.AgentRunInputController
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.voice.VoiceRecordingController
import io.askimo.ui.voice.voiceRecordingControls

/** The input pinned to the bottom of the run area: mode notices, attachments, the goal and its controls. */
@Composable
internal fun agentRunInputArea(
    viewModel: AgentRunViewModel,
    input: AgentRunInputController,
    pickers: AgentInputPickersState,
    voice: VoiceRecordingController,
    attachmentContext: AgentAttachmentContext,
    focusRequester: FocusRequester,
    onNavigateToSkillsSettings: () -> Unit,
) {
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
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            val borderColor = if (isFocused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(if (isFocused) 2.dp else 1.dp, borderColor, RoundedCornerShape(4.dp))
                    .clip(RoundedCornerShape(4.dp)),
            ) {
                if (!attachmentContext.attachments.isEmpty || attachmentContext.activeAttachment != null) {
                    agentInputAttachments(context = attachmentContext, enabled = !viewModel.isRunning)
                }
                agentGoalField(
                    viewModel = viewModel,
                    input = input,
                    pickers = pickers,
                    focusRequester = focusRequester,
                    interactionSource = interactionSource,
                    onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                )
                // A separate bar below the text rather than an overlay on it.
                agentRunControls(viewModel = viewModel, input = input, voice = voice, attachmentContext = attachmentContext)
            }
        }
    }
}

@Composable
private fun agentInputAttachments(context: AgentAttachmentContext, enabled: Boolean) {
    agentAttachmentChips(
        attachments = context.pinnedAttachments,
        activeAttachment = context.activeAttachment,
        isActiveAttachmentPinned = context.isActiveAttachmentPinned,
        isActiveAttachmentSelected = context.isActiveFileSelected,
        canPinActiveAttachment = context.canPinActiveAttachment,
        enabled = enabled,
        onRemove = { context.onAttachmentsChange(context.attachments.remove(it)) },
        onToggleActiveAttachment = context.onActiveFileToggle,
        onPinActiveAttachment = context::pinActiveAttachment,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.small, end = Spacing.small, top = Spacing.small),
    )
}

@Composable
private fun agentGoalField(
    viewModel: AgentRunViewModel,
    input: AgentRunInputController,
    pickers: AgentInputPickersState,
    focusRequester: FocusRequester,
    interactionSource: MutableInteractionSource,
    onNavigateToSkillsSettings: () -> Unit,
) {
    val draft = viewModel.draftInput
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = draft,
            onValueChange = { viewModel.draftInput = it },
            placeholder = { Text(stringResource("agents.agentic.goal.placeholder"), style = AppTextStyles.input) },
            textStyle = AppTextStyles.input,
            modifier = Modifier.fillMaxWidth()
                .focusRequester(focusRequester)
                .onImeAwarePreviewKeyEvent(draft.composition) { keyEvent ->
                    pickers.onKeyEvent(keyEvent) || input.onShortcut(keyEvent)
                },
            minLines = 4,
            maxLines = 10,
            interactionSource = interactionSource,
            // The outer container draws the border, as in the chat input.
            colors = AppColors.outlinedTextFieldColors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
            ),
        )
        if (pickers.isSlashPickerExpanded) {
            agentSlashPickerPopup(viewModel = viewModel, pickers = pickers, onNavigateToSkillsSettings = onNavigateToSkillsSettings)
        }
        if (pickers.isMentionPickerExpanded) {
            agentMentionPickerPopup(pickers = pickers, focusRequester = focusRequester)
        }
    }
}

private fun AgentInputPickersState.onKeyEvent(keyEvent: KeyEvent): Boolean {
    val pickerKey = when (keyEvent.key) {
        Key.DirectionDown -> AgentPickerKey.NEXT
        Key.DirectionUp -> AgentPickerKey.PREVIOUS
        Key.Enter, Key.Tab -> AgentPickerKey.ACCEPT
        Key.Escape -> AgentPickerKey.DISMISS
        else -> return false
    }
    return onKey(pickerKey, isKeyDown = keyEvent.type == KeyEventType.KeyDown)
}

private fun AgentRunInputController.onShortcut(keyEvent: KeyEvent): Boolean {
    val shortcut = KeyMapManager.handleKeyEvent(keyEvent)
    return when {
        shortcut == KeyMapManager.AppShortcut.NEW_LINE -> {
            insertNewLine()
            true
        }

        shortcut == KeyMapManager.AppShortcut.SEND_MESSAGE -> {
            sendMessage()
            true
        }

        shortcut == KeyMapManager.AppShortcut.ATTACH_FILE -> searchFiles()

        shortcut == KeyMapManager.AppShortcut.TOGGLE_VOICE_RECORDING -> toggleVoiceRecording()

        else -> false
    }
}

@Composable
private fun agentSlashPickerPopup(
    viewModel: AgentRunViewModel,
    pickers: AgentInputPickersState,
    onNavigateToSkillsSettings: () -> Unit,
) {
    AppComponents.anchoredPopup(
        positionProvider = remember { AboveAnchorPopupPositionProvider(0) },
        onDismissRequest = pickers::dismissSlashPicker,
        properties = PopupProperties(focusable = false),
        modifier = Modifier.widthIn(max = 560.dp),
    ) {
        agentSlashPickerContent(
            entries = pickers.slashMatches,
            selectedIndex = pickers.slashSelectedIndex,
            isLoading = viewModel.isLoadingSlashEntries,
            discoveryError = viewModel.slashDiscoveryError,
            showCopilotManagementHint = viewModel.selectedAgentRaw?.kind == AgentKind.COPILOT,
            onSelect = pickers::selectSlashEntry,
            onManageAskimoSkills = onNavigateToSkillsSettings,
        )
    }
}

@Composable
private fun agentMentionPickerPopup(pickers: AgentInputPickersState, focusRequester: FocusRequester) {
    AppComponents.anchoredPopup(
        positionProvider = remember { AboveAnchorPopupPositionProvider(0) },
        onDismissRequest = pickers::dismissMentionPicker,
        properties = PopupProperties(focusable = false),
    ) {
        agentMentionPickerContent(
            title = stringResource("agents.mention.openFiles.title"),
            items = pickers.mentionItems,
            selectedIndex = pickers.mentionSelectedIndex,
            onSelect = { index, item ->
                pickers.selectMention(index, item)
                val _ = runCatching { focusRequester.requestFocus() }
            },
        )
    }
}

/** [attach] [mode] [agent] [setup] on the left, [voice] [run] on the right. */
@Composable
private fun agentRunControls(
    viewModel: AgentRunViewModel,
    input: AgentRunInputController,
    voice: VoiceRecordingController,
    attachmentContext: AgentAttachmentContext,
) {
    agentInputControlsBar(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.small, end = Spacing.small, bottom = Spacing.extraSmall),
        leading = {
            agentAttachButton(context = attachmentContext, enabled = !viewModel.isRunning)
            agentModePicker(
                selectedMode = viewModel.selectedMode,
                effectiveMode = viewModel.effectiveMode,
                agent = viewModel.selectedAgent,
                enabled = !viewModel.isRunning,
                onSelect = input::selectMode,
            )
            agentPickerButton(viewModel)
            val selectedAgent = viewModel.selectedAgentRaw
            selectedAgentSetup(selectedAgent, selectedAgent?.let { viewModel.agentStateMap[it.id] })?.let { agent ->
                agentSetupIconButton(agent)
            }
        },
        trailing = {
            // Hidden when voice input is off in Settings > Voice. Live captions, where the speech
            // service supports them, are written straight into the goal.
            if (input.isVoiceInputEnabled) {
                voiceRecordingControls(controller = voice, enabled = !viewModel.isRunning)
            }
            agentRunButton(isRunning = viewModel.isRunning, enabled = input.isRunButtonEnabled, onClick = input::runOrStop)
        },
    )
}

/** Runs the goal, or stops the running turn so a stuck agent can be interrupted. */
@Composable
private fun agentRunButton(isRunning: Boolean, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = if (isRunning) AppColors.stopIconButtonColors() else AppColors.primaryIconButtonColors(),
        modifier = Modifier
            .size(36.dp)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
            contentDescription = if (isRunning) stringResource("agents.view.stop") else stringResource("agents.agentic.run"),
            modifier = Modifier.size(18.dp),
        )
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
