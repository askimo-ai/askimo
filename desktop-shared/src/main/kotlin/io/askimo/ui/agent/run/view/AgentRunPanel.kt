/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.ui.agent.common.view.AGENT_COLUMN_HEADER_HEIGHT
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import java.awt.Cursor

/**
 * Right-hand Agents column: header, run conversation (with its empty-state intro and history),
 * resize edge, and the collapsed rail shown when the panel is hidden.
 */
@Composable
internal fun agentRunPanel(
    isExpanded: Boolean,
    isChatMaximized: Boolean,
    panelWidth: Dp,
    skills: List<SkillDefinition>,
    skillsLoaded: Boolean = true,
    workspace: Workspace,
    viewModel: AgentRunViewModel,
    preloadRecord: AgentRunRecord?,
    onPreloadConsumed: () -> Unit,
    runHistory: List<AgentRunRecord>,
    onSelectHistoryRecord: (AgentRunRecord) -> Unit,
    onDeleteHistoryRecord: (AgentRunRecord) -> Unit,
    onTogglePinHistoryRecord: (AgentRunRecord) -> Unit,
    onRefreshHistory: () -> Unit,
    newConversationRequestKey: Int,
    onNewConversation: () -> Unit,
    attachmentContext: AgentAttachmentContext,
    onExpandedChange: (Boolean) -> Unit,
    onToggleChatMaximized: () -> Unit,
    onPanelWidthChange: (Dp) -> Unit,
    onPanelWidthChangeEnd: () -> Unit,
    onNavigateToSkillsSettings: () -> Unit,
    onShowAgentChangeDiff: (String) -> Unit = {},
) {
    var agentSkills by remember { mutableStateOf<List<AgentSlashEntry>>(emptyList()) }

    Row(modifier = Modifier.fillMaxHeight()) {
        if (isExpanded) {
            agentRunPanelResizeHandle(onDrag = onPanelWidthChange, onDragEnd = onPanelWidthChangeEnd)
        }
        Box(modifier = Modifier.width(panelWidth).fillMaxHeight()) {
            if (isExpanded) {
                Column(modifier = Modifier.fillMaxSize()) {
                    agentRunPanelHeader(
                        hasActiveConversation = viewModel.hasActiveConversation,
                        isChatMaximized = isChatMaximized,
                        onNewChat = onNewConversation,
                        onToggleChatMaximized = onToggleChatMaximized,
                        onCollapse = { onExpandedChange(false) },
                    )
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        agenticRunArea(
                            skills = skills,
                            skillsLoaded = skillsLoaded,
                            workspace = workspace,
                            viewModel = viewModel,
                            preloadRecord = preloadRecord,
                            onPreloadConsumed = onPreloadConsumed,
                            newConversationRequestKey = newConversationRequestKey,
                            runHistory = runHistory,
                            onSelectHistoryRecord = onSelectHistoryRecord,
                            onDeleteHistoryRecord = onDeleteHistoryRecord,
                            onTogglePinHistoryRecord = onTogglePinHistoryRecord,
                            onRefreshHistory = onRefreshHistory,
                            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                            onAgentSkillsChanged = { agentSkills = it },
                            attachmentContext = attachmentContext,
                            homeHeader = {
                                agentRunHomeIntro(
                                    skills = skills,
                                    agentSkills = agentSkills,
                                    onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                                )
                            },
                            onShowAgentChangeDiff = onShowAgentChangeDiff,
                        )
                    }
                }
            } else {
                agentCollapsedRunRail(
                    isRunning = viewModel.isRunning,
                    onExpand = { onExpandedChange(true) },
                )
            }
        }
    }
}

@Composable
internal fun agentRunPanelHeader(
    hasActiveConversation: Boolean,
    isChatMaximized: Boolean,
    onNewChat: () -> Unit,
    onToggleChatMaximized: () -> Unit,
    onCollapse: () -> Unit,
) {
    val windowLauncher = LocalAgentWindowLauncher.current
    var isNewActionMenuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(AGENT_COLUMN_HEADER_HEIGHT)
            .background(AppColors.contentSurfaceColor())
            .padding(start = Spacing.small, end = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(
            text = stringResource("agents.view.title"),
            style = AppTextStyles.fieldLabel,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(
            onClick = onNewChat,
            enabled = hasActiveConversation,
            colors = AppColors.primaryTextButtonColors(),
            contentPadding = PaddingValues(horizontal = Spacing.small),
            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(Spacing.extraSmall))
            Text(text = stringResource("chat.new"), maxLines = 1)
        }
        if (windowLauncher != null) {
            Box {
                IconButton(
                    onClick = { isNewActionMenuExpanded = true },
                    modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = stringResource("menu.new.agent.window"),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AppComponents.dropdownMenu(
                    expanded = isNewActionMenuExpanded,
                    onDismissRequest = { isNewActionMenuExpanded = false },
                ) {
                    AppComponents.menuItem(
                        text = { Text(stringResource("menu.new.agent.window")) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            isNewActionMenuExpanded = false
                            windowLauncher.openInNewWindow(null)
                        },
                    )
                }
            }
        }
        val maximizeLabel = stringResource(
            if (isChatMaximized) "agents.view.panel.restore" else "agents.view.panel.maximize",
        )
        themedTooltip(text = maximizeLabel, placement = TooltipPlacement.LEFT) {
            IconButton(
                onClick = onToggleChatMaximized,
                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = if (isChatMaximized) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = maximizeLabel,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        themedTooltip(text = stringResource("agents.view.panel.collapse"), placement = TooltipPlacement.LEFT) {
            IconButton(
                onClick = onCollapse,
                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = stringResource("agents.view.panel.collapse"),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun agentCollapsedRunRail(
    isRunning: Boolean,
    onExpand: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(AppColors.sidebarSurfaceColor()),
            contentAlignment = Alignment.TopCenter,
        ) {
            themedTooltip(text = stringResource("agents.view.panel.expand"), placement = TooltipPlacement.LEFT) {
                Box(modifier = Modifier.padding(top = Spacing.large)) {
                    IconButton(onClick = onExpand, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(
                            Icons.Default.Forum,
                            contentDescription = stringResource("agents.view.panel.expand"),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isRunning) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = Spacing.extraSmall, end = Spacing.extraSmall)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun agentRunHomeIntro(
    skills: List<SkillDefinition>,
    agentSkills: List<AgentSlashEntry>,
    onNavigateToSkillsSettings: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        skillsContextPill(
            skills = skills,
            agentSkills = agentSkills,
            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
            maxVisibleSkills = 0,
        )
    }
}

@Composable
private fun agentRunPanelResizeHandle(
    onDrag: (Dp) -> Unit,
    onDragEnd: () -> Unit,
) {
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = Modifier
            .width(4.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDrag(dragAmount.x.toDp())
                    },
                    onDragEnd = { currentOnDragEnd() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(2.dp)
                .height(24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .size(2.dp)
                        .background(AppColors.tertiaryIconColor()),
                )
            }
        }
    }
}
