/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.DebugPanelState
import io.askimo.ui.agent.git.model.AgentEditorChangesRequest
import io.askimo.ui.agent.git.state.AgentGitRepoDialogController
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchCommand
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentMenuWorkspace
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommandRequest
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.quickrun.model.QuickRunMenuState
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import io.askimo.ui.agent.state.AgentWorkspaceTabSessions
import io.askimo.ui.agent.state.AgentsViewModel
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import kotlinx.coroutines.CoroutineScope
import java.io.File

internal val MIN_WORKSPACE_PANEL_WIDTH = PanelLayoutPreferences.MIN_AGENT_WORKSPACE_PANEL_WIDTH.dp
internal val MIN_CHAT_PANEL_WIDTH = PanelLayoutPreferences.MIN_AGENT_CHAT_PANEL_WIDTH.dp
private val MIN_EDITOR_WIDTH = 160.dp
internal val COLLAPSED_PANEL_WIDTH = 56.dp
internal val PANEL_RESIZE_HANDLE_WIDTH = 4.dp

private fun maxPanelWidth(totalWidth: Dp, otherPanelsWidth: Dp, minWidth: Dp, editorMinimumWidth: Dp): Dp = (totalWidth - otherPanelsWidth - editorMinimumWidth).coerceAtLeast(minWidth)

/** The widths the side panels get in [AgentPanelLayout.widths], and how far a drag may widen each one. */
internal data class AgentPanelWidths(
    val workspace: Dp,
    val chat: Dp,
    val maxWorkspaceDrag: Dp,
    val maxChatDrag: Dp,
)

/**
 * Lays out the side panels in [totalWidth]. They may grow until the editor hits its minimum,
 * and the workspace panel keeps priority when the window shrinks.
 */
internal fun agentPanelWidths(
    totalWidth: Dp,
    isWorkspaceExpanded: Boolean,
    workspacePanelWidth: Dp,
    isChatPanelExpanded: Boolean,
    chatPanelWidth: Dp,
    editorMinimumWidth: Dp = MIN_EDITOR_WIDTH,
): AgentPanelWidths {
    val chatReservedWidth = if (isChatPanelExpanded) MIN_CHAT_PANEL_WIDTH + PANEL_RESIZE_HANDLE_WIDTH else COLLAPSED_PANEL_WIDTH
    val workspace = if (isWorkspaceExpanded) {
        workspacePanelWidth.coerceIn(
            MIN_WORKSPACE_PANEL_WIDTH,
            maxPanelWidth(totalWidth, chatReservedWidth, MIN_WORKSPACE_PANEL_WIDTH, editorMinimumWidth),
        )
    } else {
        COLLAPSED_PANEL_WIDTH
    }
    val maxChatDrag = maxPanelWidth(totalWidth, workspace + PANEL_RESIZE_HANDLE_WIDTH, MIN_CHAT_PANEL_WIDTH, editorMinimumWidth)
    val chat = if (isChatPanelExpanded) chatPanelWidth.coerceIn(MIN_CHAT_PANEL_WIDTH, maxChatDrag) else COLLAPSED_PANEL_WIDTH
    val chatOccupiedWidth = if (isChatPanelExpanded) chat + PANEL_RESIZE_HANDLE_WIDTH else COLLAPSED_PANEL_WIDTH
    return AgentPanelWidths(
        workspace = workspace,
        chat = chat,
        maxWorkspaceDrag = maxPanelWidth(totalWidth, chatOccupiedWidth, MIN_WORKSPACE_PANEL_WIDTH, editorMinimumWidth),
        maxChatDrag = maxChatDrag,
    )
}

