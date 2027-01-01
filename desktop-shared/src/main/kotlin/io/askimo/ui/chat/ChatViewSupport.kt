/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.painter.BitmapPainter
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.SessionsRefreshEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingInProgressEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.rag.RagIndexer
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.service.AvatarService
import io.askimo.ui.voice.VoicePlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.UUID.randomUUID
import kotlin.time.Clock

private val log = currentFileLogger()

/** What the chat view can do in answer to a keyboard shortcut, read when the key is pressed. */
internal class ChatShortcutActions(
    val isSearchMode: Boolean,
    val hasSearchResults: Boolean,
    val isLoading: Boolean,
    val isVoiceEnabled: Boolean,
    val openSearch: () -> Unit,
    val closeSearch: () -> Unit,
    val nextSearchResult: () -> Unit,
    val previousSearchResult: () -> Unit,
    val toggleLastResponsePlayback: () -> Boolean,
    val focusMessageList: () -> Unit,
    val attachFile: () -> Unit,
    val toggleVoice: () -> Unit,
)

/** Runs the action of [shortcut] and returns whether the key event was consumed. */
internal fun handleChatShortcut(shortcut: AppShortcut?, actions: ChatShortcutActions): Boolean {
    val canNavigateResults = actions.isSearchMode && actions.hasSearchResults
    val action: (() -> Unit)? = when {
        shortcut == AppShortcut.SEARCH_IN_CHAT -> actions.openSearch.takeUnless { actions.isSearchMode }

        shortcut == AppShortcut.CLOSE_SEARCH -> actions.closeSearch.takeIf { actions.isSearchMode }

        shortcut == AppShortcut.NEXT_SEARCH_RESULT -> actions.nextSearchResult.takeIf { canNavigateResults }

        shortcut == AppShortcut.PREVIOUS_SEARCH_RESULT -> actions.previousSearchResult.takeIf { canNavigateResults }

        shortcut == AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK -> return actions.toggleLastResponsePlayback()

        shortcut == AppShortcut.FOCUS_MESSAGE_LIST -> actions.focusMessageList

        shortcut == AppShortcut.ATTACH_FILE -> actions.attachFile.takeUnless { actions.isLoading }

        shortcut == AppShortcut.TOGGLE_VOICE_RECORDING ->
            actions.toggleVoice.takeIf { !actions.isLoading && actions.isVoiceEnabled }

        else -> null
    }
    action?.invoke()
    return action != null
}

/** Plays or stops the last AI answer; returns false when there is no answer to play. */
internal fun toggleLastResponsePlayback(messages: List<ChatMessageDTO>, scope: CoroutineScope, errorTitle: String): Boolean {
    val lastAiMessage = messages.lastOrNull { !it.isUser }
    val id = lastAiMessage?.id
    if (id == null || lastAiMessage.content.isBlank()) return false
    VoicePlaybackController.toggle(id, lastAiMessage.content, scope) { errorMessage ->
        EventBus.post(AppErrorEvent(title = errorTitle, message = errorMessage))
    }
    return true
}

/**
 * The RAG indexing state of the open project. [status] is one of `queued`, `started`, `inprogress`,
 * `completed` or `failed`, or null when unknown; [percentage] is only set while in progress.
 */
internal data class RagIndexingState(val status: String?, val percentage: Int? = null) {
    companion object {
        val UNKNOWN = RagIndexingState(null)
        val COMPLETED = RagIndexingState("completed")
    }
}

