/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.config.AppConfig
import io.askimo.core.config.FeatureFlags
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalBackgroundActive
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.session.sessionMemoryDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.io.File
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun chatView(
    state: ChatState,
    actions: ChatActions,
    provider: String? = null,
    model: String? = null,
    onJumpToMessage: (String, Instant) -> Unit = { _, _ -> },
    onStateChange: (TextFieldValue, List<FileAttachmentDTO>, ChatMessageDTO?) -> Unit = { _, _, _ -> },
    sessionId: String? = null,
    onRenameSession: (String) -> Unit = {},
    onExportSession: (String) -> Unit = {},
    onDeleteSession: (String) -> Unit = {},
    onStarSession: (String, Boolean) -> Unit = { _, _ -> },
    onNavigateToProject: ((String) -> Unit)? = null,
    onNavigateToMcpSettings: (() -> Unit)? = null,
    onNavigateToResourceCollections: (() -> Unit)? = null,
    onNavigateToPlans: (() -> Unit)? = null,
    onNavigateToAgents: (() -> Unit)? = null,
    onNavigateToDiscover: (() -> Unit)? = null,
    onMoveSessionToNewProject: (sessionId: String) -> Unit = {},
    userAvatarPath: String? = null,
    serverBaseUrl: String? = null,
    projectSidePanelSlot: @Composable (
        project: Project?,
        ragIndexingStatus: String?,
        ragIndexingPercentage: Int?,
        indexedPaths: Set<String>,
        isExpanded: Boolean,
        onExpandedChange: (Boolean) -> Unit,
        onAddToChat: (List<String>) -> Unit,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
) {
    val project = state.project
    // Empty state: no messages yet and not in search mode — center the welcome
    // message together with the chat input field in the middle of the view.
    val isEmptyState = !state.isSearchMode && state.messages.isEmpty()

    val scope = rememberCoroutineScope()
    val inputState = remember(sessionId) { TextFieldState() }
    var attachments by remember(sessionId) { mutableStateOf(emptyList<FileAttachmentDTO>()) }
    // Session-scoped on ChatViewModel (see ChatState.editingMessage) rather than local Compose
    // state — survives view navigation and is reliably reset by clearChat()/session switches,
    // instead of relying on sessionId change timing (which lags behind "New Chat").
    val editingMessage = state.editingMessage
    var editingAIMessage by remember(sessionId) { mutableStateOf<ChatMessageDTO?>(null) }

    // Labels assigned to this session — shown as badges in the header.
    val sessionLabels = rememberSessionLabels(sessionId)

    val attachFiles: (List<File>) -> Unit = { files ->
        scope.launch { attachments = withDroppedFiles(attachments, files) }
    }
    val fileDrop = rememberFileDrop(attachFiles)

    // When there is no project (e.g. user clicked "New Chat"), drop any pending
    // attachments that were added from the project side panel.
    @Suppress("NullKeyTriggeredEffect") // Clears on leaving a project; a skipped null → project → null had nothing to clear.
    LaunchedEffect(project) {
        if (project == null) attachments = emptyList()
    }

    // Notify parent of state changes
    LaunchedEffect(inputState, attachments, editingMessage) {
        snapshotFlow { TextFieldValue(inputState.text.toString(), inputState.selection, inputState.composition) }
            .collect { onStateChange(it, attachments, editingMessage) }
    }

    // Session memory dialog state
    var isSessionMemoryDialogVisible by remember { mutableStateOf(false) }
    var sessionMemorySessionId by remember { mutableStateOf<String?>(null) }

    // Hoisted scroll state — owned here so the whole messages area responds to scroll
    // regardless of mouse position within the chat panel.
    val messagesScrollState = rememberScrollState()

    val ragState = rememberProjectRagState(project)
    val projectIndexStateManager = remember { GlobalContext.get().get<ProjectIndexStateManager>() }
    val indexedPaths by projectIndexStateManager.indexedPaths.collectAsState()

    // Side panel state (RAG sources, MCP, etc.)
    var isSidePanelExpanded by remember { mutableStateOf(PanelLayoutPreferences.getProjectSidePanelExpanded()) }
    LaunchedEffect(isSidePanelExpanded) {
        PanelLayoutPreferences.setProjectSidePanelExpanded(isSidePanelExpanded)
    }

    // Keep project-index cache in sync with the currently open project.
    LaunchedEffect(project?.id, ragState.status) {
        syncProjectIndex(projectIndexStateManager, project?.id, ragState.status)
    }

    val searchFocusRequester = remember { FocusRequester() }
    val inputFocusRequester = remember { FocusRequester() }
    val chatViewFocusRequester = remember { FocusRequester() }
    // Focus requester for the scrollable message list — lets keyboard-only users jump focus
    // into the conversation (Cmd/Ctrl+Shift+J) instead of relying on mouse hover/scroll to
    // reach per-message action buttons (copy/play/edit/retry).
    val messageListFocusRequester = remember { FocusRequester() }

    // Resolved outside the onPreviewKeyEvent lambda below since stringResource() is
    // @Composable and that lambda runs outside of composition.
    val voiceErrorTitle = stringResource("chat.voice.error.title")
    val selectFileTitle = stringResource("chat.select.file")
    val saveDialogTitle = stringResource("attachment.save.file")

    // Stable holder for the mic toggle — populated via SideEffect by chatInputField's
    // onVoiceToggleHandlerReady so the global AppShortcut.TOGGLE_VOICE_RECORDING handler below
    // can trigger it even when the input field itself isn't focused.
    val voiceToggleHandler = remember { VoiceToggleHandler() }

    chatFocusEffects(
        isSearchMode = state.isSearchMode,
        editingMessage = editingMessage,
        sessionId = sessionId,
        isEmptyState = isEmptyState,
        chatViewFocusRequester = chatViewFocusRequester,
        inputFocusRequester = inputFocusRequester,
    )

    val avatars = rememberAvatarPainters(userAvatarPath, serverBaseUrl)

    // Plain composable lambda — NOT cached via remember/movableContentOf. That
    // optimization (meant to preserve text-field focus/scroll when this call site
    // moves between the centered "empty state" position and the bottom input bar)
    // repeatedly caused correctness bugs: it freezes whatever inputText/attachments/
    // editingMessage state objects existed when the closure was first built, so
    // later session switches / new-chat transitions / the isEmptyState relocation
    // itself could silently read or write stale state. Rendering directly from live
    // state each recomposition trades a minor one-time focus flicker (only on the
    // very first message of a brand-new empty chat) for eliminating that whole class
    // of bugs.
    val inputField: @Composable (Modifier) -> Unit = { fieldModifier ->
        chatViewInput(
            state = state,
            actions = actions,
            inputState = inputState,
            attachments = attachments,
            onAttachmentsChange = { attachments = it },
            sessionId = sessionId,
            onNavigateToMcpSettings = onNavigateToMcpSettings,
            onNavigateToResourceCollections = onNavigateToResourceCollections,
            voiceToggleHandler = voiceToggleHandler,
            modifier = fieldModifier,
        )
    }

    val messageCallbacks = ChatMessageCallbacks(
        onJumpToMessage = onJumpToMessage,
        onEditMessage = { message ->
            startEditing(
                message = message,
                actions = actions,
                inputState = inputState,
                onEditUserMessage = { attachments = it },
                onEditAiMessage = { editingAIMessage = it },
            )
        },
        onDownloadAttachment = { attachment -> scope.launch { saveAttachmentCopy(attachment, saveDialogTitle) } },
        avatars = avatars,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> event.dragData() is DragData.FilesList },
                target = fileDrop.target,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(if (LocalBackgroundActive.current) Color.Transparent else MaterialTheme.colorScheme.surface)
                .focusRequester(chatViewFocusRequester)
                .focusable()
                .onPreviewKeyEvent { keyEvent ->
                    handleChatShortcut(
                        KeyMapManager.handleKeyEvent(keyEvent),
                        ChatShortcutActions(
                            isSearchMode = state.isSearchMode,
                            hasSearchResults = state.searchResults.isNotEmpty(),
                            isLoading = state.isLoading,
                            isVoiceEnabled = voiceToggleHandler.isEnabled,
                            openSearch = { actions.searchMessages("") },
                            closeSearch = actions::clearSearch,
                            nextSearchResult = actions::nextSearchResult,
                            previousSearchResult = actions::previousSearchResult,
                            toggleLastResponsePlayback = { toggleLastResponsePlayback(state.messages, scope, voiceErrorTitle) },
                            focusMessageList = { messageListFocusRequester.requestFocus() },
                            attachFile = {
                                scope.launch { attachFiles(FileDialogUtils.pickFilePaths(selectFileTitle).map(::File)) }
                            },
                            toggleVoice = { voiceToggleHandler.toggle() },
                        ),
                    )
                },
        ) {
            // Main chat area (left side)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                // Session header with title and directive selector — hidden on the empty
                // "new chat" state since there's no session title/actions to show yet.
                val shouldShowHeader = provider != null && model != null && !isEmptyState
                if (shouldShowHeader) {
                    chatSessionHeader(
                        state = state,
                        sessionId = sessionId,
                        sessionLabels = sessionLabels,
                        ragState = ragState,
                        onNavigateToProject = onNavigateToProject,
                        onJumpToMessage = onJumpToMessage,
                        onToggleBookmark = actions::toggleBookmark,
                        menuActions = ChatSessionMenuActions(
                            onRename = onRenameSession,
                            onExport = onExportSession,
                            onDelete = onDeleteSession,
                            onStar = onStarSession,
                            onMoveToNewProject = onMoveSessionToNewProject,
                            onShowSummary = { sid ->
                                sessionMemorySessionId = sid
                                isSessionMemoryDialogVisible = true
                            },
                        ),
                    )
                }
                chatMainColumnBody(
                    state = state,
                    actions = actions,
                    sessionId = sessionId,
                    isEmptyState = isEmptyState,
                    scrollState = messagesScrollState,
                    searchFocusRequester = searchFocusRequester,
                    messageListFocusRequester = messageListFocusRequester,
                    messageCallbacks = messageCallbacks,
                    welcomeLinks = { chatWelcomeLinks(onNavigateToPlans, onNavigateToAgents, onNavigateToDiscover) },
                    inputField = inputField,
                )
            }

            // Project Side Panel (right side) — only shown when session belongs to a project
            if (project != null) {
                projectSidePanelSlot(
                    project,
                    ragState.status,
                    ragState.percentage,
                    indexedPaths,
                    isSidePanelExpanded,
                    { isSidePanelExpanded = it },
                    { filePaths -> attachments = withNewFileAttachments(attachments, filePaths) },
                )
            }
        }

        // Drag-and-drop overlay — shown while files are being dragged over the chat area
        if (fileDrop.isDragging) fileDropOverlay()
    }

    editingAIMessage?.let { message ->
        aiMessageEditDialog(
            message = message,
            onDismiss = { editingAIMessage = null },
            onSave = { newContent -> message.id?.let { actions.updateAIMessage(it, newContent) } },
        )
    }

    if (isSessionMemoryDialogVisible) {
        sessionMemoryDialog(
            sessionId = sessionMemorySessionId,
            onLoadMemory = { sid ->
                withContext(Dispatchers.IO) {
                    DatabaseManager.getInstance().getSessionMemoryRepository().getBySessionId(sid)
                }
            },
            onDismiss = {
                isSessionMemoryDialogVisible = false
                sessionMemorySessionId = null
            },
        )
    }
}

