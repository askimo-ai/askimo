/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.config.AppConfig
import io.askimo.core.config.FeatureFlags
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.SessionsRefreshEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingInProgressEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.core.rag.RagIndexer
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.util.TimeUtil.formatDisplay
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalBackgroundActive
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.transcriptTheme
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.themedRichTooltip
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.service.AvatarService
import io.askimo.ui.session.labelBadgeRow
import io.askimo.ui.session.sessionActionsMenu
import io.askimo.ui.session.sessionMemoryDialog
import io.askimo.ui.voice.VoicePlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.UUID.randomUUID
import kotlin.time.Clock
import kotlin.time.Instant

private val log = currentFileLogger()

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
    // Unpack state for internal use
    val messages = state.messages
    val hasMoreMessages = state.hasMoreMessages
    val isLoadingPrevious = state.isLoadingPrevious
    val prependGeneration = state.prependGeneration
    val isLoading = state.isLoading
    val isThinking = state.isThinking
    val thinkingElapsedSeconds = state.thinkingElapsedSeconds
    val spinnerFrame = state.spinnerFrame
    val errorMessage = state.errorMessage
    val isSearchMode = state.isSearchMode
    val searchQuery = state.searchQuery
    val searchResults = state.searchResults
    val currentSearchResultIndex = state.currentSearchResultIndex
    val isSearching = state.isSearching
    val selectedDirective = state.selectedDirective
    val activeResourceCollectionIds = state.activeResourceCollectionIds
    val enabledMcpServerIds = state.enabledMcpServerIds
    val sessionTitle = state.sessionTitle
    val project = state.project
    val activeTimeline = state.activeTimeline
    val completedTimelines = state.completedTimelines
    val bookmarkedMessageIds = state.bookmarkedMessageIds
    val pendingScrollToMessageId = state.pendingScrollToMessageId
    val pendingToolApproval = state.pendingToolApproval
    val memoryPressureLevel = state.memoryPressureLevel
    val memoryUtilization = state.memoryUtilization
    val memoryUsedTokens = state.memoryUsedTokens
    val memoryBudgetTokens = state.memoryBudgetTokens
    val isCompressing = state.isCompressing
    val isContextSizeLearned = state.isContextSizeLearned

    // Empty state: no messages yet and not in search mode — center the welcome
    // message together with the chat input field in the middle of the view.
    val isEmptyState = !isSearchMode && messages.isEmpty()

    // Internal state management for ChatView
    val scope = rememberCoroutineScope()
    val inputState = remember(sessionId) { TextFieldState() }
    var attachments by remember(sessionId) { mutableStateOf(emptyList<FileAttachmentDTO>()) }
    // Session-scoped on ChatViewModel (see ChatState.editingMessage) rather than local Compose
    // state — survives view navigation and is reliably reset by clearChat()/session switches,
    // instead of relying on sessionId change timing (which lags behind "New Chat").
    val editingMessage = state.editingMessage
    var editingAIMessage by remember(sessionId) { mutableStateOf<ChatMessageDTO?>(null) }

    // Whether the user is currently dragging files over the chat view
    var isDragging by remember { mutableStateOf(false) }

    // Labels assigned to this session — shown as badges in the header and reloaded whenever a
    // SessionsRefreshEvent fires (e.g. after toggling/managing labels via sessionActionsMenu).
    val labelRepository = remember { DatabaseManager.getInstance().getLabelRepository() }
    var sessionLabels by remember(sessionId) { mutableStateOf<List<Label>>(emptyList()) }
    LaunchedEffect(sessionId) {
        sessionLabels = if (sessionId != null) {
            withContext(Dispatchers.IO) { labelRepository.labelsForSession(sessionId) }
        } else {
            emptyList()
        }
    }
    LaunchedEffect(sessionId) {
        EventBus.internalEvents.filterIsInstance<SessionsRefreshEvent>().collect {
            if (sessionId != null) {
                sessionLabels = withContext(Dispatchers.IO) { labelRepository.labelsForSession(sessionId) }
            }
        }
    }

    // Stable holder for the "process dropped files" logic.
    // Updated via SideEffect so it always captures the latest attachments/sessionId/scope
    // without triggering recomposition itself, and without dropTarget needing to be recreated.
    val dropFilesHandler = remember {
        object {
            var handle: (List<File>) -> Unit = {}
        }
    }
    SideEffect {
        dropFilesHandler.handle = { files ->
            scope.launch {
                val maxFileSizeBytes = AppConfig.indexing.maxFileBytes
                val invalidFiles = files.filter { it.length() > maxFileSizeBytes }
                if (invalidFiles.isNotEmpty()) {
                    EventBus.post(
                        AppErrorEvent(
                            title = "File Too Large",
                            message = "File '${invalidFiles.first().name}' is too large (${formatFileSize(invalidFiles.first().length())}). Maximum allowed size is ${formatFileSize(maxFileSizeBytes)}.",
                        ),
                    )
                } else {
                    val newAttachments = files.map { file ->
                        FileAttachmentDTO(
                            id = randomUUID().toString(),
                            fileName = file.name,
                            mimeType = file.extension,
                            size = file.length(),
                            createdAt = Clock.System.now(),
                            content = null,
                            filePath = file.absolutePath,
                        )
                    }
                    attachments = attachments + newAttachments
                }
            }
        }
    }

    // Drop target for drag-and-drop file attachments.
    // Stable across recompositions — delegates file processing to dropFilesHandler
    val dropTarget = remember {
        object : DragAndDropTarget {
            override fun onStarted(event: DragAndDropEvent) {
                isDragging = event.dragData() is DragData.FilesList
            }

            override fun onExited(event: DragAndDropEvent) {
                isDragging = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                isDragging = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                isDragging = false
                val dragData = event.dragData()
                if (dragData is DragData.FilesList) {
                    val files = dragData.readFiles()
                        .mapNotNull { uri -> runCatching { File(java.net.URI(uri)) }.getOrNull() }
                        .filter { it.isFile }
                    if (files.isNotEmpty()) dropFilesHandler.handle(files)
                    return true
                }
                return false
            }
        }
    }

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

    // RAG indexing status state
    var ragIndexingStatus by remember { mutableStateOf<String?>(null) }
    var ragIndexingPercentage by remember { mutableStateOf<Int?>(null) }
    val projectIndexStateManager = remember { GlobalContext.get().get<ProjectIndexStateManager>() }
    val indexedPaths by projectIndexStateManager.indexedPaths.collectAsState()

    // Side panel state (RAG sources, MCP, etc.)
    var isSidePanelExpanded by remember { mutableStateOf(ApplicationPreferences.getProjectSidePanelExpanded()) }

    // Save panel state when it changes
    LaunchedEffect(isSidePanelExpanded) {
        ApplicationPreferences.setProjectSidePanelExpanded(isSidePanelExpanded)
    }

    // Check initial RAG status when project changes and subscribe to indexing events
    LaunchedEffect(project?.id) {
        if (project?.id != null && project.knowledgeSources.isNotEmpty()) {
            // Check if project is already indexed
            val ragIndexer = try {
                GlobalContext.get().get<RagIndexer>()
            } catch (e: Exception) {
                log.warn("RagIndexer not available: ${e.message ?: e.javaClass.simpleName}", e)
                null
            }

            if (ragIndexer != null) {
                val isIndexed = withContext(Dispatchers.IO) {
                    ragIndexer.isContainerIndexed(project.id, IndexingContainerType.PROJECT)
                }

                if (isIndexed) {
                    ragIndexingStatus = "completed"
                    ragIndexingPercentage = null
                    log.debug("Project ${project.id} is already indexed")
                }
            }

            EventBus.internalEvents.collect { event ->
                val eventContainerId = when (event) {
                    is IndexingQueuedEvent -> event.containerId.takeIf { event.containerType == IndexingContainerType.PROJECT }
                    is IndexingStartedEvent -> event.containerId.takeIf { event.containerType == IndexingContainerType.PROJECT }
                    is IndexingInProgressEvent -> event.containerId.takeIf { event.containerType == IndexingContainerType.PROJECT }
                    is IndexingCompletedEvent -> event.containerId.takeIf { event.containerType == IndexingContainerType.PROJECT }
                    is IndexingFailedEvent -> event.containerId.takeIf { event.containerType == IndexingContainerType.PROJECT }
                    else -> null
                }

                if (eventContainerId == project.id) {
                    when (event) {
                        is IndexingQueuedEvent -> {
                            ragIndexingStatus = "queued"
                            ragIndexingPercentage = null
                        }

                        is IndexingStartedEvent -> {
                            ragIndexingStatus = "started"
                            ragIndexingPercentage = null
                        }

                        is IndexingInProgressEvent -> {
                            ragIndexingStatus = "inprogress"
                            ragIndexingPercentage = if (event.totalFiles > 0) {
                                event.filesIndexed * 100 / event.totalFiles
                            } else {
                                0
                            }
                        }

                        is IndexingCompletedEvent -> {
                            ragIndexingStatus = "completed"
                            ragIndexingPercentage = null
                        }

                        is IndexingFailedEvent -> {
                            ragIndexingStatus = "failed"
                            ragIndexingPercentage = null
                        }
                    }
                }
            }
        } else {
            // Reset status when project changes or has no knowledge sources
            ragIndexingStatus = null
            ragIndexingPercentage = null
        }
    }

    // Keep project-index cache in sync with the currently open project.
    LaunchedEffect(project?.id, ragIndexingStatus) {
        val currentProjectId = project?.id
        projectIndexStateManager.activateProject(currentProjectId)

        // Refresh after completed runs; activateProject already covers initial load.
        if (currentProjectId != null && ragIndexingStatus == "completed") {
            projectIndexStateManager.refreshActiveProject()
        }
    }

    // Focus requester for search field
    val searchFocusRequester = remember { FocusRequester() }

    // Focus requester for input field
    val inputFocusRequester = remember { FocusRequester() }

    // Focus requester for the main ChatView container
    val chatViewFocusRequester = remember { FocusRequester() }

    // Focus requester for the scrollable message list — lets keyboard-only users jump focus
    // into the conversation (Cmd/Ctrl+Shift+J) instead of relying on mouse hover/scroll to
    // reach per-message action buttons (copy/play/edit/retry).
    val messageListFocusRequester = remember { FocusRequester() }

    // Resolved outside the onPreviewKeyEvent lambda below since stringResource() is
    // @Composable and that lambda runs outside of composition.
    val voiceErrorTitle = stringResource("chat.voice.error.title")
    val selectFileTitle = stringResource("chat.select.file")

    // Stable holder for the mic toggle — populated via SideEffect by chatInputField's
    // onVoiceToggleHandlerReady so the global AppShortcut.TOGGLE_VOICE_RECORDING handler below
    // can trigger it even when the input field itself isn't focused.
    val voiceToggleHandler = remember {
        object {
            var isEnabled: Boolean = false
            var toggle: () -> Unit = {}
        }
    }

    // Re-focus the main container when search mode is deactivated. The search field's own
    // focus-on-mount is handled by .focusRequesterAutoFocus(searchFocusRequester) where it's
    // declared (it's conditionally composed only while isSearchMode is true).
    LaunchedEffect(isSearchMode) {
        if (!isSearchMode) {
            chatViewFocusRequester.requestFocus()
        }
    }

    // Focus input field and position cursor at start when entering edit mode
    LaunchedEffect(editingMessage) {
        if (editingMessage != null) {
            inputFocusRequester.requestFocus()
        }
    }

    // Re-establish keyboard focus within ChatView's subtree whenever the active session
    // changes
    LaunchedEffect(sessionId) {
        chatViewFocusRequester.requestFocus()
    }

    // Also re-focus when "New Chat" empties the list — clearChat() doesn't change `sessionId`
    // (a real session isn't assigned until the first message is sent), so the effect above
    // won't refire, and whatever held focus in the old message list is now disposed.
    LaunchedEffect(isEmptyState) {
        if (isEmptyState) {
            chatViewFocusRequester.requestFocus()
        }
    }

    // Load avatar painters from AvatarService (cached — decoded once per app lifetime).
    // userAvatarPath is passed in from the caller which already has userProfile loaded,
    // so there is no async race on first run and it re-triggers naturally when the
    // user saves a new avatar (path string changes).
    val avatarService = remember { GlobalContext.get().get<AvatarService>() }
    // Seed with whatever's already cached (or the built-in fallback) so the avatar never
    // renders as an empty placeholder that pops in a frame later — see peekCachedAiAvatarPainter.
    var aiAvatarPainter by remember { mutableStateOf(avatarService.peekCachedAiAvatarPainter()) }
    var userAvatarPainter by remember { mutableStateOf<BitmapPainter?>(null) }

    LaunchedEffect(Unit) {
        val resolved = withContext(Dispatchers.IO) { avatarService.getAiAvatarPainter() }
        if (resolved != null) aiAvatarPainter = resolved
    }

    LaunchedEffect(userAvatarPath) {
        userAvatarPainter = withContext(Dispatchers.IO) {
            avatarService.getUserAvatarPainter(userAvatarPath, serverBaseUrl)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> event.dragData() is DragData.FilesList },
                target = dropTarget,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (LocalBackgroundActive.current) {
                        Color.Transparent
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                )
                .focusRequester(chatViewFocusRequester)
                .focusable()
                .onPreviewKeyEvent { keyEvent ->
                    val shortcut = KeyMapManager.handleKeyEvent(keyEvent)

                    when {
                        shortcut == AppShortcut.SEARCH_IN_CHAT -> {
                            if (!isSearchMode) {
                                actions.searchMessages("")
                                true
                            } else {
                                false
                            }
                        }

                        shortcut == AppShortcut.CLOSE_SEARCH -> {
                            if (isSearchMode) {
                                actions.clearSearch()
                                true
                            } else {
                                false
                            }
                        }

                        shortcut == AppShortcut.NEXT_SEARCH_RESULT -> {
                            if (isSearchMode && searchResults.isNotEmpty()) {
                                actions.nextSearchResult()
                                true
                            } else {
                                false
                            }
                        }

                        shortcut == AppShortcut.PREVIOUS_SEARCH_RESULT -> {
                            if (isSearchMode && searchResults.isNotEmpty()) {
                                actions.previousSearchResult()
                                true
                            } else {
                                false
                            }
                        }

                        shortcut == AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK -> {
                            val lastAiMessage = messages.lastOrNull { !it.isUser }
                            val id = lastAiMessage?.id
                            if (id != null && lastAiMessage.content.isNotBlank()) {
                                VoicePlaybackController.toggle(id, lastAiMessage.content, scope) { errorMessage ->
                                    EventBus.post(
                                        AppErrorEvent(
                                            title = voiceErrorTitle,
                                            message = errorMessage,
                                        ),
                                    )
                                }
                                true
                            } else {
                                false
                            }
                        }

                        shortcut == AppShortcut.FOCUS_MESSAGE_LIST -> {
                            messageListFocusRequester.requestFocus()
                            true
                        }

                        shortcut == AppShortcut.ATTACH_FILE -> {
                            if (!isLoading) {
                                scope.launch {
                                    val paths = FileDialogUtils.pickFilePaths(selectFileTitle)
                                    if (paths.isNotEmpty()) {
                                        dropFilesHandler.handle(paths.map { File(it) })
                                    }
                                }
                                true
                            } else {
                                false
                            }
                        }

                        shortcut == AppShortcut.TOGGLE_VOICE_RECORDING -> {
                            if (!isLoading && voiceToggleHandler.isEnabled) {
                                voiceToggleHandler.toggle()
                                true
                            } else {
                                false
                            }
                        }

                        else -> false
                    }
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
                if (provider != null && model != null && !isEmptyState) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.large, vertical = Spacing.small),
                        colors = AppColors.sidebarCardColors(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                // Breadcrumb navigation for project
                                if (project != null) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        // Clickable project name as breadcrumb
                                        themedTooltip(
                                            text = buildString {
                                                append(project.name)
                                                project.description?.takeIf { it.isNotBlank() }?.let {
                                                    append("\n").append(it)
                                                }
                                                if (project.knowledgeSources.isNotEmpty()) {
                                                    append("\n").append(project.knowledgeSources.joinToString("\n") { "• ${it.resourceIdentifier}" })
                                                }
                                                append("\nCreated: ${formatDisplay(project.createdAt)}")
                                                append("\nUpdated: ${formatDisplay(project.updatedAt)}")
                                            },
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    onNavigateToProject?.invoke(project.id)
                                                },
                                                colors = ButtonDefaults.textButtonColors(
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                ),
                                                shape = RoundedCornerShape(4.dp),
                                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                            ) {
                                                @Suppress("ButtonLabelTypography") // The breadcrumb shows a compact three-letter project badge.
                                                Text(
                                                    text = project.name.take(3).uppercase(),
                                                    style = AppTextStyles.fieldLabel,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }

                                        // Chevron separator
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }

                                // RAG indexing status indicator
                                if (project != null && project.knowledgeSources.isNotEmpty()) {
                                    val statusText = when (ragIndexingStatus) {
                                        "started" -> "RAG (Started)"
                                        "inprogress" -> ragIndexingPercentage?.let { "RAG (In Progress - $it%)" } ?: "RAG (In Progress)"
                                        "completed" -> "RAG"
                                        "failed" -> "RAG (Failed)"
                                        else -> null
                                    }

                                    val statusColor = when (ragIndexingStatus) {
                                        "failed" -> MaterialTheme.colorScheme.error
                                        "completed" -> MaterialTheme.colorScheme.onSurface
                                        "inprogress" -> MaterialTheme.colorScheme.tertiary
                                        "started" -> MaterialTheme.colorScheme.onSurfaceVariant
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }

                                    if (statusText != null) {
                                        themedTooltip(text = statusText) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AutoAwesome,
                                                    contentDescription = "RAG Status",
                                                    tint = statusColor,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                if (ragIndexingStatus == "inprogress") {
                                                    AppComponents.loadingSpinner(size = 14.dp, color = statusColor)
                                                }
                                            }
                                        }
                                    }
                                }

                                // Session title
                                themedTooltip(
                                    text = sessionTitle,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(end = Spacing.small),
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = sessionTitle,
                                            style = AppTextStyles.viewTitle,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                // Label badges — same tinted-pill styling as the sidebar session row.
                                if (sessionLabels.isNotEmpty()) {
                                    labelBadgeRow(labels = sessionLabels)
                                }
                            }

                            // Right side: session actions
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Bookmark popover — always visible
                                var isBookmarksPopoverVisible by remember { mutableStateOf(false) }
                                val pinnedMessages = messages.filter {
                                    it.id != null && it.id in bookmarkedMessageIds
                                }
                                // Auto-close popover when the last pinned message is removed
                                LaunchedEffect(pinnedMessages.isEmpty()) {
                                    if (pinnedMessages.isEmpty()) {
                                        isBookmarksPopoverVisible = false
                                    }
                                }
                                Box {
                                    themedTooltip(
                                        text = if (pinnedMessages.isNotEmpty()) {
                                            "${stringResource("chat.bookmarks.button.tooltip")} (${pinnedMessages.size})"
                                        } else {
                                            stringResource("chat.bookmarks.button.tooltip")
                                        },
                                    ) {
                                        IconButton(
                                            onClick = { isBookmarksPopoverVisible = true },
                                            modifier = Modifier
                                                .size(36.dp)
                                                .pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(
                                                imageVector = if (pinnedMessages.isNotEmpty()) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                                contentDescription = stringResource("chat.bookmarks.button.tooltip"),
                                                modifier = Modifier.size(20.dp),
                                                tint = if (pinnedMessages.isNotEmpty()) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        }
                                    }

                                    AppComponents.dropdownMenu(
                                        expanded = isBookmarksPopoverVisible,
                                        onDismissRequest = { isBookmarksPopoverVisible = false },
                                        modifier = Modifier.widthIn(min = 480.dp),
                                    ) {
                                        if (pinnedMessages.isEmpty()) {
                                            // Empty state
                                            DropdownMenuItem(
                                                text = {
                                                    Column(
                                                        modifier = Modifier
                                                            .widthIn(min = 220.dp, max = 320.dp)
                                                            .padding(vertical = Spacing.small),
                                                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                                                    ) {
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.BookmarkBorder,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(16.dp),
                                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            )
                                                            Text(
                                                                text = stringResource("chat.bookmarks.popover.empty.title"),
                                                                color = MaterialTheme.colorScheme.onSurface,
                                                            )
                                                        }
                                                        Text(
                                                            text = stringResource("chat.bookmarks.popover.empty.hint"),
                                                            style = AppTextStyles.hint,
                                                        )
                                                    }
                                                },
                                                onClick = {},
                                                enabled = false,
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                                    horizontal = Spacing.large,
                                                    vertical = Spacing.medium,
                                                ),
                                            )
                                        } else {
                                            Text(
                                                text = "${stringResource("chat.bookmarks.popover.title")} (${pinnedMessages.size})",
                                                style = AppTextStyles.fieldLabel,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
                                            )
                                            HorizontalDivider()
                                            pinnedMessages.forEachIndexed { index, msg ->
                                                if (index > 0) HorizontalDivider()
                                                themedRichTooltip(
                                                    placement = TooltipPlacement.LEFT,
                                                    tooltipContent = {
                                                        Text(
                                                            text = msg.content.take(200).let {
                                                                if (msg.content.length > 200) "$it…" else it
                                                            },
                                                            style = AppTextStyles.caption,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 6,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier
                                                                .widthIn(max = 280.dp)
                                                                .padding(horizontal = Spacing.small, vertical = Spacing.small),
                                                        )
                                                    },
                                                ) {
                                                    DropdownMenuItem(
                                                        text = {
                                                            Row(
                                                                modifier = Modifier
                                                                    .widthIn(min = 400.dp, max = 560.dp)
                                                                    .padding(vertical = Spacing.small),
                                                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                                                verticalAlignment = Alignment.Top,
                                                            ) {
                                                                // Bookmark icon — top-aligned, clicking removes pin
                                                                val bookmarkIconHoverSource = remember { MutableInteractionSource() }
                                                                val isBookmarkIconHovered by bookmarkIconHoverSource.collectIsHoveredAsState()
                                                                Box(
                                                                    modifier = Modifier
                                                                        .padding(top = Spacing.extraSmall)
                                                                        .size(24.dp)
                                                                        .hoverable(bookmarkIconHoverSource)
                                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                                        .clickable(
                                                                            interactionSource = remember { MutableInteractionSource() },
                                                                            indication = null,
                                                                        ) {
                                                                            val id = msg.id
                                                                            if (id != null) {
                                                                                actions.toggleBookmark(id)
                                                                            }
                                                                        },
                                                                    contentAlignment = Alignment.Center,
                                                                ) {
                                                                    Icon(
                                                                        imageVector = if (isBookmarkIconHovered) {
                                                                            Icons.Default.BookmarkBorder
                                                                        } else {
                                                                            Icons.Default.Bookmark
                                                                        },
                                                                        contentDescription = stringResource("message.bookmark.remove"),
                                                                        modifier = Modifier.size(16.dp),
                                                                        tint = MaterialTheme.colorScheme.primary,
                                                                    )
                                                                }
                                                                // Message preview + timestamp
                                                                Column(
                                                                    modifier = Modifier
                                                                        .weight(1f),
                                                                    verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                                                ) {
                                                                    Text(
                                                                        text = msg.content.take(120),
                                                                        color = MaterialTheme.colorScheme.onSurface,
                                                                        maxLines = 3,
                                                                        overflow = TextOverflow.Ellipsis,
                                                                        modifier = Modifier.fillMaxWidth(),
                                                                    )
                                                                    msg.timestamp?.let { ts ->
                                                                        Text(
                                                                            text = formatDisplay(ts),
                                                                            style = AppTextStyles.hint,
                                                                            color = AppColors.secondaryIconColor(),
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        },
                                                        onClick = {
                                                            val id = msg.id
                                                            val ts = msg.timestamp
                                                            if (id != null && ts != null) {
                                                                onJumpToMessage(id, ts)
                                                            }
                                                            isBookmarksPopoverVisible = false
                                                        },
                                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                                            horizontal = Spacing.large,
                                                            vertical = Spacing.medium,
                                                        ),
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
                                                    )
                                                } // end themedRichTooltip
                                            }
                                        }
                                    }
                                }

                                if (sessionId != null && messages.isNotEmpty()) {
                                    sessionActionsMenu(
                                        sessionId = sessionId,
                                        onRenameSession = onRenameSession,
                                        onExportSession = onExportSession,
                                        onDeleteSession = onDeleteSession,
                                        onStarSession = onStarSession,
                                        onMoveSessionToNewProject = onMoveSessionToNewProject,
                                        onShowSessionSummary = { sid ->
                                            sessionMemorySessionId = sid
                                            isSessionMemoryDialogVisible = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Search bar - fixed at top, always visible when search mode is active
                if (isSearchMode) {
                    HorizontalDivider()

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.large, vertical = Spacing.small),
                        colors = AppColors.cardColors(AppColors.Elevation.ACCENT),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Spacing.medium),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            // Search icon
                            Icon(
                                Icons.Default.Search,
                                contentDescription = "Search",
                                tint = AppColors.contentColorFor(AppColors.Elevation.ACCENT),
                            )

                            // Search input field
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = actions::searchMessages,
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequesterAutoFocus(searchFocusRequester),
                                placeholder = { Text(stringResource("chat.search.placeholder")) },
                                singleLine = true,
                                colors = AppColors.outlinedTextFieldColors(),
                            )

                            // Result count
                            if (!isSearching && searchQuery.isNotEmpty()) {
                                Text(
                                    text = if (searchResults.isEmpty()) {
                                        stringResource("chat.search.no.results")
                                    } else {
                                        "${currentSearchResultIndex + 1}/${searchResults.size}"
                                    },
                                    style = AppTextStyles.caption,
                                    color = AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT),
                                    modifier = Modifier.padding(horizontal = Spacing.small),
                                )
                            }

                            // Navigation buttons (Previous)
                            IconButton(
                                onClick = actions::previousSearchResult,
                                enabled = searchResults.isNotEmpty(),
                                modifier = Modifier
                                    .size(36.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowUp,
                                    contentDescription = "Previous result (${AppShortcut.PREVIOUS_SEARCH_RESULT.getDisplayString()})",
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            // Navigation buttons (Next)
                            IconButton(
                                onClick = actions::nextSearchResult,
                                enabled = searchResults.isNotEmpty(),
                                modifier = Modifier
                                    .size(36.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Next result (${AppShortcut.NEXT_SEARCH_RESULT.getDisplayString()})",
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            // Close button
                            IconButton(
                                onClick = actions::clearSearch,
                                modifier = Modifier
                                    .size(36.dp)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Close search",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                // Download attachment handler
                val saveDialogTitle = stringResource("attachment.save.file")
                val downloadAttachment: (FileAttachmentDTO) -> Unit = { attachment ->
                    scope.launch {
                        val nameWithoutExt = attachment.fileName.substringBeforeLast('.', attachment.fileName)
                        val ext = attachment.fileName.substringAfterLast('.', "")
                        val targetFile = FileDialogUtils.pickSavePath(
                            suggestedName = nameWithoutExt,
                            extension = ext,
                            title = saveDialogTitle,
                        )
                        if (targetFile != null) {
                            val resolvedPath = attachment.filePath?.takeIf { it.isNotBlank() }
                                ?: attachment.storagePath?.takeIf { it.isNotBlank() }
                            resolvedPath?.let { filePath ->
                                val sourceFile = File(filePath)
                                if (sourceFile.exists()) {
                                    try {
                                        sourceFile.copyTo(targetFile, overwrite = true)
                                        log.debug("Downloaded attachment: ${attachment.fileName} to ${targetFile.absolutePath}")
                                    } catch (e: Exception) {
                                        log.error("Error copying attachment file: ${e.message ?: e.javaClass.simpleName}", e)
                                    }
                                } else {
                                    log.error("Source file not found: $filePath")
                                }
                            } ?: log.error("Attachment file path is null: ${attachment.fileName}")
                        }
                    }
                }

                var isWarningBannerDismissed by remember(sessionId) { mutableStateOf(false) }

                val memoryBanners: @Composable () -> Unit = {
                    if (memoryPressureLevel == MemoryPressureLevel.WARNING && !isWarningBannerDismissed) {
                        memoryPressureBanner(
                            message = stringResource("memory.pressure.warning.message"),
                            isCritical = false,
                            isCompressing = isCompressing,
                            onDismiss = { isWarningBannerDismissed = true },
                            onCompress = { actions.compressMemory() },
                        )
                    }
                    if (memoryPressureLevel == MemoryPressureLevel.CRITICAL) {
                        memoryPressureBanner(
                            message = stringResource("memory.pressure.critical.message"),
                            isCritical = true,
                            isCompressing = isCompressing,
                            onDismiss = null,
                            onCompress = { actions.compressMemory() },
                        )
                    }
                }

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
                    chatInputField(
                        inputState = inputState,
                        attachments = attachments,
                        onAttachmentsChange = { attachments = it },
                        onSendMessage = { mode ->
                            if (inputState.text.isNotBlank() && !isLoading && !isThinking) {
                                actions.sendOrEditMessage(
                                    mode,
                                    inputState.text.toString(),
                                    attachments,
                                    editingMessage,
                                    enabledMcpServerIds,
                                )
                                inputState.clearText()
                                attachments = emptyList()
                                actions.cancelEditingMessage()
                            }
                        },
                        isLoading = isLoading,
                        isThinking = isThinking,
                        onStopResponse = { actions.cancelResponse() },
                        errorMessage = errorMessage,
                        editingMessage = editingMessage,
                        onCancelEdit = {
                            actions.cancelEditingMessage()
                            inputState.clearText()
                            attachments = emptyList()
                        },
                        sessionId = sessionId,
                        enabledServerIds = enabledMcpServerIds,
                        onEnabledServerIdsChange = { actions.setEnabledMcpServers(it) },
                        onNavigateToMcpSettings = onNavigateToMcpSettings,
                        // Directives chip — selection controlled here; CRUD managed inside chatInputField
                        selectedDirective = selectedDirective,
                        onToggleDirective = { id -> actions.setDirective(id) },
                        isProjectSession = project != null,
                        onWebSearchInRagChange = { enabled -> actions.setWebSearchInRag(enabled) },
                        // Resource Collections chip — persistent chip selection (see ChatState.activeResourceCollectionIds)
                        activeResourceCollectionIds = activeResourceCollectionIds,
                        onActiveResourceCollectionsChange = { ids -> actions.setActiveResourceCollections(ids) },
                        onNavigateToResourceCollections = onNavigateToResourceCollections,
                        memoryPressureLevel = memoryPressureLevel,
                        memoryUtilization = memoryUtilization,
                        memoryUsedTokens = memoryUsedTokens,
                        memoryBudgetTokens = memoryBudgetTokens,
                        isCompressing = isCompressing,
                        isContextSizeLearned = isContextSizeLearned,
                        onCompressMemory = { actions.compressMemory() },
                        onVoiceToggleHandlerReady = { enabled, toggle ->
                            voiceToggleHandler.isEnabled = enabled
                            voiceToggleHandler.toggle = toggle
                        },
                        modifier = fieldModifier,
                    )
                }

                // ── Auto-scroll logic ────────────────────────────────────────────
                val currentUserMessageCount = messages.count { it.isUser }
                var lastUserMessageCount by remember { mutableStateOf(0) }
                var hasUserScrolledUp by remember { mutableStateOf(false) }
                var lastSeenPrependGeneration by remember { mutableStateOf(prependGeneration) }
                var savedScrollValue by remember { mutableStateOf(-1) }
                var savedScrollMax by remember { mutableStateOf(-1) }

                if (prependGeneration != lastSeenPrependGeneration) {
                    savedScrollValue = messagesScrollState.value
                    savedScrollMax = messagesScrollState.maxValue
                    lastSeenPrependGeneration = prependGeneration
                }

                LaunchedEffect(currentUserMessageCount) {
                    if (currentUserMessageCount > lastUserMessageCount) {
                        lastUserMessageCount = currentUserMessageCount
                        hasUserScrolledUp = false
                        messagesScrollState.scrollTo(messagesScrollState.maxValue)
                    }
                }

                // Only update userScrolledUp when the user is physically dragging/scrolling,
                // not when maxValue grows underneath a stationary scroll position.
                LaunchedEffect(messagesScrollState.value) {
                    if (messagesScrollState.isScrollInProgress) {
                        val distanceFromBottom = messagesScrollState.maxValue - messagesScrollState.value
                        hasUserScrolledUp = distanceFromBottom > 100
                    }
                    if (messagesScrollState.value < 100 && hasMoreMessages && !isLoadingPrevious) {
                        actions.loadPrevious()
                    }
                }

                LaunchedEffect(messagesScrollState.maxValue) {
                    val sv = savedScrollValue
                    val sm = savedScrollMax
                    if (sv >= 0 && sm >= 0 && messagesScrollState.maxValue > sm) {
                        val addedHeight = messagesScrollState.maxValue - sm
                        messagesScrollState.scrollTo((sv + addedHeight).coerceIn(0, messagesScrollState.maxValue))
                        savedScrollValue = -1
                        savedScrollMax = -1
                    } else if (!hasUserScrolledUp && sv < 0) {
                        messagesScrollState.scrollTo(messagesScrollState.maxValue)
                    }
                }

                LaunchedEffect(currentSearchResultIndex, searchQuery) {
                    if (searchQuery.isNotBlank() && messages.isNotEmpty()) {
                        val estimatedItemHeight = 150f
                        val targetPosition = (
                            currentSearchResultIndex * estimatedItemHeight *
                                messagesScrollState.maxValue / (messages.size * estimatedItemHeight)
                            ).toInt()
                        messagesScrollState.animateScrollTo(targetPosition)
                    }
                }

                // Scroll to a bookmarked or jump-target message after jumpToMessage loads context
                LaunchedEffect(pendingScrollToMessageId) {
                    val targetId = pendingScrollToMessageId
                    if (targetId != null) {
                        if (messages.isNotEmpty() && messagesScrollState.maxValue > 0) {
                            val targetIndex = messages.indexOfFirst { it.id == targetId }
                            if (targetIndex >= 0) {
                                val estimatedPosition = (
                                    targetIndex.toFloat() / messages.size *
                                        messagesScrollState.maxValue
                                    ).toInt().coerceIn(0, messagesScrollState.maxValue)
                                messagesScrollState.animateScrollTo(estimatedPosition)
                            }
                        }
                        actions.clearPendingScroll()
                    }
                }

                // ── Messages area ────────────────────────────────────────────────
                // The outer Box is the scroll container — the full chat area scrolls,
                // not just the inner column. This means scroll works regardless of
                // where the mouse is within the chat panel.
                var viewportBounds by remember { mutableStateOf<Rect?>(null) }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (isEmptyState) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusRequester(messageListFocusRequester)
                                .focusable(),
                            contentAlignment = Alignment.Center,
                        ) {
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
                                chatWelcomeLinks(
                                    onNavigateToPlans = onNavigateToPlans,
                                    onNavigateToAgents = onNavigateToAgents,
                                    onNavigateToDiscover = onNavigateToDiscover,
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = Spacing.large, vertical = Spacing.small)
                                .padding(end = Spacing.small) // room for scrollbar
                                .verticalScroll(messagesScrollState)
                                .focusRequester(messageListFocusRequester)
                                .focusable()
                                .onGloballyPositioned { coords ->
                                    if (coords.isAttached) viewportBounds = coords.boundsInWindow()
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // Constrain content width while allowing scroll to fill the whole area
                            Box(modifier = Modifier.widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH).fillMaxWidth()) {
                                when {
                                    isSearchMode && searchResults.isEmpty() && !isSearching -> {
                                        Text(
                                            stringResource("chat.search.not.found", searchQuery),
                                            style = AppTextStyles.body,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.align(Alignment.Center).padding(top = Spacing.extraLarge),
                                        )
                                    }

                                    isSearchMode -> {
                                        transcriptTheme {
                                            chatMessageList(
                                                messages = searchResults,
                                                isThinking = false,
                                                thinkingElapsedSeconds = 0,
                                                spinnerFrame = spinnerFrame.toString(),
                                                isLoadingPrevious = false,
                                                searchQuery = searchQuery,
                                                currentSearchResultIndex = currentSearchResultIndex,
                                                onMessageClick = onJumpToMessage,
                                                onEditMessage = { message ->
                                                    if (message.isUser) {
                                                        actions.startEditingMessage(message)
                                                        inputState.setTextAndPlaceCursorAtStart(message.content)
                                                        attachments = message.attachments
                                                    } else {
                                                        editingAIMessage = message
                                                    }
                                                },
                                                onDownloadAttachment = downloadAttachment,
                                                userAvatarPainter = userAvatarPainter,
                                                aiAvatarPainter = aiAvatarPainter,
                                                onRetryMessage = { messageId -> actions.retryMessage(messageId, enabledMcpServerIds) },
                                                viewportTopY = viewportBounds?.top,
                                                projectId = project?.id,
                                                onForkFromMessage = { messageId -> actions.forkFromMessage(messageId) },
                                            )
                                        }
                                    }

                                    else -> {
                                        transcriptTheme {
                                            chatMessageList(
                                                messages = messages,
                                                isThinking = isThinking,
                                                thinkingElapsedSeconds = thinkingElapsedSeconds,
                                                spinnerFrame = spinnerFrame.toString(),
                                                isLoadingPrevious = isLoadingPrevious,
                                                onEditMessage = { message ->
                                                    if (message.isUser) {
                                                        actions.startEditingMessage(message)
                                                        inputState.setTextAndPlaceCursorAtStart(message.content)
                                                        attachments = message.attachments
                                                    } else {
                                                        editingAIMessage = message
                                                    }
                                                },
                                                onDownloadAttachment = downloadAttachment,
                                                userAvatarPainter = userAvatarPainter,
                                                aiAvatarPainter = aiAvatarPainter,
                                                onRetryMessage = { messageId -> actions.retryMessage(messageId, enabledMcpServerIds) },
                                                viewportTopY = viewportBounds?.top,
                                                projectId = project?.id,
                                                activeTimeline = activeTimeline,
                                                completedGroupsByMessageId = completedTimelines,
                                                bookmarkedMessageIds = bookmarkedMessageIds,
                                                onToggleBookmark = { messageId -> actions.toggleBookmark(messageId) },
                                                onForkFromMessage = { messageId -> actions.forkFromMessage(messageId) },
                                                onDeleteMessage = { messageId -> actions.deleteMessage(messageId) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Scrollbar — belongs to ChatView, spans the full messages area
                        VerticalScrollbar(
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                            adapter = rememberScrollbarAdapter(messagesScrollState),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }
                }

                // Tool approval banner — inline between messages and input field

                if (pendingToolApproval != null) {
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
                                Text(
                                    text = stringResource("chat.tool.approval.prompt", pendingToolApproval.toolName),
                                    style = AppTextStyles.caption,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                    secondaryButton(onClick = pendingToolApproval.deny) {
                                        Text(stringResource("chat.tool.approval.deny"))
                                    }
                                    primaryButton(onClick = pendingToolApproval.approve) {
                                        Text(stringResource("chat.tool.approval.approve"))
                                    }
                                }
                            }
                        }
                    }
                }

                // Input area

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
                    } // end centered Box
                }
            } // End of main chat Column

            // Project Side Panel (right side) — only shown when session belongs to a project
            if (project != null) {
                projectSidePanelSlot(
                    project,
                    ragIndexingStatus,
                    ragIndexingPercentage,
                    indexedPaths,
                    isSidePanelExpanded,
                    { isSidePanelExpanded = it },
                    { filePaths ->
                        val newAttachments = filePaths.map { path ->
                            val file = File(path)
                            FileAttachmentDTO(
                                id = randomUUID().toString(),
                                fileName = file.name,
                                mimeType = file.extension,
                                size = file.length(),
                                createdAt = Clock.System.now(),
                                content = null,
                                filePath = file.absolutePath,
                            )
                        }
                        val existingPaths = attachments.mapNotNull { it.filePath }.toSet()
                        val toAdd = newAttachments.filter { it.filePath !in existingPaths }
                        if (toAdd.isNotEmpty()) attachments = attachments + toAdd
                    },
                )
            }
        } // End of Row

        // Drag-and-drop overlay — shown while files are being dragged over the chat area
        if (isDragging) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppColors.scrimColor(alpha = 0.32f)),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    tonalElevation = 8.dp,
                    shadowElevation = 8.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = Spacing.extraLarge * 2, vertical = Spacing.extraLarge + Spacing.medium),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.large),
                    ) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(52.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = stringResource("chat.drop.files"),
                            style = AppTextStyles.sectionTitle,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    } // End of outer drag Box

    // AI Message Edit Dialog
    editingAIMessage?.let { message ->
        aiMessageEditDialog(
            message = message,
            onDismiss = { editingAIMessage = null },
            onSave = { newContent ->
                message.id?.let { messageId ->
                    actions.updateAIMessage(messageId, newContent)
                }
            },
        )
    }

    // Session memory dialog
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