/** The new state for [projectId] after [event], or null when the event is about something else. */
internal fun ragIndexingUpdate(event: Event, projectId: String): RagIndexingState? {
    val (containerId, containerType, update) = when (event) {
        is IndexingQueuedEvent -> Triple(event.containerId, event.containerType, RagIndexingState("queued"))

        is IndexingStartedEvent -> Triple(event.containerId, event.containerType, RagIndexingState("started"))

        is IndexingInProgressEvent -> Triple(
            event.containerId,
            event.containerType,
            RagIndexingState("inprogress", if (event.totalFiles > 0) event.filesIndexed * 100 / event.totalFiles else 0),
        )

        is IndexingCompletedEvent -> Triple(event.containerId, event.containerType, RagIndexingState.COMPLETED)

        is IndexingFailedEvent -> Triple(event.containerId, event.containerType, RagIndexingState("failed"))

        else -> return null
    }
    return update.takeIf { containerType == IndexingContainerType.PROJECT && containerId == projectId }
}

/** The tooltip of the RAG indicator, or null when the indicator is hidden. */
internal fun ragStatusText(state: RagIndexingState): String? = when (state.status) {
    "started" -> "RAG (Started)"
    "inprogress" -> state.percentage?.let { "RAG (In Progress - $it%)" } ?: "RAG (In Progress)"
    "completed" -> "RAG"
    "failed" -> "RAG (Failed)"
    else -> null
}

/**
 * Follows the indexing of [project]: starts as `completed` when it is already indexed, then
 * updates from the indexing events. Resets when the project has no knowledge sources.
 */
@Composable
internal fun rememberProjectRagState(project: Project?): RagIndexingState {
    var state by remember { mutableStateOf(RagIndexingState.UNKNOWN) }
    LaunchedEffect(project?.id) {
        if (project != null && project.knowledgeSources.isNotEmpty()) {
            followProjectIndexing(project.id) { state = it }
        } else {
            state = RagIndexingState.UNKNOWN
        }
    }
    return state
}

private suspend fun followProjectIndexing(projectId: String, onUpdate: (RagIndexingState) -> Unit) {
    if (isProjectIndexed(projectId)) {
        onUpdate(RagIndexingState.COMPLETED)
        log.debug("Project $projectId is already indexed")
    }
    EventBus.internalEvents.collect { event ->
        ragIndexingUpdate(event, projectId)?.let(onUpdate)
    }
}

private suspend fun isProjectIndexed(projectId: String): Boolean {
    val ragIndexer = try {
        GlobalContext.get().get<RagIndexer>()
    } catch (e: Exception) {
        log.warn("RagIndexer not available: ${e.message ?: e.javaClass.simpleName}", e)
        return false
    }
    return withContext(Dispatchers.IO) { ragIndexer.isContainerIndexed(projectId, IndexingContainerType.PROJECT) }
}

/** The labels of [sessionId], reloaded on every [SessionsRefreshEvent]. */
@Composable
internal fun rememberSessionLabels(sessionId: String?): List<Label> {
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
    return sessionLabels
}

internal data class ChatAvatarPainters(val user: BitmapPainter?, val ai: BitmapPainter?)

/**
 * The avatars from [AvatarService]. The AI avatar starts from whatever is cached (or the built-in
 * fallback) so it never pops in a frame later; the user avatar reloads when [userAvatarPath] changes.
 */
@Composable
internal fun rememberAvatarPainters(userAvatarPath: String?, serverBaseUrl: String?): ChatAvatarPainters {
    val avatarService = remember { GlobalContext.get().get<AvatarService>() }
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
    return ChatAvatarPainters(user = userAvatarPainter, ai = aiAvatarPainter)
}

internal fun File.toAttachment(): FileAttachmentDTO = FileAttachmentDTO(
    id = randomUUID().toString(),
    fileName = name,
    mimeType = extension,
    size = length(),
    createdAt = Clock.System.now(),
    content = null,
    filePath = absolutePath,
)

/** The error to show when one of [files] is larger than [maxFileSizeBytes], or null when all fit. */
internal fun oversizedFileError(files: List<File>, maxFileSizeBytes: Long): AppErrorEvent? {
    val tooLarge = files.firstOrNull { it.length() > maxFileSizeBytes } ?: return null
    return AppErrorEvent(
        title = "File Too Large",
        message = "File '${tooLarge.name}' is too large (${formatFileSize(tooLarge.length())}). Maximum allowed size is ${formatFileSize(maxFileSizeBytes)}.",
    )
}