/** Holds the mic toggle of the input field so the global shortcut can reach it. */
private class VoiceToggleHandler {
    var isEnabled: Boolean = false
    var toggle: () -> Unit = {}
}

/** [current] plus [files], or [current] with an error posted when one of them is too large. */
private fun withDroppedFiles(current: List<FileAttachmentDTO>, files: List<File>): List<FileAttachmentDTO> {
    if (files.isEmpty()) return current
    val error = oversizedFileError(files, AppConfig.indexing.maxFileBytes)
    if (error != null) {
        EventBus.post(error)
        return current
    }
    return current + files.map { it.toAttachment() }
}

private suspend fun syncProjectIndex(manager: ProjectIndexStateManager, projectId: String?, ragStatus: String?) {
    manager.activateProject(projectId)
    // Refresh after completed runs; activateProject already covers initial load.
    if (projectId != null && ragStatus == "completed") {
        manager.refreshActiveProject()
    }
}

/** Puts a user message into the input field for editing, or opens the dialog for an AI message. */
private fun startEditing(
    message: ChatMessageDTO,
    actions: ChatActions,
    inputState: TextFieldState,
    onEditUserMessage: (List<FileAttachmentDTO>) -> Unit,
    onEditAiMessage: (ChatMessageDTO) -> Unit,
) {
    if (!message.isUser) {
        onEditAiMessage(message)
        return
    }
    actions.startEditingMessage(message)
    inputState.setTextAndPlaceCursorAtStart(message.content)
    onEditUserMessage(message.attachments)
}

