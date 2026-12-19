/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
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
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.shell.appShellHeaderHeight
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.awt.Desktop
import java.io.File
import java.net.URI

@Composable
fun agentsView(
    onNavigateToSkillsSettings: () -> Unit = {},
    onOpenTerminal: (File) -> Unit = {},
    externalNewConversationRequestKey: Int = 0,
    consumeExternalNewConversationRequest: (Int) -> Boolean = { it > 0 },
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
        val runViewModel = remember(currentWorkspace.id) {
            AgentRunManager.getOrCreateAgentRunViewModel(currentWorkspace, skills)
        }
        val selectedAgent = runViewModel.selectedAgentRaw
        val agentRunStatus = AgentFooterRunStatus(
            agentName = selectedAgent?.name,
            readiness = selectedAgent?.id?.let(runViewModel.agentStateMap::get),
            isRunning = runViewModel.isRunning,
            elapsedSeconds = runViewModel.elapsedSeconds,
        )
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
        var isChatPanelExpanded by remember {
            mutableStateOf(ApplicationPreferences.getAgentChatPanelExpanded())
        }
        var workspacePanelWidth by remember {
            mutableStateOf(ApplicationPreferences.getAgentWorkspacePanelWidth().dp)
        }
        var chatPanelWidth by remember {
            mutableStateOf(ApplicationPreferences.getAgentChatPanelWidth().dp)
        }
        var newConversationRequestKey by remember(currentWorkspace.id, runViewModel) {
            mutableIntStateOf(runViewModel.lastHandledConversationRequestKey)
        }
        var agentSkillCount by remember { mutableStateOf(0) }
        var editorCursor by remember { mutableStateOf<AgentEditorCursor?>(null) }
        var isTabSwitcherVisible by remember(currentWorkspace.path) { mutableStateOf(false) }
        var tabSwitcherPaths by remember(currentWorkspace.path) { mutableStateOf(emptyList<String>()) }
        var tabSwitcherIndex by remember(currentWorkspace.path) { mutableIntStateOf(0) }
        var isQuickFileOpenVisible by remember(currentWorkspace.path) { mutableStateOf(false) }
        var attachments by remember(currentWorkspace.path) { mutableStateOf(AgentAttachmentSet(workDir)) }
        var excludedActiveFilePath by remember(currentWorkspace.path) { mutableStateOf<String?>(null) }
        var attachmentSearchRequestKey by remember(currentWorkspace.path) { mutableIntStateOf(0) }
        var focusAgentInputRequestKey by remember { mutableIntStateOf(0) }
        var revealOpenFileRequestKey by remember(currentWorkspace.path) { mutableIntStateOf(0) }
        val agentViewFocusRequester = remember { FocusRequester() }
        var agentViewHasFocus by remember { mutableStateOf(false) }

        fun setChatPanelExpanded(expanded: Boolean) {
            isChatPanelExpanded = expanded
            ApplicationPreferences.setAgentChatPanelExpanded(expanded)
        }

        LaunchedEffect(externalNewConversationRequestKey) {
            if (consumeExternalNewConversationRequest(externalNewConversationRequestKey)) {
                setChatPanelExpanded(true)
                newConversationRequestKey++
            }
        }

        LaunchedEffect(isQuickFileOpenVisible, isTabSwitcherVisible) {
            if (!isQuickFileOpenVisible && !isTabSwitcherVisible && !agentViewHasFocus) {
                runCatching { agentViewFocusRequester.requestFocus() }
            }
        }

        agentFooterContent(
            activePath = tabs.activePath,
            cursor = editorCursor,
            runStatus = agentRunStatus,
        )

        fun selectAgentTab(path: String) {
            scope.launch {
                val activePath = AgentWorkspaceTabSessions.get(currentWorkspace.path).activePath
                if (activePath != null && activePath != path) {
                    if (AgentWorkspaceDocumentSessions.get(activePath).saveNow() != AgentWorkspaceSaveResult.SAVED) {
                        return@launch
                    }
                }
                updateTabs(AgentWorkspaceTabSessions.get(currentWorkspace.path).select(path))
            }
        }

        fun closeActiveAgentTab() {
            val path = tabs.activePath ?: return
            scope.launch {
                if (AgentWorkspaceDocumentSessions.get(path).saveNow() != AgentWorkspaceSaveResult.SAVED) {
                    return@launch
                }
                AgentWorkspaceDocumentSessions.remove(path)
                updateTabs(AgentWorkspaceTabSessions.get(currentWorkspace.path).close(path))
            }
        }

        fun reopenClosedAgentTab() {
            val path = tabs.closedPaths.firstOrNull() ?: return
            scope.launch {
                val activePath = AgentWorkspaceTabSessions.get(currentWorkspace.path).activePath
                if (activePath != null && AgentWorkspaceDocumentSessions.get(activePath).saveNow() != AgentWorkspaceSaveResult.SAVED) {
                    return@launch
                }
                updateTabs(AgentWorkspaceTabSessions.get(currentWorkspace.path).reopenLastClosed())
            }
        }

        fun revealActiveAgentFile() {
            if (tabs.activePath == null) return
            if (!isWorkspaceExpanded) {
                isWorkspaceExpanded = true
                ApplicationPreferences.setAgentWorkspacePanelExpanded(true)
            }
            revealOpenFileRequestKey++
        }

        fun moveTabSwitcher(direction: Int): Boolean {
            if (!isTabSwitcherVisible) {
                val recentPaths = tabs.recentFirstPaths()
                if (recentPaths.size < 2) return false
                tabSwitcherPaths = recentPaths
                val currentIndex = recentPaths.indexOf(tabs.activePath).coerceAtLeast(0)
                tabSwitcherIndex = (currentIndex + direction + recentPaths.size) % recentPaths.size
                isTabSwitcherVisible = true
            } else if (tabSwitcherPaths.isNotEmpty()) {
                tabSwitcherIndex = (tabSwitcherIndex + direction + tabSwitcherPaths.size) % tabSwitcherPaths.size
            }
            return isTabSwitcherVisible
        }

        fun commitTabSwitcher() {
            val selectedPath = tabSwitcherPaths.getOrNull(tabSwitcherIndex)
            isTabSwitcherVisible = false
            if (selectedPath != null) selectAgentTab(selectedPath)
        }

        fun handleAgentTabShortcut(event: KeyEvent): Boolean {
            val shortcut = KeyMapManager.handleKeyEvent(event)
            when (shortcut) {
                KeyMapManager.AppShortcut.OPEN_AGENT_FILE -> {
                    isTabSwitcherVisible = false
                    isQuickFileOpenVisible = true
                    return true
                }

                KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE -> {
                    if (tabs.activePath == null) return false
                    revealActiveAgentFile()
                    return true
                }

                KeyMapManager.AppShortcut.NEXT_AGENT_TAB -> return moveTabSwitcher(1)

                KeyMapManager.AppShortcut.PREVIOUS_AGENT_TAB -> return moveTabSwitcher(-1)

                KeyMapManager.AppShortcut.CLOSE_AGENT_TAB -> {
                    closeActiveAgentTab()
                    return true
                }

                KeyMapManager.AppShortcut.REOPEN_CLOSED_AGENT_TAB -> {
                    reopenClosedAgentTab()
                    return true
                }

                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_1,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_2,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_3,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_4,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_5,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_6,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_7,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_8,
                KeyMapManager.AppShortcut.SELECT_AGENT_TAB_9,
                -> {
                    val index = when (shortcut) {
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_1 -> 0
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_2 -> 1
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_3 -> 2
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_4 -> 3
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_5 -> 4
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_6 -> 5
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_7 -> 6
                        KeyMapManager.AppShortcut.SELECT_AGENT_TAB_8 -> 7
                        else -> 8
                    }
                    tabs.paths.getOrNull(index)?.let(::selectAgentTab)
                    return true
                }

                else -> Unit
            }

            if (isTabSwitcherVisible) {
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    isTabSwitcherVisible = false
                    return true
                }
                if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                    commitTabSwitcher()
                    return true
                }
                if (event.type == KeyEventType.KeyUp && !event.isCtrlPressed) {
                    commitTabSwitcher()
                    return true
                }
            }
            return false
        }

        LaunchedEffect(viewModel.historyRefreshKey) {
            if (viewModel.historyRefreshKey > 0) {
                isWorkspaceExpanded = true
                ApplicationPreferences.setAgentWorkspacePanelExpanded(true)
            }
        }
        LaunchedEffect(viewModel.pendingHistoryRecord) {
            if (viewModel.pendingHistoryRecord != null) setChatPanelExpanded(true)
        }

        val visibleWorkspaceWidth = if (isWorkspaceExpanded) workspacePanelWidth else 56.dp
        val maxChatWidth = (maxWidth - visibleWorkspaceWidth - 284.dp).coerceAtLeast(320.dp)
        val visibleChatWidth = if (isChatPanelExpanded) chatPanelWidth.coerceAtMost(maxChatWidth) else 56.dp

        val agentViewBorderColor = AppColors.codeBlockBorderColor()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent(::handleAgentTabShortcut)
                // Agent shortcuts only fire while focus is inside this view. Reclaim focus on any
                // press when nothing inside holds it (e.g. after clicking the file tree or after
                // the focused editor was disposed), without stealing it from focused children.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!agentViewHasFocus) runCatching { agentViewFocusRequester.requestFocus() }
                    }
                }
                .onFocusChanged { agentViewHasFocus = it.hasFocus }
                .focusRequesterAutoFocus(agentViewFocusRequester)
                .focusable()
                .drawWithContent {
                    drawContent()
                    val strokeWidth = 1.dp.toPx()
                    drawLine(
                        color = agentViewBorderColor,
                        start = Offset(strokeWidth / 2, 0f),
                        end = Offset(strokeWidth / 2, size.height),
                        strokeWidth = strokeWidth,
                    )
                },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                agentsPageHeader(
                    onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                )
                HorizontalDivider(color = AppColors.codeBlockBorderColor())

                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    agenticWorkspacePanel(
                        workDir = workDir,
                        workDirRefreshKey = viewModel.historyRefreshKey,
                        panelWidth = workspacePanelWidth,
                        isExpanded = isWorkspaceExpanded,
                        activePath = tabs.activePath,
                        revealOpenFileRequestKey = revealOpenFileRequestKey,
                        onRevealOpenFile = ::revealActiveAgentFile,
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
                        onOpenTerminal = onOpenTerminal,
                        onQuickOpenFile = { isQuickFileOpenVisible = true },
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
                            onCursorChange = { editorCursor = it },
                            onAddSelectionToAgent = { selection ->
                                toAgentAttachment(workDir, File(selection.path))?.let { file ->
                                    attachments = attachments.addSelection(selection.toAttachment(file))
                                    setChatPanelExpanded(true)
                                    focusAgentInputRequestKey++
                                }
                            },
                        )
                    }
                    if (isChatPanelExpanded) {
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
                        modifier = Modifier.width(visibleChatWidth).fillMaxHeight(),
                    ) {
                        if (isChatPanelExpanded) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                agentRunPanelHeader(
                                    hasActiveConversation = runViewModel.hasActiveConversation,
                                    onNewChat = { newConversationRequestKey++ },
                                    onCollapse = { setChatPanelExpanded(false) },
                                )
                                HorizontalDivider(color = AppColors.codeBlockBorderColor())
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    agenticContent(
                                        skills = skills,
                                        workspace = currentWorkspace,
                                        viewModel = runViewModel,
                                        onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                                        preloadRecord = viewModel.pendingHistoryRecord,
                                        onPreloadConsumed = { viewModel.consumePendingHistoryRecord() },
                                        runHistory = viewModel.runHistory,
                                        onSelectHistoryRecord = {
                                            setChatPanelExpanded(true)
                                            viewModel.selectHistoryRecord(it)
                                        },
                                        onDeleteHistoryRecord = { viewModel.deleteHistoryRecord(it) },
                                        newConversationRequestKey = newConversationRequestKey,
                                        onAgentSkillCountChanged = { agentSkillCount = it },
                                        attachmentContext = AgentAttachmentContext(
                                            attachments = attachments,
                                            openFilePaths = tabs.recentFirstPaths(),
                                            activeFilePath = tabs.activePath,
                                            isActiveFileSelected = tabs.activePath != null && tabs.activePath != excludedActiveFilePath,
                                            activeSelection = editorCursor?.selection,
                                            focusInputRequestKey = focusAgentInputRequestKey,
                                            onAttachmentsChange = { attachments = it },
                                            onActiveFileToggle = {
                                                excludedActiveFilePath =
                                                    if (excludedActiveFilePath == tabs.activePath) null else tabs.activePath
                                            },
                                            onResetActiveFileSelection = { excludedActiveFilePath = null },
                                            searchRequestKey = attachmentSearchRequestKey,
                                            onSearchFiles = {
                                                isTabSwitcherVisible = false
                                                isQuickFileOpenVisible = false
                                                attachmentSearchRequestKey++
                                            },
                                            onRequestInputFocus = { focusAgentInputRequestKey++ },
                                        ),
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
                        } else {
                            agentCollapsedRunRail(
                                isRunning = runViewModel.isRunning,
                                onExpand = { setChatPanelExpanded(true) },
                            )
                        }
                    }
                }
            }
            if (isTabSwitcherVisible) {
                agentTabSwitcher(
                    paths = tabSwitcherPaths,
                    selectedPath = tabSwitcherPaths.getOrNull(tabSwitcherIndex),
                    workDir = workDir,
                    onSelect = { path ->
                        isTabSwitcherVisible = false
                        selectAgentTab(path)
                    },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (isQuickFileOpenVisible) {
                agentQuickFileOpenDialog(
                    workDir = workDir,
                    recentPaths = tabs.recentFirstPaths(),
                    onDismiss = { isQuickFileOpenVisible = false },
                    onOpenFile = { file ->
                        isQuickFileOpenVisible = false
                        updateTabs(tabs.open(file))
                    },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

@Composable
private fun agentsPageHeader(
    onNavigateToSkillsSettings: () -> Unit,
) {
    val headerContentColor = AppColors.sidebarHeaderContentColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(appShellHeaderHeight())
            .background(AppColors.sidebarHeaderColor())
            .padding(horizontal = Spacing.large),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                Icons.Default.Extension,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = headerContentColor,
            )
            Text(
                text = stringResource("agents.view.title"),
                style = AppTextStyles.sectionTitle.copy(color = headerContentColor),
                maxLines = 1,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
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
                        tint = headerContentColor,
                    )
                }
            }
            TextButton(
                onClick = onNavigateToSkillsSettings,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(
                    text = stringResource("agents.view.manage"),
                    color = headerContentColor,
                )
            }
        }
    }
}