/** Agent panel state. Pass it from a longer-lived composition to preserve temporary layout modes across navigation. */
class AgentPanelLayout internal constructor(
    isWorkspaceExpanded: Boolean,
    isChatPanelExpanded: Boolean,
    workspacePanelWidth: Dp,
    chatPanelWidth: Dp,
) {
    private data class SavedLayout(
        val isWorkspaceExpanded: Boolean,
        val isChatPanelExpanded: Boolean,
        val workspacePanelWidth: Dp,
        val chatPanelWidth: Dp,
    )

    internal var isWorkspaceExpanded by mutableStateOf(isWorkspaceExpanded)
        private set
    internal var isChatPanelExpanded by mutableStateOf(isChatPanelExpanded)
        private set
    internal var isChatMaximized by mutableStateOf(false)
        private set
    internal var workspacePanelWidth by mutableStateOf(workspacePanelWidth)
        private set
    internal var chatPanelWidth by mutableStateOf(chatPanelWidth)
        private set

    private var savedLayout: SavedLayout? = null
    private var maximizedChatWidth by mutableStateOf<Dp?>(null)

    internal fun widths(totalWidth: Dp): AgentPanelWidths {
        val widths = agentPanelWidths(
            totalWidth = totalWidth,
            isWorkspaceExpanded = isWorkspaceExpanded,
            workspacePanelWidth = workspacePanelWidth,
            isChatPanelExpanded = isChatPanelExpanded,
            chatPanelWidth = chatPanelWidth,
            editorMinimumWidth = if (isChatMaximized) 0.dp else MIN_EDITOR_WIDTH,
        )
        return if (isChatMaximized) {
            widths.copy(chat = maximizedChatWidth?.coerceIn(MIN_CHAT_PANEL_WIDTH, widths.maxChatDrag) ?: widths.maxChatDrag)
        } else {
            widths
        }
    }

    internal fun updateWorkspaceExpanded(expanded: Boolean) {
        isWorkspaceExpanded = expanded
        PanelLayoutPreferences.setAgentWorkspacePanelExpanded(expanded)
    }

    internal fun updateChatPanelExpanded(expanded: Boolean) {
        if (isChatMaximized && isChatPanelExpanded == expanded) return
        if (isChatMaximized) restoreChatLayout()
        isChatPanelExpanded = expanded
        PanelLayoutPreferences.setAgentChatPanelExpanded(expanded)
    }

    internal fun toggleChatMaximized() {
        if (isChatMaximized) {
            restoreChatLayout()
        } else {
            savedLayout = SavedLayout(isWorkspaceExpanded, isChatPanelExpanded, workspacePanelWidth, chatPanelWidth)
            isChatMaximized = true
            isWorkspaceExpanded = false
            isChatPanelExpanded = true
            maximizedChatWidth = null
        }
    }

    private fun restoreChatLayout() {
        val layout = savedLayout ?: return
        isChatMaximized = false
        isWorkspaceExpanded = layout.isWorkspaceExpanded
        isChatPanelExpanded = layout.isChatPanelExpanded
        workspacePanelWidth = layout.workspacePanelWidth
        chatPanelWidth = layout.chatPanelWidth
        savedLayout = null
        maximizedChatWidth = null
    }

    internal fun expandWorkspace() {
        if (!isWorkspaceExpanded) updateWorkspaceExpanded(true)
    }

    /** Widens the files panel by [delta], which grows to the right, up to [maxWidth]. */
    internal fun resizeWorkspace(delta: Dp, maxWidth: Dp) {
        workspacePanelWidth = (workspacePanelWidth.coerceAtMost(maxWidth) + delta).coerceIn(MIN_WORKSPACE_PANEL_WIDTH, maxWidth)
    }

    /** Widens the agent panel by a leftward drag of [delta], up to [maxWidth]. */
    internal fun resizeChat(delta: Dp, maxWidth: Dp) {
        if (isChatMaximized) {
            val currentWidth = maximizedChatWidth ?: maxWidth
            maximizedChatWidth = (currentWidth - delta).coerceIn(MIN_CHAT_PANEL_WIDTH, maxWidth)
        } else {
            chatPanelWidth = (chatPanelWidth.coerceAtMost(maxWidth) - delta).coerceIn(MIN_CHAT_PANEL_WIDTH, maxWidth)
        }
    }

    internal fun saveWorkspaceWidth() {
        PanelLayoutPreferences.setAgentWorkspacePanelWidth(workspacePanelWidth.value.toInt())
    }

    internal fun saveChatWidth() {
        if (!isChatMaximized) PanelLayoutPreferences.setAgentChatPanelWidth(chatPanelWidth.value.toInt())
    }
}

@Composable
fun rememberAgentPanelLayout(): AgentPanelLayout = remember {
    AgentPanelLayout(
        isWorkspaceExpanded = PanelLayoutPreferences.getAgentWorkspacePanelExpanded(),
        isChatPanelExpanded = PanelLayoutPreferences.getAgentChatPanelExpanded(),
        workspacePanelWidth = PanelLayoutPreferences.getAgentWorkspacePanelWidth().dp,
        chatPanelWidth = PanelLayoutPreferences.getAgentChatPanelWidth().dp,
    )
}

/** The Ctrl+Tab switcher: the tabs in recently used order when it opened, and the one it points at. */
internal data class AgentTabSwitcher(
    val isVisible: Boolean = false,
    val paths: List<String> = emptyList(),
    val index: Int = 0,
) {
    val selectedPath: String? get() = paths.getOrNull(index)

    /**
     * Steps [direction] through the tabs. A closed switcher opens one step from [activePath] in
     * [recentPaths], unless fewer than two tabs are open; an open one cycles through its own list.
     */
    fun moved(direction: Int, recentPaths: List<String>, activePath: String?): AgentTabSwitcher = when {
        isVisible -> if (paths.isEmpty()) this else copy(index = (index + direction + paths.size) % paths.size)

        recentPaths.size < 2 -> this

        else -> {
            val currentIndex = recentPaths.indexOf(activePath).coerceAtLeast(0)
            AgentTabSwitcher(
                isVisible = true,
                paths = recentPaths,
                index = (currentIndex + direction + recentPaths.size) % recentPaths.size,
            )
        }
    }
}