/** Everything under the header: search bar, messages, tool approval, memory banners and input. */
@Composable
private fun ColumnScope.chatMainColumnBody(
    state: ChatState,
    actions: ChatActions,
    sessionId: String?,
    isEmptyState: Boolean,
    scrollState: ScrollState,
    searchFocusRequester: FocusRequester,
    messageListFocusRequester: FocusRequester,
    messageCallbacks: ChatMessageCallbacks,
    welcomeLinks: @Composable () -> Unit,
    inputField: @Composable (Modifier) -> Unit,
) {
    // Search bar - fixed at top, always visible when search mode is active
    if (state.isSearchMode) {
        HorizontalDivider()
        chatSearchBar(state, actions, searchFocusRequester)
    }

    var isWarningBannerDismissed by remember(sessionId) { mutableStateOf(false) }
    val memoryBanners: @Composable () -> Unit = {
        memoryBanners(
            state = state,
            isWarningDismissed = isWarningBannerDismissed,
            onDismissWarning = { isWarningBannerDismissed = true },
            onCompress = actions::compressMemory,
        )
    }

    chatScrollEffects(state, actions, scrollState)

    chatMessagesArea(
        state = state,
        actions = actions,
        isEmptyState = isEmptyState,
        scrollState = scrollState,
        messageListFocusRequester = messageListFocusRequester,
        callbacks = messageCallbacks,
        welcomeContent = {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.large),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                Text(
                    stringResource("chat.welcome"),
                    style = AppTextStyles.body,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                memoryBanners()
                inputField(Modifier.fillMaxWidth())
                welcomeLinks()
            }
        },
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    )

    // Tool approval banner — inline between messages and input field
    state.pendingToolApproval?.let { approval ->
        toolApprovalBanner(approval.toolName, onApprove = approval.approve, onDeny = approval.deny)
    }

    if (!isEmptyState) {
        memoryBanners()
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            inputField(
                Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(Spacing.large),
            )
        }
    }
}

