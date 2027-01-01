/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.util.AskimoHome
import io.askimo.ui.agent.common.view.AGENT_COLUMN_HEADER_HEIGHT
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.DebugPanelState
import io.askimo.ui.agent.git.state.AgentGitRepoDialogController
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentMenuWorkspace
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommandRequest
import io.askimo.ui.agent.quickrun.model.QuickRunMenuState
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.state.quickRunMenuState
import io.askimo.ui.agent.state.AgentHostStart
import io.askimo.ui.agent.state.AgentsViewModel
import io.askimo.ui.common.dialog.chooseWorkspaceDirectory
import io.askimo.ui.common.footer.provideFooterContent
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.appShellHeaderHeight
import io.askimo.ui.common.workspace.ActiveWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.SwingUtilities

@Composable
fun agentsView(
    activeWorkspace: ActiveWorkspace,
    start: AgentHostStart = AgentHostStart.LastUsed,
    onNavigateToSkillsSettings: () -> Unit = {},
    onOpenTerminal: (File) -> Unit = {},
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit = { _, _, _ -> },
    externalNewConversationRequestKey: Int = 0,
    consumeExternalNewConversationRequest: (Int) -> Boolean = { it > 0 },
    externalCommandRequest: AgentShellCommandRequest? = null,
    consumeExternalCommandRequest: (AgentShellCommandRequest) -> Boolean = { true },
    externalOpenRequest: AgentOpenRequest? = null,
    consumeExternalOpenRequest: (AgentOpenRequest) -> Boolean = { true },
    quickRunPanelState: QuickRunPanelState? = null,
    breakpointStore: BreakpointStore? = null,
    debugPanelState: DebugPanelState? = null,
    onShowQuickRuns: () -> Unit = {},
    onMenuStateChange: (AgentMenuState) -> Unit = {},
) {
    val skillRepository = remember { SkillRepository() }
    val scope = rememberCoroutineScope()
    val viewModel = remember(activeWorkspace) { AgentsViewModel(scope, activeWorkspace, start) }
    val repoDialog = remember { AgentGitRepoDialogController() }
    var skills by remember { mutableStateOf<List<SkillDefinition>>(emptyList()) }
    var areSkillsLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(skillRepository) {
        skills = withContext(Dispatchers.IO) { skillRepository.getSkillsOnly() }
        areSkillsLoaded = true
    }
    val currentWorkspace = viewModel.workspace
    val panels = rememberAgentPanelLayout()

    // Bumped when the header switcher adds, renames, pins or removes a workspace.
    var recentMenuWorkspacesRefreshKey by remember { mutableIntStateOf(0) }
    val recentMenuWorkspaces = rememberRecentAgentMenuWorkspaces(currentWorkspace?.id, recentMenuWorkspacesRefreshKey)
    val quickRunMenu = quickRunPanelState?.quickRunMenuState() ?: QuickRunMenuState()

    val chooseFolderTitle = stringResource("agents.view.empty.choose.folder")

    // Shown by the empty state's button and the File menu's Clone Git Repository…, with or without a workspace.
    var isCloneDialogVisible by remember { mutableStateOf(false) }
    val hostActions = AgentHostActions(
        selectWorkspace = viewModel::selectWorkspace,
        openConversation = viewModel::openConversation,
        openWorkspaceFromPicker = {
            openWorkspaceFromPicker(
                startFolder = workspacePickerStartFolder(currentWorkspace?.path, recentMenuWorkspaces),
                title = chooseFolderTitle,
                onSelect = viewModel::selectWorkspace,
            )
        },
        showCloneDialog = { isCloneDialogVisible = true },
    )
    val context = AgentViewContext(
        scope = scope,
        viewModel = viewModel,
        repoDialog = repoDialog,
        panels = panels,
        skills = skills,
        areSkillsLoaded = areSkillsLoaded,
        recentMenuWorkspaces = recentMenuWorkspaces,
        quickRunMenu = quickRunMenu,
        onWorkspacesChanged = { recentMenuWorkspacesRefreshKey++ },
        hostActions = hostActions,
        onNavigateToSkillsSettings = onNavigateToSkillsSettings,
        onOpenTerminal = onOpenTerminal,
        onRunInTerminal = onRunInTerminal,
        externalNewConversationRequestKey = externalNewConversationRequestKey,
        consumeExternalNewConversationRequest = consumeExternalNewConversationRequest,
        externalCommandRequest = externalCommandRequest,
        consumeExternalCommandRequest = consumeExternalCommandRequest,
        externalOpenRequest = externalOpenRequest,
        consumeExternalOpenRequest = consumeExternalOpenRequest,
        quickRunPanelState = quickRunPanelState,
        breakpointStore = breakpointStore,
        debugPanelState = debugPanelState,
        onShowQuickRuns = onShowQuickRuns,
        onMenuStateChange = onMenuStateChange,
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widths = panels.widths(maxWidth)
        when {
            currentWorkspace != null -> agentWorkspaceContent(currentWorkspace, context, widths)

            viewModel.isResolving -> {
                // Commands stay pending until the workspace resolves, then the workspace branch handles them.
                publishMenuState(AgentMenuState(recentWorkspaces = recentMenuWorkspaces, quickRuns = quickRunMenu), onMenuStateChange)
                agentViewLoadingSkeleton(
                    workspacePanelWidth = widths.workspace,
                    chatPanelWidth = widths.chat,
                    isWorkspaceExpanded = panels.isWorkspaceExpanded,
                    isChatPanelExpanded = panels.isChatPanelExpanded,
                )
            }

            else -> agentNoWorkspaceContent(context)
        }

        if (isCloneDialogVisible) {
            agentCloneRepositoryDialog(
                workspacePath = currentWorkspace?.path ?: recentMenuWorkspaces.firstOrNull { !it.isMissing }?.path,
                onCloned = { directory ->
                    isCloneDialogVisible = false
                    viewModel.selectWorkspace(directory)
                },
                onDismiss = { isCloneDialogVisible = false },
            )
        }
    }
}

