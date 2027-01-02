/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.util.TimeUtil.formatDisplay
import io.askimo.ui.common.components.ButtonSize
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.transcriptTheme
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.themedRichTooltip
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.session.labelBadgeRow
import io.askimo.ui.session.sessionActionsMenu
import kotlin.time.Instant

/** The session menu actions shown at the right of the chat header. */
internal class ChatSessionMenuActions(
    val onRename: (String) -> Unit,
    val onExport: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onStar: (String, Boolean) -> Unit,
    val onMoveToNewProject: (String) -> Unit,
    val onShowSummary: (String) -> Unit,
)

/** The header above the messages: project breadcrumb, RAG status, title, labels, bookmarks and session menu. */
@Composable
internal fun chatSessionHeader(
    state: ChatState,
    sessionId: String?,
    sessionLabels: List<Label>,
    ragState: RagIndexingState,
    onNavigateToProject: ((String) -> Unit)?,
    onJumpToMessage: (String, Instant) -> Unit,
    onToggleBookmark: (String) -> Unit,
    menuActions: ChatSessionMenuActions,
) {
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
            headerTitleRow(state, sessionLabels, ragState, onNavigateToProject)
            headerActionsRow(state, sessionId, onJumpToMessage, onToggleBookmark, menuActions)
        }
    }
}