@Composable
private fun memoryBanners(
    state: ChatState,
    isWarningDismissed: Boolean,
    onDismissWarning: () -> Unit,
    onCompress: () -> Unit,
) {
    if (state.memoryPressureLevel == MemoryPressureLevel.WARNING && !isWarningDismissed) {
        memoryPressureBanner(
            message = stringResource("memory.pressure.warning.message"),
            isCritical = false,
            isCompressing = state.isCompressing,
            onDismiss = onDismissWarning,
            onCompress = onCompress,
        )
    }
    if (state.memoryPressureLevel == MemoryPressureLevel.CRITICAL) {
        memoryPressureBanner(
            message = stringResource("memory.pressure.critical.message"),
            isCritical = true,
            isCompressing = state.isCompressing,
            onDismiss = null,
            onCompress = onCompress,
        )
    }
}

@Composable
private fun chatViewInput(
    state: ChatState,
    actions: ChatActions,
    inputState: TextFieldState,
    attachments: List<FileAttachmentDTO>,
    onAttachmentsChange: (List<FileAttachmentDTO>) -> Unit,
    sessionId: String?,
    onNavigateToMcpSettings: (() -> Unit)?,
    onNavigateToResourceCollections: (() -> Unit)?,
    voiceToggleHandler: VoiceToggleHandler,
    modifier: Modifier,
) {
    val canSend = !state.isLoading && !state.isThinking
    chatInputField(
        inputState = inputState,
        attachments = attachments,
        onAttachmentsChange = onAttachmentsChange,
        onSendMessage = { mode ->
            if (inputState.text.isNotBlank() && canSend) {
                actions.sendOrEditMessage(
                    mode,
                    inputState.text.toString(),
                    attachments,
                    state.editingMessage,
                    state.enabledMcpServerIds,
                )
                inputState.clearText()
                onAttachmentsChange(emptyList())
                actions.cancelEditingMessage()
            }
        },
        isLoading = state.isLoading,
        isThinking = state.isThinking,
        onStopResponse = { actions.cancelResponse() },
        errorMessage = state.errorMessage,
        editingMessage = state.editingMessage,
        onCancelEdit = {
            actions.cancelEditingMessage()
            inputState.clearText()
            onAttachmentsChange(emptyList())
        },
        sessionId = sessionId,
        enabledServerIds = state.enabledMcpServerIds,
        onEnabledServerIdsChange = { actions.setEnabledMcpServers(it) },
        onNavigateToMcpSettings = onNavigateToMcpSettings,
        // Directives chip — selection controlled here; CRUD managed inside chatInputField
        selectedDirective = state.selectedDirective,
        onToggleDirective = { id -> actions.setDirective(id) },
        isProjectSession = state.project != null,
        onWebSearchInRagChange = { enabled -> actions.setWebSearchInRag(enabled) },
        // Resource Collections chip — persistent chip selection (see ChatState.activeResourceCollectionIds)
        activeResourceCollectionIds = state.activeResourceCollectionIds,
        onActiveResourceCollectionsChange = { ids -> actions.setActiveResourceCollections(ids) },
        onNavigateToResourceCollections = onNavigateToResourceCollections,
        memoryPressureLevel = state.memoryPressureLevel,
        memoryUtilization = state.memoryUtilization,
        memoryUsedTokens = state.memoryUsedTokens,
        memoryBudgetTokens = state.memoryBudgetTokens,
        isCompressing = state.isCompressing,
        isContextSizeLearned = state.isContextSizeLearned,
        onCompressMemory = { actions.compressMemory() },
        onVoiceToggleHandlerReady = { enabled, toggle ->
            voiceToggleHandler.isEnabled = enabled
            voiceToggleHandler.toggle = toggle
        },
        modifier = modifier,
    )
}