/** The folder the workspace picker opens in: the open workspace, else the last one still on disk, else the skills workspace. */
internal fun workspacePickerStartFolder(currentPath: String?, recentWorkspaces: List<AgentMenuWorkspace>): String = currentPath
    ?: recentWorkspaces.firstOrNull { !it.isMissing }?.path
    ?: AskimoHome.skillsWorkspaceDir().toString()

/** Deferred so the modal chooser doesn't run inside the effect that handled the menu command. */
private fun openWorkspaceFromPicker(startFolder: String, title: String, onSelect: (File) -> Unit) {
    SwingUtilities.invokeLater {
        chooseWorkspaceDirectory(startFolder, title)?.let(onSelect)
    }
}

@Composable
private fun agentNoWorkspaceContent(context: AgentViewContext) {
    val hostActions = context.hostActions
    publishMenuState(AgentMenuState(recentWorkspaces = context.recentMenuWorkspaces, quickRuns = context.quickRunMenu), context.onMenuStateChange)
    val commandRequest = context.externalCommandRequest
    LaunchedEffect(commandRequest) {
        if (commandRequest != null && context.consumeExternalCommandRequest(commandRequest)) {
            hostActions.runWithoutWorkspace(commandRequest.command)
        }
    }
    // Opens the requested workspace; the workspace branch then consumes the request and opens
    // the conversation, if any.
    val openRequest = context.externalOpenRequest
    LaunchedEffect(openRequest) {
        openRequest?.workspacePath
            ?.let { File(it).absoluteFile.normalize() }
            ?.takeIf { it.isDirectory }
            ?.let(hostActions.selectWorkspace)
    }
    agentWorkspaceEmptyState(
        onSelectWorkspace = hostActions.selectWorkspace,
        onCloneRepository = hostActions.showCloneDialog,
        onWorkspacesChanged = context.onWorkspacesChanged,
    )
}