/** [attachments] plus the files at [paths] that aren't attached yet. */
internal fun withNewFileAttachments(attachments: List<FileAttachmentDTO>, paths: List<String>): List<FileAttachmentDTO> {
    val existingPaths = attachments.mapNotNull { it.filePath }.toSet()
    val toAdd = paths.map { File(it).toAttachment() }.filter { it.filePath !in existingPaths }
    return if (toAdd.isEmpty()) attachments else attachments + toAdd
}

/** Drag-and-drop of files onto the chat view. */
internal class FileDropState(val target: DragAndDropTarget, private val dragging: () -> Boolean) {
    val isDragging: Boolean get() = dragging()
}

/**
 * The drop target is stable across recompositions and hands dropped files to the latest
 * [onFilesDropped], so it never has to be recreated.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun rememberFileDrop(onFilesDropped: (List<File>) -> Unit): FileDropState {
    val currentOnFilesDropped by rememberUpdatedState(onFilesDropped)
    var isDragging by remember { mutableStateOf(false) }
    return remember {
        val target = object : DragAndDropTarget {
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
                val dragData = event.dragData() as? DragData.FilesList ?: return false
                val files = dragData.readFiles()
                    .mapNotNull { uri -> runCatching { File(java.net.URI(uri)) }.getOrNull() }
                    .filter { it.isFile }
                if (files.isNotEmpty()) currentOnFilesDropped(files)
                return true
            }
        }
        FileDropState(target) { isDragging }
    }
}

/** Asks where to save [attachment] and copies its file there. */
internal suspend fun saveAttachmentCopy(attachment: FileAttachmentDTO, dialogTitle: String) {
    val targetFile = FileDialogUtils.pickSavePath(
        suggestedName = attachment.fileName.substringBeforeLast('.', attachment.fileName),
        extension = attachment.fileName.substringAfterLast('.', ""),
        title = dialogTitle,
    ) ?: return
    val filePath = attachment.filePath?.takeIf { it.isNotBlank() }
        ?: attachment.storagePath?.takeIf { it.isNotBlank() }
    if (filePath == null) {
        log.error("Attachment file path is null: ${attachment.fileName}")
        return
    }
    val sourceFile = File(filePath)
    if (!sourceFile.exists()) {
        log.error("Source file not found: $filePath")
        return
    }
    try {
        sourceFile.copyTo(targetFile, overwrite = true)
        log.debug("Downloaded attachment: ${attachment.fileName} to ${targetFile.absolutePath}")
    } catch (e: Exception) {
        log.error("Error copying attachment file: ${e.message ?: e.javaClass.simpleName}", e)
    }
}

/** Moves focus back into the chat view when its content changes under the user. */
@Composable
internal fun chatFocusEffects(
    isSearchMode: Boolean,
    editingMessage: ChatMessageDTO?,
    sessionId: String?,
    isEmptyState: Boolean,
    chatViewFocusRequester: FocusRequester,
    inputFocusRequester: FocusRequester,
) {
    // Re-focus the main container when search mode is deactivated. The search field's own
    // focus-on-mount is handled by .focusRequesterAutoFocus where it's declared.
    LaunchedEffect(isSearchMode) {
        if (!isSearchMode) chatViewFocusRequester.requestFocus()
    }
    // Focus the input field when entering edit mode.
    LaunchedEffect(editingMessage) {
        if (editingMessage != null) inputFocusRequester.requestFocus()
    }
    // Re-establish keyboard focus within ChatView's subtree whenever the active session changes.
    LaunchedEffect(sessionId) {
        chatViewFocusRequester.requestFocus()
    }
    // Also re-focus when "New Chat" empties the list — clearChat() doesn't change `sessionId`
    // (a real session isn't assigned until the first message is sent), so the effect above
    // won't refire, and whatever held focus in the old message list is now disposed.
    LaunchedEffect(isEmptyState) {
        if (isEmptyState) chatViewFocusRequester.requestFocus()
    }
}