/** What the agent view shows for one workspace folder; a new folder starts fresh. */
internal class AgentWorkspaceViewState(tabs: AgentWorkspaceTabs, attachments: AgentAttachmentSet) {
    var tabs by mutableStateOf(tabs)
    var editorRevealRequest by mutableStateOf<AgentEditorRevealRequest?>(null)
    var editorChangesRequest by mutableStateOf<AgentEditorChangesRequest?>(null)
    var tabSwitcher by mutableStateOf(AgentTabSwitcher())
    var isQuickFileOpenVisible by mutableStateOf(false)
    var attachments by mutableStateOf(attachments)
    var excludedActiveFilePath by mutableStateOf<String?>(null)
    var attachmentSearchRequestKey by mutableIntStateOf(0)
    var revealOpenFileRequestKey by mutableIntStateOf(0)
    var editorNavigationCommand by mutableStateOf<AgentEditorNavigationCommand?>(null)
    var editorSearchCommand by mutableStateOf<AgentEditorSearchCommand?>(null)
    var isBreakpointsDialogVisible by mutableStateOf(false)

    /** Workspace-relative path whose agent changes are shown in a diff dialog, or `null`. */
    var agentChangeDiffPath by mutableStateOf<String?>(null)
}

@Composable
internal fun rememberAgentWorkspaceViewState(workspace: Workspace, workDir: File): AgentWorkspaceViewState = remember(workspace.path) {
    AgentWorkspaceViewState(
        tabs = AgentWorkspaceTabSessions.get(workspace.id, workspace.path),
        attachments = AgentAttachmentSet(workDir),
    )
}

/**
 * Editor state that outlives a workspace switch: the editor stays composed across one and only
 * reports changes. Request ids keep growing so a new request never equals a handled one.
 */
internal class AgentEditorHostState {
    val focusRequester = FocusRequester()
    var hasAgentViewFocus by mutableStateOf(false)
    var editorCursor by mutableStateOf<AgentEditorCursor?>(null)
    var focusAgentInputRequestKey by mutableIntStateOf(0)
    var isEditorFindAvailable by mutableStateOf(false)
    var isEditorFormatAvailable by mutableStateOf(false)
    var editorFormatRequest by mutableStateOf<Long?>(null)
    var canToggleMarkdownPreview by mutableStateOf(false)
    var markdownPreviewToggleRequest by mutableStateOf<Long?>(null)
    var showAllWorkspacesRequestKey by mutableIntStateOf(0)

    /** The open request that already switched the workspace, so it isn't switched to twice. */
    var openRequestSwitchedId by mutableIntStateOf(0)
    var lastRevealRequestId by mutableLongStateOf(0L)
    var lastChangesRequestId by mutableLongStateOf(0L)
    var lastNavigationCommandId by mutableLongStateOf(0L)
    var lastSearchCommandId by mutableLongStateOf(0L)
    var lastFormatRequestId by mutableLongStateOf(0L)
    var lastMarkdownPreviewToggleRequestId by mutableLongStateOf(0L)

    /**
     * Agent shortcuts only fire while focus is inside the view, so it takes focus back when nothing
     * inside holds it, e.g. after the focused editor was disposed, without stealing it from a child.
     */
    fun reclaimFocus() {
        if (!hasAgentViewFocus) {
            val _ = runCatching { focusRequester.requestFocus() }
        }
    }
}

/** What [agentsView] passes to an open workspace: its caller's inputs and the state it keeps across workspaces. */
internal class AgentViewContext(
    val scope: CoroutineScope,
    val viewModel: AgentsViewModel,
    val repoDialog: AgentGitRepoDialogController,
    val panels: AgentPanelLayout,
    val skills: List<SkillDefinition>,
    val areSkillsLoaded: Boolean,
    val recentMenuWorkspaces: List<AgentMenuWorkspace>,
    val quickRunMenu: QuickRunMenuState,
    val onWorkspacesChanged: () -> Unit,
    val hostActions: AgentHostActions,
    val onNavigateToSkillsSettings: () -> Unit,
    val onOpenTerminal: (File) -> Unit,
    val onRunInTerminal: (directory: File, command: String, title: String) -> Unit,
    val externalNewConversationRequestKey: Int,
    val consumeExternalNewConversationRequest: (Int) -> Boolean,
    val externalCommandRequest: AgentShellCommandRequest?,
    val consumeExternalCommandRequest: (AgentShellCommandRequest) -> Boolean,
    val externalOpenRequest: AgentOpenRequest?,
    val consumeExternalOpenRequest: (AgentOpenRequest) -> Boolean,
    val quickRunPanelState: QuickRunPanelState?,
    val breakpointStore: BreakpointStore?,
    val debugPanelState: DebugPanelState?,
    val onShowQuickRuns: () -> Unit,
    val onMenuStateChange: (AgentMenuState) -> Unit,
)