/**
 * Banner shown above the chat input when memory pressure is [MemoryPressureLevel.WARNING]
 * or [MemoryPressureLevel.CRITICAL].
 *
 * - WARNING  → amber container, soft, dismissible.
 * - CRITICAL → error container, persistent (no dismiss button).
 */
@Composable
private fun memoryPressureBanner(
    message: String,
    isCritical: Boolean,
    isCompressing: Boolean,
    onDismiss: (() -> Unit)?,
    onCompress: () -> Unit,
) {
    val bg = if (isCritical) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer
    }
    val fg = if (isCritical) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = Spacing.large, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(
            text = if (isCompressing) stringResource("memory.pressure.compressing") else message,
            style = AppTextStyles.hint,
            color = fg,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onCompress,
            enabled = !isCompressing,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            if (isCompressing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
            } else {
                Text(
                    text = stringResource("memory.pressure.action.compress"),
                    color = fg,
                )
            }
        }
        if (onDismiss != null) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/**
 * Links under the empty-chat input that point to the other ways of working in Askimo, one per row.
 * Each link is hidden when its feature is turned off or the host app doesn't provide the navigation.
 */
@Composable
internal fun chatWelcomeLinks(
    onNavigateToPlans: (() -> Unit)?,
    onNavigateToAgents: (() -> Unit)?,
    onNavigateToDiscover: (() -> Unit)?,
) {
    val links = buildList {
        if (FeatureFlags.arePlansEnabled && onNavigateToPlans != null) {
            add(stringResource("chat.welcome.plans") to onNavigateToPlans)
        }
        if (FeatureFlags.areAgentsEnabled && onNavigateToAgents != null) {
            add(stringResource("chat.welcome.agents") to onNavigateToAgents)
        }
        if (onNavigateToDiscover != null) {
            add(stringResource("chat.welcome.explore") to onNavigateToDiscover)
        }
    }
    if (links.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        links.forEach { (label, onClick) ->
            linkButton(onClick = onClick) {
                Text(label, style = AppTextStyles.caption)
            }
        }
    }
}

private fun TextFieldState.setTextAndPlaceCursorAtStart(text: String) = edit {
    replace(0, length, text)
    selection = TextRange(0)
}