@Composable
private fun agentViewLoadingSkeleton(
    workspacePanelWidth: Dp,
    chatPanelWidth: Dp,
    isWorkspaceExpanded: Boolean,
    isChatPanelExpanded: Boolean,
) {
    val borderColor = AppColors.codeBlockBorderColor()
    provideFooterContent(
        start = { agentSkeletonLine(Modifier.width(72.dp).height(10.dp)) },
        center = {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                agentSkeletonLine(Modifier.width(84.dp).height(10.dp))
                agentSkeletonLine(Modifier.width(52.dp).height(10.dp))
            }
        },
    )
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(appShellHeaderHeight())
                    .background(AppColors.sidebarHeaderColor())
                    .padding(horizontal = Spacing.large),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                agentSkeletonLine(Modifier.width(220.dp).height(20.dp))
            }
            HorizontalDivider(color = borderColor)
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                agentWorkspacePanelSkeleton(workspacePanelWidth, isWorkspaceExpanded)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(AppColors.contentSurfaceColor()),
                ) {
                    agentEditorSkeleton()
                }
                agentRunPanelSkeleton(chatPanelWidth, isChatPanelExpanded)
            }
        }
    }
}

@Composable
private fun agentWorkspacePanelSkeleton(width: Dp, isExpanded: Boolean) {
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(AppColors.sidebarSurfaceColor()),
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isExpanded) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(AGENT_COLUMN_HEADER_HEIGHT)
                            .padding(horizontal = Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        agentSkeletonLine(Modifier.width(96.dp).height(12.dp))
                    }
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(Spacing.small),
                        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                    ) {
                        repeat(10) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                agentSkeletonLine(Modifier.size(14.dp))
                                agentSkeletonLine(Modifier.weight(1f).height(10.dp))
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(top = Spacing.large),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    agentSkeletonLine(Modifier.size(20.dp))
                }
            }
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

@Composable
private fun agentEditorSkeleton() {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(AGENT_COLUMN_HEADER_HEIGHT)
                .background(AppColors.contentSurfaceColor())
                .padding(horizontal = Spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            agentSkeletonLine(Modifier.width(84.dp).height(12.dp))
            agentSkeletonLine(Modifier.width(68.dp).height(12.dp))
        }
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            agentSkeletonLine(Modifier.fillMaxWidth(0.52f).height(14.dp))
            agentSkeletonLine(Modifier.fillMaxWidth(0.78f).height(12.dp))
            agentSkeletonLine(Modifier.fillMaxWidth(0.63f).height(12.dp))
            Spacer(modifier = Modifier.height(Spacing.small))
            agentSkeletonLine(Modifier.fillMaxWidth(0.42f).height(14.dp))
            agentSkeletonLine(Modifier.fillMaxWidth(0.72f).height(12.dp))
        }
    }
}

@Composable
private fun agentRunPanelSkeleton(width: Dp, isExpanded: Boolean) {
    Row(modifier = Modifier.fillMaxHeight()) {
        if (isExpanded) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
        Box(
            modifier = Modifier
                .width(width)
                .fillMaxHeight()
                .background(AppColors.contentSurfaceColor()),
        ) {
            if (isExpanded) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(AGENT_COLUMN_HEADER_HEIGHT)
                            .background(AppColors.contentSurfaceColor())
                            .padding(horizontal = Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        agentSkeletonLine(Modifier.width(88.dp).height(12.dp))
                    }
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(Spacing.medium),
                        verticalArrangement = Arrangement.spacedBy(Spacing.large),
                    ) {
                        agentSkeletonLine(Modifier.fillMaxWidth(0.72f).height(40.dp))
                        agentSkeletonLine(Modifier.fillMaxWidth(0.58f).height(40.dp))
                        Spacer(modifier = Modifier.weight(1f))
                        agentSkeletonLine(Modifier.fillMaxWidth().height(38.dp))
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().padding(top = Spacing.large),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    agentSkeletonLine(Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun agentSkeletonLine(modifier: Modifier) {
    Box(
        modifier = modifier.background(
            color = AppColors.skeletonPlaceholderColor(),
            shape = RoundedCornerShape(4.dp),
        ),
    )
}

/** Publishes [state] to the window's menu bar whenever it changes. */
@Composable
internal fun publishMenuState(state: AgentMenuState, onMenuStateChange: (AgentMenuState) -> Unit) {
    val currentOnMenuStateChange by rememberUpdatedState(onMenuStateChange)
    LaunchedEffect(state) { currentOnMenuStateChange(state) }
}
