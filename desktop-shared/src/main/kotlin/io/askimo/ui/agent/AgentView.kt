/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.agent.ExternalAgentLoader
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.awt.Desktop
import java.io.File
import java.net.URI

@Composable
fun agentsView(
    onNavigateToSkillsSettings: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val skillRepository = remember { SkillRepository() }
    val scope = rememberCoroutineScope()
    val viewModel = remember { AgentsViewModel(scope) }
    val skills by remember { mutableStateOf(skillRepository.getSkillsOnly()) }
    val currentWorkspace = viewModel.workspace

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (currentWorkspace == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@BoxWithConstraints
        }

        val workDir = remember(currentWorkspace.path) { File(currentWorkspace.path) }
        var previousWorkspacePath by remember { mutableStateOf(currentWorkspace.path) }
        LaunchedEffect(currentWorkspace.path) {
            if (previousWorkspacePath != currentWorkspace.path) {
                AgentWorkspaceDocumentSessions.removeCleanAtOrBelow(previousWorkspacePath)
                previousWorkspacePath = currentWorkspace.path
            }
        }
        var tabs by remember(currentWorkspace.path) {
            mutableStateOf(AgentWorkspaceTabSessions.get(currentWorkspace.path))
        }
        fun updateTabs(updated: AgentWorkspaceTabs) {
            tabs = updated
            AgentWorkspaceTabSessions.set(currentWorkspace.path, updated)
        }
        var isWorkspaceExpanded by remember {
            mutableStateOf(ApplicationPreferences.getAgentWorkspacePanelExpanded())
        }
        var workspacePanelWidth by remember {
            mutableStateOf(ApplicationPreferences.getAgentWorkspacePanelWidth().dp)
        }
        var chatPanelWidth by remember {
            mutableStateOf(ApplicationPreferences.getAgentChatPanelWidth().dp)
        }
        var hasActiveConversation by remember { mutableStateOf(false) }
        var newConversationRequestKey by remember { mutableStateOf(0) }
        var agentSkillCount by remember { mutableStateOf(0) }

        LaunchedEffect(viewModel.historyRefreshKey) {
            if (viewModel.historyRefreshKey > 0) {
                isWorkspaceExpanded = true
                ApplicationPreferences.setAgentWorkspacePanelExpanded(true)
            }
        }

        val isEditorOpen = tabs.paths.isNotEmpty()
        val visibleWorkspaceWidth = if (isWorkspaceExpanded) workspacePanelWidth else 56.dp
        val maxChatWidth = (maxWidth - visibleWorkspaceWidth - 284.dp).coerceAtLeast(320.dp)
        val visibleChatWidth = chatPanelWidth.coerceAtMost(maxChatWidth)

        Column(modifier = Modifier.fillMaxSize()) {
            agentsPageHeader(
                onBack = onBack,
                onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                hasActiveConversation = hasActiveConversation,
                onNewChat = { newConversationRequestKey++ },
            )
            HorizontalDivider(color = AppColors.codeBlockBorderColor())

            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                agenticWorkspacePanel(
                    workDir = workDir,
                    workDirRefreshKey = viewModel.historyRefreshKey,
                    panelWidth = workspacePanelWidth,
                    isExpanded = isWorkspaceExpanded,
                    activePath = tabs.activePath,
                    onExpandedChange = { expanded ->
                        isWorkspaceExpanded = expanded
                        ApplicationPreferences.setAgentWorkspacePanelExpanded(expanded)
                    },
                    onPanelWidthChange = { delta ->
                        workspacePanelWidth = (workspacePanelWidth + delta).coerceIn(180.dp, 480.dp)
                    },
                    onPanelWidthChangeEnd = {
                        ApplicationPreferences.setAgentWorkspacePanelWidth(workspacePanelWidth.value.toInt())
                    },
                    onWorkDirChanged = { viewModel.selectWorkspace(it) },
                    onOpenFile = { updateTabs(tabs.open(it)) },
                    onFileRenamed = { oldFile, newFile ->
                        scope.launch {
                            AgentWorkspaceDocumentSessions.rename(oldFile.path, newFile.path)
                            updateTabs(tabs.rename(oldFile.path, newFile))
                        }
                    },
                    onFileDeleted = { file ->
                        AgentWorkspaceDocumentSessions.removeAtOrBelow(file.path)
                        updateTabs(tabs.closeAtOrBelow(file.path))
                    },
                )

                if (isEditorOpen) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    ) {
                        agentWorkspaceEditor(
                            workDir = workDir,
                            tabs = tabs,
                            onSelectTab = { updateTabs(tabs.select(it)) },
                            onCloseTab = { updateTabs(tabs.close(it)) },
                            onCloseOthers = { updateTabs(tabs.closeOthers(it)) },
                            onCloseToRight = { updateTabs(tabs.closeToRight(it)) },
                            onCloseAll = { updateTabs(tabs.closeAll()) },
                        )
                    }
                    agentResizeHandle(
                        onDrag = { delta ->
                            chatPanelWidth = (chatPanelWidth - delta).coerceIn(320.dp, 640.dp)
                        },
                        onDragEnd = {
                            ApplicationPreferences.setAgentChatPanelWidth(chatPanelWidth.value.toInt())
                        },
                    )
                }

                Box(
                    modifier = if (isEditorOpen) {
                        Modifier.width(visibleChatWidth).fillMaxHeight()
                    } else {
                        Modifier.weight(1f).fillMaxHeight()
                    },
                ) {
                    agenticContent(
                        skills = skills,
                        workspace = currentWorkspace,
                        onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                        preloadRecord = viewModel.pendingHistoryRecord,
                        onPreloadConsumed = { viewModel.consumePendingHistoryRecord() },
                        runHistory = viewModel.runHistory,
                        onSelectHistoryRecord = { viewModel.selectHistoryRecord(it) },
                        onDeleteHistoryRecord = { viewModel.deleteHistoryRecord(it) },
                        newConversationRequestKey = newConversationRequestKey,
                        onConversationStateChanged = { hasActiveConversation = it },
                        onAgentSkillCountChanged = { agentSkillCount = it },
                        homeHeader = {
                            agentsHomeHeader(
                                skills = skills,
                                agentSkillCount = agentSkillCount,
                                onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun agentsPageHeader(
    onBack: () -> Unit,
    onNavigateToSkillsSettings: () -> Unit,
    hasActiveConversation: Boolean,
    onNewChat: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            themedTooltip(text = stringResource("action.back")) {
                IconButton(onClick = onBack, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource("action.back"),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Icon(
                Icons.Default.Extension,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource("agents.view.title"),
                style = AppTextStyles.sectionTitle,
                maxLines = 1,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            themedTooltip(text = stringResource("chat.new")) {
                IconButton(
                    onClick = onNewChat,
                    enabled = hasActiveConversation,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = stringResource("chat.new"),
                        tint = if (hasActiveConversation) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            AppColors.tertiaryIconColor()
                        },
                    )
                }
            }
            themedTooltip(text = stringResource("agents.view.docs.tooltip")) {
                IconButton(
                    onClick = {
                        runCatching { Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/desktop/skills/")) }
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = stringResource("agents.view.docs.tooltip"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(
                onClick = onNavigateToSkillsSettings,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(
                    text = stringResource("agents.view.manage"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun agentsHomeHeader(
    skills: List<SkillDefinition>,
    agentSkillCount: Int,
    onNavigateToSkillsSettings: () -> Unit,
) {
    val runtimes = ExternalAgentLoader.displayNames()
    val runtimesLabel = runtimes.mapIndexed { index, runtime ->
        if (index == runtimes.lastIndex) "or $runtime" else runtime
    }.joinToString(", ")

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        SelectionContainer {
            Text(
                text = stringResource("agents.view.description", runtimesLabel),
                style = AppTextStyles.bodySecondary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        FlowRow(
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Text(
                text = stringResource("settings.agents.runtimes"),
                style = AppTextStyles.caption,
                modifier = Modifier.padding(vertical = Spacing.micro),
            )
            runtimes.forEach { runtime ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                ) {
                    Text(
                        text = runtime,
                        style = AppTextStyles.hint,
                        modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.micro),
                    )
                }
            }
        }
        skillsContextPill(
            skills = skills,
            agentSkillCount = agentSkillCount,
            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
            maxVisibleSkills = 0,
        )
    }
}

@Composable
private fun agenticContent(
    skills: List<SkillDefinition>,
    workspace: Workspace,
    onNavigateToSkillsSettings: () -> Unit,
    preloadRecord: AgentRunRecord?,
    onPreloadConsumed: () -> Unit,
    runHistory: List<AgentRunRecord>,
    onSelectHistoryRecord: (AgentRunRecord) -> Unit,
    onDeleteHistoryRecord: (AgentRunRecord) -> Unit,
    newConversationRequestKey: Int,
    onConversationStateChanged: (Boolean) -> Unit,
    onAgentSkillCountChanged: (Int) -> Unit,
    homeHeader: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        agenticRunArea(
            skills = skills,
            workspace = workspace,
            preloadRecord = preloadRecord,
            onPreloadConsumed = onPreloadConsumed,
            onConversationStateChanged = onConversationStateChanged,
            newConversationRequestKey = newConversationRequestKey,
            runHistory = runHistory,
            onSelectHistoryRecord = onSelectHistoryRecord,
            onDeleteHistoryRecord = onDeleteHistoryRecord,
            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
            onAgentSkillCountChanged = onAgentSkillCountChanged,
            homeHeader = homeHeader,
        )
    }
}

@Composable
private fun agenticWorkspacePanel(
    workDir: File,
    workDirRefreshKey: Int,
    panelWidth: Dp,
    isExpanded: Boolean,
    activePath: String?,
    onExpandedChange: (Boolean) -> Unit,
    onPanelWidthChange: (Dp) -> Unit,
    onPanelWidthChangeEnd: () -> Unit,
    onWorkDirChanged: (File) -> Unit,
    onOpenFile: (File) -> Unit,
    onFileRenamed: (File, File) -> Unit,
    onFileDeleted: (File) -> Unit,
) {
    LaunchedEffect(workDirRefreshKey) {
        if (workDirRefreshKey > 0 && !isExpanded) onExpandedChange(true)
    }

    val targetWidth = if (isExpanded) panelWidth else 56.dp
    Card(
        modifier = Modifier.width(targetWidth).fillMaxHeight(),
        shape = RectangleShape,
        colors = AppColors.sidebarCardColors(),
    ) {
        Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            if (isExpanded) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    ) {
                        Text(
                            text = stringResource("agents.view.tab.workspace"),
                            style = AppTextStyles.fieldLabel,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        themedTooltip(
                            text = stringResource("agents.view.panel.collapse"),
                            placement = TooltipPlacement.RIGHT,
                        ) {
                            IconButton(
                                onClick = { onExpandedChange(false) },
                                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.ChevronLeft,
                                    contentDescription = stringResource("agents.view.panel.collapse"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        workspaceFilesPanel(
                            workDir = workDir,
                            refreshKey = workDirRefreshKey,
                            onWorkDirChanged = onWorkDirChanged,
                            onOpenFile = onOpenFile,
                            openFilePath = activePath,
                            onFileRenamed = onFileRenamed,
                            onFileDeleted = onFileDeleted,
                        )
                    }
                }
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
                                    onPanelWidthChange(dragAmount.x.toDp())
                                },
                                onDragEnd = onPanelWidthChangeEnd,
                            )
                        },
                )
            } else {
                themedTooltip(text = stringResource("agents.view.panel.expand"), placement = TooltipPlacement.RIGHT) {
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .fillMaxHeight()
                            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(vertical = Spacing.large),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        IconButton(
                            onClick = { onExpandedChange(true) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = stringResource("agents.view.panel.expand"),
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun agentResizeHandle(
    onDrag: (Dp) -> Unit,
    onDragEnd: () -> Unit,
) {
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
                        onDrag(dragAmount.x.toDp())
                    },
                    onDragEnd = onDragEnd,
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
