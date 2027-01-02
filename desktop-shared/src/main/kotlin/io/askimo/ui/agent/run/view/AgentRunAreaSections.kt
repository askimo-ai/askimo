/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentWarning
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.chat.dto.grouped
import io.askimo.ui.agent.run.model.approvalCardActionOrder
import io.askimo.ui.agent.run.model.failedTurnSetupAgent
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.common.components.ButtonSize
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.transcriptTheme
import io.askimo.ui.common.ui.themedTooltip
import java.io.File

/** A problem with the selected agent that doesn't stop it from running, with an optional fix button. */
@Composable
internal fun agentWarningBanner(
    warning: AgentWarning,
    onFix: (() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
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
                text = stringResource(warning.messageKey, *warning.args.toTypedArray()),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            val fixLabelKey = warning.fixActionLabelKey
            val fix = warning.onFix
            if (fixLabelKey != null && fix != null) {
                TextButton(
                    onClick = { onFix(fix) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text(text = stringResource(fixLabelKey))
                }
            }
        }
    }
}

/** Back to the run history, the agent and the conversation title. */
@Composable
internal fun agentConversationHeader(
    title: String,
    viewModel: AgentRunViewModel,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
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
                    agentIdentityBadge(kind = agent.kind, readiness = viewModel.agentStateMap[agent.id])
                }
            }
            themedTooltip(text = title, modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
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

/**
 * The scrolling middle of the run area: the setup hint, then the conversation, or the run history
 * before the first message is sent and after going back.
 */
@Composable
internal fun agentRunTranscript(
    viewModel: AgentRunViewModel,
    workspace: Workspace,
    scrollState: ScrollState,
    runHistory: List<AgentRunRecord>,
    onSelectHistoryRecord: (AgentRunRecord) -> Unit,
    onDeleteHistoryRecord: (AgentRunRecord) -> Unit,
    onTogglePinHistoryRecord: (AgentRunRecord) -> Unit,
    onRefreshHistory: () -> Unit,
    homeHeader: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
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
                viewModel.selectedAgentRaw
                    ?.takeIf { viewModel.agentStateMap[it.id] == AgentReadiness.NEEDS_SETUP }
                    ?.let { agent ->
                        agentSetupHint(agent = agent, onCheckAgain = { viewModel.refreshAgentStates(recheckAgentId = agent.id) })
                    }
                if (viewModel.messages.isNotEmpty() || viewModel.isRunning) {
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
                    homeHeader?.invoke()
                    agentRunHistoryHome(
                        workspaceId = workspace.id,
                        runHistory = runHistory,
                        agentNameById = { agentId -> viewModel.allAgents.firstOrNull { it.id == agentId }?.name },
                        onSelectRecord = onSelectHistoryRecord,
                        onDeleteRecord = onDeleteHistoryRecord,
                        onTogglePinRecord = onTogglePinHistoryRecord,
                        onRefresh = onRefreshHistory,
                    )
                }
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun agentSetupHint(agent: ExternalAgent, onCheckAgain: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
        shape = MaterialTheme.shapes.small,
    ) {
        Column(modifier = Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(
                text = agent.configurationHint,
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                agentSetupButton(agent)
                TextButton(onClick = onCheckAgain) {
                    Text(stringResource("agents.footer.check.again"))
                }
            }
        }
    }
}

@Composable
private fun agentRunHistoryHome(
    workspaceId: String,
    runHistory: List<AgentRunRecord>,
    agentNameById: (String?) -> String?,
    onSelectRecord: (AgentRunRecord) -> Unit,
    onDeleteRecord: (AgentRunRecord) -> Unit,
    onTogglePinRecord: (AgentRunRecord) -> Unit,
    onRefresh: () -> Unit,
) {
    var isSearchVisible by remember { mutableStateOf(false) }
    var query by remember(workspaceId) { mutableStateOf("") }
    val filteredHistory = remember(runHistory, query) { filterRunHistory(runHistory, query) }
    agentRunSessionsHeader(
        isSearchVisible = isSearchVisible,
        query = query,
        onQueryChange = { query = it },
        onToggleSearch = {
            isSearchVisible = !isSearchVisible
            if (!isSearchVisible) query = ""
        },
        onRefresh = onRefresh,
    )
    if (query.isNotBlank() && filteredHistory.isEmpty()) {
        Text(
            text = stringResource("agents.view.sessions.search.empty", query),
            style = AppTextStyles.caption,
            color = AppColors.tertiaryIconColor(),
        )
    } else {
        agentRunHistoryList(
            runHistory = filteredHistory,
            agentNameById = agentNameById,
            onSelectRecord = onSelectRecord,
            onDeleteRecord = onDeleteRecord,
            onTogglePinRecord = onTogglePinRecord,
        )
    }
}

/** The pending permission request of the running agent, with its actions as buttons. */
@Composable
internal fun agentApprovalCard(request: AgentApprovalRequest, onResolve: (actionId: String) -> Unit) {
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
                    approvalCardActionOrder(request.actions).forEach { action ->
                        val onClick = { onResolve(action.id) }
                        if (action.effect == AgentApprovalEffect.ALLOW) {
                            primaryButton(onClick = onClick, size = ButtonSize.COMPACT) { Text(stringResource(action.labelKey)) }
                        } else {
                            secondaryButton(onClick = onClick, size = ButtonSize.COMPACT) { Text(stringResource(action.labelKey)) }
                        }
                    }
                }
            }
        }
    }
}