/** The estimated scroll offset of search result [resultIndex], assuming messages of equal height. */
internal fun searchResultScrollPosition(resultIndex: Int, messageCount: Int, maxScroll: Int): Int {
    val estimatedItemHeight = 150f
    return (resultIndex * estimatedItemHeight * maxScroll / (messageCount * estimatedItemHeight)).toInt()
}

/** The estimated scroll offset of the message at [messageIndex], within `0..maxScroll`. */
internal fun messageScrollPosition(messageIndex: Int, messageCount: Int, maxScroll: Int): Int = (messageIndex.toFloat() / messageCount * maxScroll).toInt().coerceIn(0, maxScroll)

/**
 * Scrolling of the message list: follows new messages unless the user scrolled up, keeps the
 * position when older messages are prepended, loads older messages near the top, and scrolls to
 * search results and jump targets.
 */
@Composable
internal fun chatScrollEffects(state: ChatState, actions: ChatActions, scrollState: ScrollState) {
    val messages = state.messages
    val currentUserMessageCount = messages.count { it.isUser }
    var lastUserMessageCount by remember { mutableStateOf(0) }
    var hasUserScrolledUp by remember { mutableStateOf(false) }
    var lastSeenPrependGeneration by remember { mutableStateOf(state.prependGeneration) }
    var savedScrollValue by remember { mutableStateOf(-1) }
    var savedScrollMax by remember { mutableStateOf(-1) }

    if (state.prependGeneration != lastSeenPrependGeneration) {
        savedScrollValue = scrollState.value
        savedScrollMax = scrollState.maxValue
        lastSeenPrependGeneration = state.prependGeneration
    }

    LaunchedEffect(currentUserMessageCount) {
        if (currentUserMessageCount > lastUserMessageCount) {
            lastUserMessageCount = currentUserMessageCount
            hasUserScrolledUp = false
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    // Only update hasUserScrolledUp when the user is physically dragging/scrolling,
    // not when maxValue grows underneath a stationary scroll position.
    LaunchedEffect(scrollState.value) {
        if (scrollState.isScrollInProgress) {
            hasUserScrolledUp = scrollState.maxValue - scrollState.value > 100
        }
        if (scrollState.value < 100 && state.hasMoreMessages && !state.isLoadingPrevious) {
            actions.loadPrevious()
        }
    }

    LaunchedEffect(scrollState.maxValue) {
        val sv = savedScrollValue
        val sm = savedScrollMax
        if (sv >= 0 && sm >= 0 && scrollState.maxValue > sm) {
            scrollState.scrollTo((sv + scrollState.maxValue - sm).coerceIn(0, scrollState.maxValue))
            savedScrollValue = -1
            savedScrollMax = -1
        } else if (!hasUserScrolledUp && sv < 0) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    LaunchedEffect(state.currentSearchResultIndex, state.searchQuery) {
        if (state.searchQuery.isNotBlank() && messages.isNotEmpty()) {
            scrollState.animateScrollTo(
                searchResultScrollPosition(state.currentSearchResultIndex, messages.size, scrollState.maxValue),
            )
        }
    }

    // Scroll to a bookmarked or jump-target message after jumpToMessage loads context
    LaunchedEffect(state.pendingScrollToMessageId) {
        state.pendingScrollToMessageId?.let { targetId ->
            scrollToMessage(scrollState, messages, targetId)
            actions.clearPendingScroll()
        }
    }
}

private suspend fun scrollToMessage(scrollState: ScrollState, messages: List<ChatMessageDTO>, messageId: String) {
    val targetIndex = messages.indexOfFirst { it.id == messageId }
    if (targetIndex >= 0 && scrollState.maxValue > 0) {
        scrollState.animateScrollTo(messageScrollPosition(targetIndex, messages.size, scrollState.maxValue))
    }
}