@Composable
private fun RowScope.headerTitleRow(
    state: ChatState,
    sessionLabels: List<Label>,
    ragState: RagIndexingState,
    onNavigateToProject: ((String) -> Unit)?,
) {
    val project = state.project
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f, fill = false),
    ) {
        if (project != null) {
            projectBreadcrumb(project, onNavigateToProject)
        }
        if (project != null && project.knowledgeSources.isNotEmpty()) {
            ragStatusIndicator(ragState)
        }
        themedTooltip(
            text = state.sessionTitle,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = Spacing.small),
        ) {
            SelectionContainer {
                Text(
                    text = state.sessionTitle,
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
}

@Composable
private fun headerActionsRow(
    state: ChatState,
    sessionId: String?,
    onJumpToMessage: (String, Instant) -> Unit,
    onToggleBookmark: (String) -> Unit,
    menuActions: ChatSessionMenuActions,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        bookmarksButton(state.messages, state.bookmarkedMessageIds, onJumpToMessage, onToggleBookmark)
        if (sessionId != null && state.messages.isNotEmpty()) {
            sessionActionsMenu(
                sessionId = sessionId,
                onRenameSession = menuActions.onRename,
                onExportSession = menuActions.onExport,
                onDeleteSession = menuActions.onDelete,
                onStarSession = menuActions.onStar,
                onMoveSessionToNewProject = menuActions.onMoveToNewProject,
                onShowSessionSummary = menuActions.onShowSummary,
            )
        }
    }
}

/** The tooltip of the project breadcrumb: name, description, knowledge sources and dates. */
internal fun projectTooltipText(project: Project): String = buildString {
    append(project.name)
    project.description?.takeIf { it.isNotBlank() }?.let { append("\n").append(it) }
    if (project.knowledgeSources.isNotEmpty()) {
        append("\n").append(project.knowledgeSources.joinToString("\n") { "• ${it.resourceIdentifier}" })
    }
    append("\nCreated: ${formatDisplay(project.createdAt)}")
    append("\nUpdated: ${formatDisplay(project.updatedAt)}")
}

@Composable
private fun projectBreadcrumb(project: Project, onNavigateToProject: ((String) -> Unit)?) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        themedTooltip(text = projectTooltipText(project)) {
            TextButton(
                onClick = { onNavigateToProject?.invoke(project.id) },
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
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ragStatusColor(status: String?): Color = when (status) {
    "failed" -> MaterialTheme.colorScheme.error
    "completed" -> MaterialTheme.colorScheme.onSurface
    "inprogress" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun ragStatusIndicator(ragState: RagIndexingState) {
    val statusText = ragStatusText(ragState) ?: return
    val statusColor = ragStatusColor(ragState.status)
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
            if (ragState.status == "inprogress") {
                AppComponents.loadingSpinner(size = 14.dp, color = statusColor)
            }
        }
    }
}

/** The bookmarked messages, in conversation order. */
internal fun pinnedMessages(messages: List<ChatMessageDTO>, bookmarkedMessageIds: Set<String>): List<ChatMessageDTO> = messages.filter { it.id != null && it.id in bookmarkedMessageIds }

/** The first 200 characters of [content], with an ellipsis when cut. */
internal fun bookmarkPreview(content: String): String = content.take(200).let { if (content.length > 200) "$it…" else it }

@Composable
private fun bookmarksButton(
    messages: List<ChatMessageDTO>,
    bookmarkedMessageIds: Set<String>,
    onJumpToMessage: (String, Instant) -> Unit,
    onToggleBookmark: (String) -> Unit,
) {
    var isPopoverVisible by remember { mutableStateOf(false) }
    val pinned = pinnedMessages(messages, bookmarkedMessageIds)
    // Auto-close the popover when the last pinned message is removed
    LaunchedEffect(pinned.isEmpty()) {
        if (pinned.isEmpty()) isPopoverVisible = false
    }
    val buttonLabel = stringResource("chat.bookmarks.button.tooltip")
    val hasPinned = pinned.isNotEmpty()
    Box {
        themedTooltip(text = if (hasPinned) "$buttonLabel (${pinned.size})" else buttonLabel) {
            IconButton(
                onClick = { isPopoverVisible = true },
                modifier = Modifier
                    .size(36.dp)
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = if (hasPinned) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    contentDescription = buttonLabel,
                    modifier = Modifier.size(20.dp),
                    tint = if (hasPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        AppComponents.dropdownMenu(
            expanded = isPopoverVisible,
            onDismissRequest = { isPopoverVisible = false },
            modifier = Modifier.widthIn(min = 480.dp),
        ) {
            if (pinned.isEmpty()) {
                emptyBookmarksItem()
            } else {
                bookmarkList(
                    pinned = pinned,
                    onJump = { msg ->
                        jumpToBookmark(msg, onJumpToMessage)
                        isPopoverVisible = false
                    },
                    onRemove = onToggleBookmark,
                )
            }
        }
    }
}

private fun jumpToBookmark(msg: ChatMessageDTO, onJumpToMessage: (String, Instant) -> Unit) {
    val id = msg.id ?: return
    val ts = msg.timestamp ?: return
    onJumpToMessage(id, ts)
}

@Composable
private fun emptyBookmarksItem() {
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
        contentPadding = PaddingValues(horizontal = Spacing.large, vertical = Spacing.medium),
    )
}

@Composable
private fun bookmarkList(
    pinned: List<ChatMessageDTO>,
    onJump: (ChatMessageDTO) -> Unit,
    onRemove: (String) -> Unit,
) {
    Text(
        text = "${stringResource("chat.bookmarks.popover.title")} (${pinned.size})",
        style = AppTextStyles.fieldLabel,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
    )
    HorizontalDivider()
    pinned.forEachIndexed { index, msg ->
        if (index > 0) HorizontalDivider()
        bookmarkMenuItem(msg, onJump = { onJump(msg) }, onRemove = onRemove)
    }
}

@Composable
private fun bookmarkMenuItem(msg: ChatMessageDTO, onJump: () -> Unit, onRemove: (String) -> Unit) {
    themedRichTooltip(
        placement = TooltipPlacement.LEFT,
        tooltipContent = {
            Text(
                text = bookmarkPreview(msg.content),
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
                    removeBookmarkIcon(onClick = { msg.id?.let(onRemove) })
                    bookmarkSummary(msg, Modifier.weight(1f))
                }
            },
            onClick = onJump,
            contentPadding = PaddingValues(horizontal = Spacing.large, vertical = Spacing.medium),
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
        )
    }
}

/** The bookmark icon at the top of a bookmark; it shows the empty icon on hover and removes the pin when clicked. */
@Composable
private fun removeBookmarkIcon(onClick: () -> Unit) {
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .padding(top = Spacing.extraSmall)
            .size(24.dp)
            .hoverable(hoverSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isHovered) Icons.Default.BookmarkBorder else Icons.Default.Bookmark,
            contentDescription = stringResource("message.bookmark.remove"),
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun bookmarkSummary(msg: ChatMessageDTO, modifier: Modifier) {
    Column(
        modifier = modifier,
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

/** The search bar shown at the top while searching in the chat. */
@Composable
internal fun chatSearchBar(state: ChatState, actions: ChatActions, focusRequester: FocusRequester) {
    val hasResults = state.searchResults.isNotEmpty()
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
            Icon(
                Icons.Default.Search,
                contentDescription = "Search",
                tint = AppColors.contentColorFor(AppColors.Elevation.ACCENT),
            )
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = actions::searchMessages,
                modifier = Modifier
                    .weight(1f)
                    .focusRequesterAutoFocus(focusRequester),
                placeholder = { Text(stringResource("chat.search.placeholder")) },
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
            )
            if (!state.isSearching && state.searchQuery.isNotEmpty()) {
                searchResultCount(state)
            }
            searchBarButton(
                icon = Icons.Default.KeyboardArrowUp,
                description = "Previous result (${AppShortcut.PREVIOUS_SEARCH_RESULT.getDisplayString()})",
                enabled = hasResults,
                onClick = actions::previousSearchResult,
            )
            searchBarButton(
                icon = Icons.Default.KeyboardArrowDown,
                description = "Next result (${AppShortcut.NEXT_SEARCH_RESULT.getDisplayString()})",
                enabled = hasResults,
                onClick = actions::nextSearchResult,
            )
            searchBarButton(icon = Icons.Default.Close, description = "Close search", onClick = actions::clearSearch)
        }
    }
}

@Composable
private fun searchResultCount(state: ChatState) {
    Text(
        text = if (state.searchResults.isEmpty()) {
            stringResource("chat.search.no.results")
        } else {
            "${state.currentSearchResultIndex + 1}/${state.searchResults.size}"
        },
        style = AppTextStyles.caption,
        color = AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT),
        modifier = Modifier.padding(horizontal = Spacing.small),
    )
}

@Composable
private fun searchBarButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(36.dp)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

/** What the message lists need besides the chat state. */
internal class ChatMessageCallbacks(
    val onJumpToMessage: (String, Instant) -> Unit,
    val onEditMessage: (ChatMessageDTO) -> Unit,
    val onDownloadAttachment: (FileAttachmentDTO) -> Unit,
    val avatars: ChatAvatarPainters,
)

/**
 * The messages, filling the space between header and input. The whole area scrolls, not just
 * the inner column, so scrolling works wherever the mouse is within the chat panel. On the empty
 * state it shows the welcome text with [inputField] in the middle instead.
 */
@Composable
internal fun chatMessagesArea(
    state: ChatState,
    actions: ChatActions,
    isEmptyState: Boolean,
    scrollState: ScrollState,
    messageListFocusRequester: FocusRequester,
    callbacks: ChatMessageCallbacks,
    welcomeContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewportBounds by remember { mutableStateOf<Rect?>(null) }
    Box(modifier = modifier) {
        if (isEmptyState) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(messageListFocusRequester)
                    .focusable(),
                contentAlignment = Alignment.Center,
            ) {
                welcomeContent()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Spacing.large, vertical = Spacing.small)
                    .padding(end = Spacing.small) // room for scrollbar
                    .verticalScroll(scrollState)
                    .focusRequester(messageListFocusRequester)
                    .focusable()
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) viewportBounds = coords.boundsInWindow()
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Constrain content width while allowing scroll to fill the whole area
                Box(modifier = Modifier.widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH).fillMaxWidth()) {
                    messageTranscript(state, actions, callbacks, viewportBounds?.top)
                }
            }
            VerticalScrollbar(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                adapter = rememberScrollbarAdapter(scrollState),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun BoxScope.messageTranscript(
    state: ChatState,
    actions: ChatActions,
    callbacks: ChatMessageCallbacks,
    viewportTopY: Float?,
) {
    val onRetryMessage: (String) -> Unit = { messageId -> actions.retryMessage(messageId, state.enabledMcpServerIds) }
    val onForkFromMessage: (String) -> Unit = { messageId -> actions.forkFromMessage(messageId) }
    when {
        state.isSearchMode && state.searchResults.isEmpty() && !state.isSearching -> Text(
            stringResource("chat.search.not.found", state.searchQuery),
            style = AppTextStyles.body,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.Center).padding(top = Spacing.extraLarge),
        )

        state.isSearchMode -> transcriptTheme {
            chatMessageList(
                messages = state.searchResults,
                isThinking = false,
                thinkingElapsedSeconds = 0,
                spinnerFrame = state.spinnerFrame.toString(),
                isLoadingPrevious = false,
                searchQuery = state.searchQuery,
                currentSearchResultIndex = state.currentSearchResultIndex,
                onMessageClick = callbacks.onJumpToMessage,
                onEditMessage = callbacks.onEditMessage,
                onDownloadAttachment = callbacks.onDownloadAttachment,
                userAvatarPainter = callbacks.avatars.user,
                aiAvatarPainter = callbacks.avatars.ai,
                onRetryMessage = onRetryMessage,
                viewportTopY = viewportTopY,
                projectId = state.project?.id,
                onForkFromMessage = onForkFromMessage,
            )
        }

        else -> transcriptTheme {
            chatMessageList(
                messages = state.messages,
                isThinking = state.isThinking,
                thinkingElapsedSeconds = state.thinkingElapsedSeconds,
                spinnerFrame = state.spinnerFrame.toString(),
                isLoadingPrevious = state.isLoadingPrevious,
                onEditMessage = callbacks.onEditMessage,
                onDownloadAttachment = callbacks.onDownloadAttachment,
                userAvatarPainter = callbacks.avatars.user,
                aiAvatarPainter = callbacks.avatars.ai,
                onRetryMessage = onRetryMessage,
                viewportTopY = viewportTopY,
                projectId = state.project?.id,
                activeTimeline = state.activeTimeline,
                completedGroupsByMessageId = state.completedTimelines,
                bookmarkedMessageIds = state.bookmarkedMessageIds,
                onToggleBookmark = { messageId -> actions.toggleBookmark(messageId) },
                onForkFromMessage = onForkFromMessage,
                onDeleteMessage = { messageId -> actions.deleteMessage(messageId) },
            )
        }
    }
}

/** The inline approval prompt for a tool call, between the messages and the input field. */
@Composable
internal fun toolApprovalBanner(toolName: String, onApprove: () -> Unit, onDeny: () -> Unit) {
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
                    text = stringResource("chat.tool.approval.prompt", toolName),
                    style = AppTextStyles.caption,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    secondaryButton(onClick = onDeny, size = ButtonSize.COMPACT) {
                        Text(stringResource("chat.tool.approval.deny"))
                    }
                    primaryButton(onClick = onApprove, size = ButtonSize.COMPACT) {
                        Text(stringResource("chat.tool.approval.approve"))
                    }
                }
            }
        }
    }
}

/** The overlay shown while files are dragged over the chat view. */
@Composable
internal fun fileDropOverlay() {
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