@Composable
private fun agentRunPanelHeader(
    hasActiveConversation: Boolean,
    onNewChat: () -> Unit,
    onCollapse: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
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
        themedTooltip(text = stringResource("chat.new"), placement = TooltipPlacement.LEFT) {
            IconButton(
                onClick = onNewChat,
                enabled = hasActiveConversation,
                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = stringResource("chat.new"),
                    modifier = Modifier.size(16.dp),
                    tint = if (hasActiveConversation) MaterialTheme.colorScheme.primary else AppColors.tertiaryIconColor(),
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
                .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED)),
            contentAlignment = Alignment.TopCenter,
        ) {
            themedTooltip(text = stringResource("agents.view.panel.expand"), placement = TooltipPlacement.LEFT) {
                Box(modifier = Modifier.padding(top = Spacing.large)) {
                    IconButton(onClick = onExpand, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(
                            Icons.Default.Extension,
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
    viewModel: AgentRunViewModel,
    onNavigateToSkillsSettings: () -> Unit,
    preloadRecord: AgentRunRecord?,
    onPreloadConsumed: () -> Unit,
    runHistory: List<AgentRunRecord>,
    onSelectHistoryRecord: (AgentRunRecord) -> Unit,
    onDeleteHistoryRecord: (AgentRunRecord) -> Unit,
    newConversationRequestKey: Int,
    onAgentSkillCountChanged: (Int) -> Unit,
    attachmentContext: AgentAttachmentContext,
    homeHeader: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        agenticRunArea(
            skills = skills,
            workspace = workspace,
            viewModel = viewModel,
            preloadRecord = preloadRecord,
            onPreloadConsumed = onPreloadConsumed,
            newConversationRequestKey = newConversationRequestKey,
            runHistory = runHistory,
            onSelectHistoryRecord = onSelectHistoryRecord,
            onDeleteHistoryRecord = onDeleteHistoryRecord,
            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
            onAgentSkillCountChanged = onAgentSkillCountChanged,
            attachmentContext = attachmentContext,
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
    revealOpenFileRequestKey: Int,
    onRevealOpenFile: () -> Unit,
    onExpandedChange: (Boolean) -> Unit,
    onPanelWidthChange: (Dp) -> Unit,
    onPanelWidthChangeEnd: () -> Unit,
    onWorkDirChanged: (File) -> Unit,
    onOpenFile: (File) -> Unit,
    onOpenTerminal: (File) -> Unit,
    onQuickOpenFile: () -> Unit,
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
                            onOpenTerminal = onOpenTerminal,
                            onQuickOpenFile = onQuickOpenFile,
                            openFilePath = activePath,
                            revealOpenFileRequestKey = revealOpenFileRequestKey,
                            onRevealOpenFile = onRevealOpenFile,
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
