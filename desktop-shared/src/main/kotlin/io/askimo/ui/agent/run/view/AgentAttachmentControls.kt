/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.common.model.QuickOpenFileResult
import io.askimo.ui.agent.run.model.AgentAttachOpenFile
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.MAX_AGENT_ATTACHMENTS
import io.askimo.ui.agent.run.model.agentAttachOpenFiles
import io.askimo.ui.agent.run.model.canPickAttachFile
import io.askimo.ui.agent.run.state.AgentAttachMenuState
import io.askimo.ui.agent.run.state.AgentAttachSearchContent
import io.askimo.ui.agent.run.state.AgentPickerKey
import io.askimo.ui.agent.run.state.rememberAgentAttachMenuState
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.common.ui.themedTooltip

/**
 * Paperclip button for the agent input. Workspace search and open editor files live in this popup;
 * picking a file toggles it and closes the popup.
 */
@Composable
internal fun agentAttachButton(
    context: AgentAttachmentContext,
    enabled: Boolean,
) {
    val state = rememberAgentAttachMenuState(context)
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(state.isExpanded, state.isSearchMode, state.isSearchFocusRequested) {
        if (state.isExpanded && state.isSearchMode && state.isSearchFocusRequested) {
            withFrameNanos { }
            focusRequester.requestFocus()
            state.onSearchFocusRequested()
        }
    }

    Box {
        themedTooltip(
            text = stringResource("agents.attach.tooltip", KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString()),
        ) {
            IconButton(
                onClick = state::openMenu,
                enabled = enabled,
                modifier = Modifier
                    .size(28.dp)
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = stringResource("chat.attach.file.menu"),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (state.isExpanded) {
            agentAttachPopup(state, context, focusRequester)
        }
    }
}

@Composable
private fun agentAttachPopup(
    state: AgentAttachMenuState,
    context: AgentAttachmentContext,
    focusRequester: FocusRequester,
) {
    val gapPx = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
    AppComponents.anchoredPopup(
        positionProvider = remember(gapPx) { AboveAnchorPopupPositionProvider(gapPx) },
        onDismissRequest = state::close,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 300.dp, max = 360.dp)
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (state.isSearchMode) {
                agentAttachSearchSection(state, context, focusRequester)
            } else {
                agentAttachOpenFilesSection(state, context)
            }
        }
    }
}

@Composable
private fun agentAttachSearchSection(
    state: AgentAttachMenuState,
    context: AgentAttachmentContext,
    focusRequester: FocusRequester,
) {
    agentAttachSearchField(state, context, focusRequester)
    HorizontalDivider()
    when (state.content) {
        AgentAttachSearchContent.LOADING -> attachSearchMessage(stringResource("agents.quick.open.scanning"))

        AgentAttachSearchContent.FAILED -> attachSearchMessage(stringResource("agents.quick.open.error"))

        AgentAttachSearchContent.EMPTY -> attachSearchMessage(stringResource("agents.quick.open.noResults"))

        AgentAttachSearchContent.RESULTS -> {
            val attachedPaths = context.selectedAbsolutePaths
            state.results.forEachIndexed { index, result ->
                val isAttached = result.file.path in attachedPaths
                agentAttachSearchResultRow(
                    result = result,
                    isAttached = isAttached,
                    isEnabled = canPickAttachFile(isAttached, context.attachments.isFull),
                    isSelected = index == state.selectedIndex,
                    onClick = { state.pick(result.file, context) },
                )
            }
        }
    }
}

@Composable
private fun agentAttachSearchField(
    state: AgentAttachMenuState,
    context: AgentAttachmentContext,
    focusRequester: FocusRequester,
) {
    OutlinedTextField(
        value = state.query,
        onValueChange = state::updateQuery,
        placeholder = { Text(stringResource("agents.quick.open.placeholder")) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            IconButton(onClick = state::showOpenFiles) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource("agents.attach.open.files"),
                )
            }
        },
        singleLine = true,
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.small)
            .focusRequester(focusRequester)
            // Before the text field, which would otherwise consume the arrow keys to move its cursor.
            .onImeAwarePreviewKeyEvent(state.query.composition) { event ->
                val pickerKey = attachSearchKey(event.key)
                event.type == KeyEventType.KeyDown && pickerKey != null && state.onSearchKey(pickerKey, context)
            },
    )
}

private fun attachSearchKey(key: Key): AgentPickerKey? = when (key) {
    Key.DirectionDown -> AgentPickerKey.NEXT
    Key.DirectionUp -> AgentPickerKey.PREVIOUS
    Key.Enter -> AgentPickerKey.ACCEPT
    Key.Escape -> AgentPickerKey.DISMISS
    else -> null
}

@Composable
private fun agentAttachSearchResultRow(
    result: QuickOpenFileResult,
    isAttached: Boolean,
    isEnabled: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    themedTooltip(text = result.relativePath) {
        DropdownMenuItem(
            leadingIcon = { fileTypeIcon(fileName = result.file.name, size = 14.dp) },
            text = {
                Text(
                    text = result.file.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            },
            trailingIcon = { if (isAttached) attachedCheckIcon() },
            enabled = isEnabled,
            onClick = onClick,
            modifier = Modifier
                .then(if (isSelected) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
                .pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

@Composable
private fun agentAttachOpenFilesSection(state: AgentAttachMenuState, context: AgentAttachmentContext) {
    DropdownMenuItem(
        text = { Text(stringResource("agents.attach.search")) },
        leadingIcon = {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
        },
        trailingIcon = {
            Text(
                text = KeyMapManager.AppShortcut.ATTACH_FILE.getDisplayString(),
                style = AppTextStyles.hint,
            )
        },
        onClick = state::openSearch,
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
    )

    HorizontalDivider()
    Text(
        text = stringResource("agents.attach.open.files"),
        style = AppTextStyles.hint,
        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
    )

    val openFiles = agentAttachOpenFiles(context)
    if (openFiles.isEmpty()) {
        Text(
            text = stringResource("agents.attach.open.files.empty"),
            style = AppTextStyles.caption,
            color = AppTextStyles.secondaryContent,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
        )
    }
    openFiles.forEach { openFile ->
        agentAttachOpenFileRow(openFile = openFile, onClick = { state.pick(openFile.file, context) })
    }

    if (context.attachments.isFull) {
        HorizontalDivider()
        Text(
            text = stringResource("agents.attach.limit", MAX_AGENT_ATTACHMENTS),
            style = AppTextStyles.hint,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
        )
    }
}

@Composable
private fun agentAttachOpenFileRow(openFile: AgentAttachOpenFile, onClick: () -> Unit) {
    themedTooltip(text = openFile.pathLabel) {
        DropdownMenuItem(
            leadingIcon = { fileTypeIcon(fileName = openFile.file.name, size = 14.dp) },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Text(
                        text = openFile.file.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 240.dp),
                    )
                    if (openFile.isActive) {
                        Text(
                            text = stringResource("agents.attach.active"),
                            style = AppTextStyles.hint,
                        )
                    }
                }
            },
            trailingIcon = { if (openFile.isAttached) attachedCheckIcon() },
            enabled = openFile.isEnabled,
            onClick = onClick,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

@Composable
private fun attachedCheckIcon() {
    Icon(
        imageVector = Icons.Default.Check,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun attachSearchMessage(message: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(Spacing.large),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = message, style = AppTextStyles.bodySecondary)
    }
}
