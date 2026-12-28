/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.AgentFailureOperation
import io.askimo.core.event.user.FileRemovedFromIndexEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadCancelledEvent
import io.askimo.core.event.user.LlamaBinaryDownloadCompletedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadFailedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadStartedEvent
import io.askimo.core.event.user.LlamaModelDownloadCancelledEvent
import io.askimo.core.event.user.LlamaModelDownloadCompletedEvent
import io.askimo.core.event.user.LlamaModelDownloadFailedEvent
import io.askimo.core.event.user.LlamaModelDownloadStartedEvent
import io.askimo.core.event.user.WhisperModelDownloadCompletedEvent
import io.askimo.core.event.user.WhisperModelDownloadFailedEvent
import io.askimo.core.event.user.WhisperModelDownloadStartedEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.util.TimeUtil.formatInstantDisplay
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.linkifyUrls
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.shell.state.LocalAgentWindowController
import kotlinx.coroutines.flow.filter
import java.awt.Desktop
import java.net.URI

/** Stable dedup key for indexing lifecycle events belonging to the same container. */
private fun indexingNotificationId(containerId: String, containerType: IndexingContainerType): String = "indexing_${containerType}_$containerId"

/** Stable dedup key for a Whisper model download's started/completed/failed lifecycle. */
private fun whisperDownloadNotificationId(tierName: String): String = "whisper_download_$tierName"

/** Stable dedup key for a `llama-server` binary download's started/completed/failed lifecycle. */
private fun llamaBinaryDownloadNotificationId(platformId: String): String = "llama_binary_download_$platformId"

/** Stable dedup key for a `.gguf` model download's started/completed/failed lifecycle. */
private fun llamaModelDownloadNotificationId(fileName: String): String = "llama_model_download_$fileName"

/**
 * Notification bell icon displayed in the footer bar.
 *
 * Subscribes to [EventBus.userEvents] and [EventBus.internalEvents], accumulates up to
 * 100 events, and shows a badge with the unread count. Clicking the icon toggles a
 * [notificationPopup].
 *
 * Shared between the community desktop app and the Pro (askimo-app) edition.
 *
 * @param onShowUpdateDetails Called when the user clicks "Details" on an [UpdateAvailableEvent].
 */
@Composable
fun notificationIcon(onShowUpdateDetails: () -> Unit) {
    var isEventPopupVisible by remember { mutableStateOf(false) }
    val events = remember { mutableStateListOf<NotificationEventItem>() }
    var unreadCount by remember { mutableStateOf(0) }
    var eventCounter by remember { mutableStateOf(0) }
    val windowId = LocalAskimoWindowId.current
    val windowController = LocalAgentWindowController.current

    // Single enforcement point for the 100-item cap — called after every mutation.
    fun trimEvents() {
        while (events.size > 100) events.removeAt(events.lastIndex)
    }

    // Upserts a card by its dedup id (indexing queued/started/completed/failed, whisper/llama
    // download started/completed/failed, …) and bumps the unread badge only when a new card is
    // added — not when replacing an existing in-progress card.
    fun upsertEvent(item: NotificationEventItem) {
        val existingIdx = events.indexOfFirst { it.id == item.id }
        if (existingIdx >= 0) {
            events[existingIdx] = item
            // Replace in-place — card was already counted, don't bump badge
        } else {
            events.add(0, item)
            unreadCount++
            trimEvents()
        }
    }

    // Removes a card by its dedup id without touching the unread badge — used when a
    // started-but-not-yet-finished download is cancelled by the user, so its in-progress card
    // simply disappears rather than being replaced by a completed/failed one.
    fun removeEventById(id: String) {
        val idx = events.indexOfFirst { it.id == id }
        if (idx >= 0) events.removeAt(idx)
    }

    // User-facing events (UpdateAvailableEvent, ShellErrorEvent, …)
    LaunchedEffect(Unit) {
        EventBus.userEvents.collect { event ->
            if (event.presentation.shouldShowNotification && windowController?.presents(windowId, event) != false) {
                if (event is AgentFailureEvent) {
                    upsertEvent(NotificationEventItem(event.notificationId, event))
                } else {
                    val uniqueId = "${eventCounter++}_${event.timestamp.toEpochMilliseconds()}"
                    events.add(0, NotificationEventItem(uniqueId, event))
                    unreadCount++
                    trimEvents()
                }

                if (event is UpdateAvailableEvent &&
                    AccountPreferences.device().getDismissedUpdateVersion() != event.latestVersion
                ) {
                    isEventPopupVisible = true
                }
                if (event is ShellErrorEvent) {
                    isEventPopupVisible = true
                }
            }
        }
    }

    // Indexing events — deduplicated by the stable indexing id (containerId + containerType).
    LaunchedEffect(Unit) {
        EventBus.internalEvents.filter { windowController?.presents(windowId, it) != false }.collect { event ->
            if (event.presentation.shouldShowNotification ||
                event is LlamaBinaryDownloadCancelledEvent ||
                event is LlamaModelDownloadCancelledEvent
            ) {
                when (event) {
                    is IndexingQueuedEvent,
                    is IndexingStartedEvent,
                    -> {
                        val notificationId = when (event) {
                            is IndexingQueuedEvent -> indexingNotificationId(event.containerId, event.containerType)
                            else -> (event as IndexingStartedEvent).let { indexingNotificationId(it.containerId, it.containerType) }
                        }
                        upsertEvent(NotificationEventItem(id = notificationId, event = event))
                    }

                    is IndexingCompletedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = indexingNotificationId(event.containerId, event.containerType),
                                event = event,
                            ),
                        )
                        // Badge-only — don't force-open popup
                    }

                    is IndexingFailedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = indexingNotificationId(event.containerId, event.containerType),
                                event = event,
                            ),
                        )
                        isEventPopupVisible = true // User must see failures
                    }

                    is FileRemovedFromIndexEvent -> {
                        // Not deduped — each removal is its own notification.
                        events.add(
                            0,
                            NotificationEventItem(
                                id = "${eventCounter++}_${event.timestamp.toEpochMilliseconds()}",
                                event = event,
                            ),
                        )
                        unreadCount++
                        trimEvents()
                    }

                    is WhisperModelDownloadStartedEvent -> {
                        upsertEvent(NotificationEventItem(id = whisperDownloadNotificationId(event.tierName), event = event))
                    }

                    is WhisperModelDownloadCompletedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = whisperDownloadNotificationId(event.tierName),
                                event = event,
                            ),
                        )
                        // Badge-only — don't force-open popup
                    }

                    is WhisperModelDownloadFailedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = whisperDownloadNotificationId(event.tierName),
                                event = event,
                            ),
                        )
                        isEventPopupVisible = true // User must see failures
                    }

                    is LlamaBinaryDownloadStartedEvent -> {
                        upsertEvent(NotificationEventItem(id = llamaBinaryDownloadNotificationId(event.platformId), event = event))
                    }

                    is LlamaBinaryDownloadCompletedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = llamaBinaryDownloadNotificationId(event.platformId),
                                event = event,
                            ),
                        )
                        // Badge-only — don't force-open popup
                    }

                    is LlamaBinaryDownloadFailedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = llamaBinaryDownloadNotificationId(event.platformId),
                                event = event,
                            ),
                        )
                        isEventPopupVisible = true // User must see failures
                    }

                    is LlamaBinaryDownloadCancelledEvent -> {
                        removeEventById(llamaBinaryDownloadNotificationId(event.platformId))
                    }

                    is LlamaModelDownloadStartedEvent -> {
                        upsertEvent(NotificationEventItem(id = llamaModelDownloadNotificationId(event.fileName), event = event))
                    }

                    is LlamaModelDownloadCompletedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = llamaModelDownloadNotificationId(event.fileName),
                                event = event,
                            ),
                        )
                        // Badge-only — don't force-open popup
                    }

                    is LlamaModelDownloadFailedEvent -> {
                        upsertEvent(
                            NotificationEventItem(
                                id = llamaModelDownloadNotificationId(event.fileName),
                                event = event,
                            ),
                        )
                        isEventPopupVisible = true // User must see failures
                    }

                    is LlamaModelDownloadCancelledEvent -> {
                        removeEventById(llamaModelDownloadNotificationId(event.fileName))
                    }
                }
            }
        }
    }

    Box {
        IconButton(
            onClick = {
                if (isEventPopupVisible) {
                    // Closing — persist dismissed version
                    val latestUpdate = events.firstNotNullOfOrNull { it.event as? UpdateAvailableEvent }
                    if (latestUpdate != null) {
                        AccountPreferences.device().setDismissedUpdateVersion(latestUpdate.latestVersion)
                    }
                }
                isEventPopupVisible = !isEventPopupVisible
            },
            modifier = Modifier
                .size(32.dp)
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.Notifications,
                contentDescription = "Events",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }

        if (unreadCount > 0) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(
                        color = MaterialTheme.colorScheme.error,
                        shape = RoundedCornerShape(50),
                    )
                    .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
            ) {
                Text(
                    text = if (unreadCount > 9) "9+" else unreadCount.toString(),
                    style = AppTextStyles.badge,
                    color = MaterialTheme.colorScheme.onError,
                    maxLines = 1,
                )
            }
        }

        if (isEventPopupVisible) {
            // The popup opens upward from the footer, over the terminal panel.
            freezeTerminalWhileShown()
            Popup(
                alignment = Alignment.BottomEnd,
                offset = IntOffset(0, -40),
                onDismissRequest = {
                    isEventPopupVisible = false
                    // Persist the latest update version so the popup won't auto-reopen for it
                    val latestUpdate = events.mapNotNull { it.event as? UpdateAvailableEvent }.firstOrNull()
                    if (latestUpdate != null) {
                        AccountPreferences.device().setDismissedUpdateVersion(latestUpdate.latestVersion)
                    }
                },
            ) {
                Card(
                    modifier = Modifier.padding(Spacing.small),
                    colors = CardDefaults.cardColors(
                        containerColor = AppColors.popupContainerColor(),
                    ),
                    border = AppColors.popupBorderStroke(),
                    elevation = CardDefaults.cardElevation(defaultElevation = AppColors.popupElevation),
                ) {
                    notificationPopup(
                        events = events,
                        onShowUpdateDetails = onShowUpdateDetails,
                        onDismissPopup = { isEventPopupVisible = false },
                        onRemoveEvent = { item ->
                            events.remove(item)
                            if (unreadCount > 0) unreadCount--
                        },
                        onClearAll = {
                            events.clear()
                            unreadCount = 0
                        },
                    )
                }
            }
        }
    }
}

/**
 * Wrapper to give each notification event a stable unique key for [LazyColumn].
 *
 * For indexing events, [id] is derived from both containerId and [IndexingContainerType]
 * (see [indexingNotificationId]), since a project and a resource collection can share the
 * same id. Reusing this id across an indexing run's queued/started/completed/failed
 * lifecycle lets [id] double as the dedup key — no separate containerId field needed.
 */
data class NotificationEventItem(
    val id: String,
    val event: Event,
)

/**
 * Popup content listing all accumulated [NotificationEventItem]s.
 *
 * Height adjusts dynamically up to [maxHeight] based on the number of items.
 */
@Composable
fun notificationPopup(
    events: List<NotificationEventItem>,
    onShowUpdateDetails: () -> Unit,
    onDismissPopup: () -> Unit,
    onRemoveEvent: (NotificationEventItem) -> Unit,
    onClearAll: () -> Unit,
) {
    val estimatedItemHeight = 160.dp
    val maxHeight = 800.dp
    val minHeight = 120.dp

    val dynamicHeight = remember(events.size) {
        val contentHeight = 60.dp + estimatedItemHeight * events.size.toFloat()
        when {
            contentHeight < minHeight -> minHeight
            contentHeight > maxHeight -> maxHeight
            else -> contentHeight
        }
    }

    Column(
        modifier = Modifier
            .width(560.dp)
            .padding(Spacing.small),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Spacing.small),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource("event.notification.title", events.size),
                style = AppTextStyles.sectionTitle,
            )

            if (events.isNotEmpty()) {
                TextButton(
                    onClick = onClearAll,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource("event.notification.clear.all"),
                        style = AppTextStyles.fieldLabel,
                    )
                }
            }
        }

        HorizontalDivider()

        if (events.isEmpty()) {
            Text(
                text = stringResource("event.notification.empty"),
                style = AppTextStyles.body,
                modifier = Modifier.padding(Spacing.large),
            )
        } else {
            val listState = rememberLazyListState()

            // Pinned system notifications (updates, etc.) always on top
            val pinnedEvents = events.filter { it.event is UpdateAvailableEvent }
            // Background/error events below
            val otherEvents = events.filter { it.event !is UpdateAvailableEvent }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(dynamicHeight)
                    .padding(top = Spacing.small),
            ) {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    // Pinned group
                    if (pinnedEvents.isNotEmpty()) {
                        items(
                            items = pinnedEvents,
                            key = { it.id },
                        ) { item ->
                            notificationEventCard(
                                event = item.event,
                                onShowUpdateDetails = onShowUpdateDetails,
                                onDismissPopup = onDismissPopup,
                                onRemoveEvent = { onRemoveEvent(item) },
                            )
                        }
                    }

                    // Divider between groups when both have content
                    if (pinnedEvents.isNotEmpty() && otherEvents.isNotEmpty()) {
                        item(key = "group-divider") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = Spacing.extraSmall),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                HorizontalDivider(modifier = Modifier.weight(1f))
                                Text(
                                    text = stringResource("event.notification.group.errors"),
                                    style = AppTextStyles.hint,
                                )
                                HorizontalDivider(modifier = Modifier.weight(1f))
                            }
                        }
                    }

                    // Other events group
                    if (otherEvents.isNotEmpty()) {
                        items(
                            items = otherEvents,
                            key = { it.id },
                        ) { item ->
                            notificationEventCard(
                                event = item.event,
                                onShowUpdateDetails = onShowUpdateDetails,
                                onDismissPopup = onDismissPopup,
                                onRemoveEvent = { onRemoveEvent(item) },
                            )
                        }
                    }
                }

                if (estimatedItemHeight * events.size.toFloat() > maxHeight) {
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight(),
                        style = AppComponents.scrollbarStyle(),
                    )
                }
            }
        }
    }
}

@Composable
private fun expandErrorButton(expanded: Boolean, onToggle: () -> Unit) {
    TextButton(
        onClick = onToggle,
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
    ) {
        Text(
            text = if (expanded) {
                stringResource("event.shell.error.cause.hide")
            } else {
                stringResource("event.shell.error.cause.show")
            },
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * A single notification card inside [notificationPopup].
 *
 * Handles [UpdateAvailableEvent], [ShellErrorEvent], all four indexing events
 * ([IndexingQueuedEvent], [IndexingStartedEvent], [IndexingCompletedEvent], [IndexingFailedEvent]),
 * the Whisper model download lifecycle ([WhisperModelDownloadStartedEvent],
 * [WhisperModelDownloadCompletedEvent], [WhisperModelDownloadFailedEvent]), and the llama-server
 * binary/model download lifecycles ([LlamaBinaryDownloadStartedEvent]/[LlamaModelDownloadStartedEvent],
 * etc.).
 */
@Composable
fun notificationEventCard(
    event: Event,
    onShowUpdateDetails: () -> Unit,
    onDismissPopup: () -> Unit,
    onRemoveEvent: () -> Unit,
) {
    val windowId = LocalAskimoWindowId.current.value
    val isUpdateEvent = event is UpdateAvailableEvent
    val isShellError = event is ShellErrorEvent
    val agentFailure = event as? AgentFailureEvent
    val isIndexingQueued = event is IndexingQueuedEvent
    val isIndexingStarted = event is IndexingStartedEvent
    val isIndexingCompleted = event is IndexingCompletedEvent
    val isIndexingFailed = event is IndexingFailedEvent
    val isFileRemoved = event is FileRemovedFromIndexEvent
    val isIndexingEvent = isIndexingQueued || isIndexingStarted || isIndexingCompleted || isIndexingFailed || isFileRemoved
    val isWhisperDownloadStarted = event is WhisperModelDownloadStartedEvent
    val isWhisperDownloadCompleted = event is WhisperModelDownloadCompletedEvent
    val isWhisperDownloadFailed = event is WhisperModelDownloadFailedEvent
    val isLlamaBinaryDownloadStarted = event is LlamaBinaryDownloadStartedEvent
    val isLlamaBinaryDownloadCompleted = event is LlamaBinaryDownloadCompletedEvent
    val isLlamaBinaryDownloadFailed = event is LlamaBinaryDownloadFailedEvent
    val isLlamaModelDownloadStarted = event is LlamaModelDownloadStartedEvent
    val isLlamaModelDownloadCompleted = event is LlamaModelDownloadCompletedEvent
    val isLlamaModelDownloadFailed = event is LlamaModelDownloadFailedEvent
    val isLlamaDownloadStarted = isLlamaBinaryDownloadStarted || isLlamaModelDownloadStarted
    val isLlamaDownloadCompleted = isLlamaBinaryDownloadCompleted || isLlamaModelDownloadCompleted
    val isLlamaDownloadFailed = isLlamaBinaryDownloadFailed || isLlamaModelDownloadFailed

    val eventName = when (event) {
        is UpdateAvailableEvent -> stringResource("event.update.available")

        is ShellErrorEvent -> event.title ?: stringResource("event.shell.error")

        is AgentFailureEvent -> when {
            event.isAuthenticationRequired -> stringResource("event.agent.authentication.required", event.agentName)
            event.operation == AgentFailureOperation.SLASH_DISCOVERY -> stringResource("event.agent.discovery.failed", event.agentName)
            else -> stringResource("event.agent.run.failed", event.agentName)
        }

        is IndexingQueuedEvent -> stringResource("event.indexing.queued")

        is IndexingStartedEvent -> stringResource("event.indexing.started")

        is IndexingCompletedEvent -> stringResource("event.indexing.completed")

        is IndexingFailedEvent -> stringResource("event.indexing.failed")

        is FileRemovedFromIndexEvent -> stringResource("event.file.removed")

        is WhisperModelDownloadStartedEvent -> stringResource("event.whisper_download.started")

        is WhisperModelDownloadCompletedEvent -> stringResource("event.whisper_download.completed")

        is WhisperModelDownloadFailedEvent -> stringResource("event.whisper_download.failed")

        is LlamaBinaryDownloadStartedEvent -> stringResource("event.llama_download.binary.started")

        is LlamaBinaryDownloadCompletedEvent -> stringResource("event.llama_download.binary.completed")

        is LlamaBinaryDownloadFailedEvent -> stringResource("event.llama_download.binary.failed")

        is LlamaModelDownloadStartedEvent -> stringResource("event.llama_download.model.started")

        is LlamaModelDownloadCompletedEvent -> stringResource("event.llama_download.model.completed")

        is LlamaModelDownloadFailedEvent -> stringResource("event.llama_download.model.failed")

        else -> event::class.simpleName ?: "Unknown"
    }

    val severityColor = AppColors.eventSeverityAccentColor(event.severity)
    val contentColor = MaterialTheme.colorScheme.onSurfaceVariant

    // Animated rotation for the Sync spinner shown during IndexingStartedEvent
    val infiniteTransition = rememberInfiniteTransition(label = "sync-spin")
    val rotationAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sync-rotation",
    )

    severityCard(
        severity = event.severity,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            // ── Header row ──────────────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    when {
                        isShellError || agentFailure != null || isIndexingFailed || isWhisperDownloadFailed || isLlamaDownloadFailed -> Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = severityColor,
                            modifier = Modifier.size(16.dp),
                        )

                        isUpdateEvent -> Icon(
                            imageVector = Icons.Outlined.SystemUpdate,
                            contentDescription = null,
                            tint = severityColor,
                            modifier = Modifier.size(16.dp),
                        )

                        isIndexingQueued -> Icon(
                            imageVector = Icons.Outlined.HourglassEmpty,
                            contentDescription = null,
                            tint = severityColor,
                            modifier = Modifier.size(16.dp),
                        )

                        isIndexingStarted || isWhisperDownloadStarted || isLlamaDownloadStarted -> Icon(
                            imageVector = Icons.Outlined.Sync,
                            contentDescription = null,
                            tint = severityColor,
                            modifier = Modifier
                                .size(16.dp)
                                .rotate(rotationAngle),
                        )

                        isIndexingCompleted || isWhisperDownloadCompleted || isLlamaDownloadCompleted -> Icon(
                            imageVector = Icons.Outlined.CheckCircleOutline,
                            contentDescription = null,
                            tint = severityColor,
                            modifier = Modifier.size(16.dp),
                        )

                        isFileRemoved -> Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = severityColor,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = eventName,
                        style = AppTextStyles.itemTitle,
                        color = severityColor,
                    )
                }

                TextButton(
                    onClick = onRemoveEvent,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource("event.notification.clear"),
                        style = AppTextStyles.hint,
                        color = contentColor,
                    )
                }
            }

            // ── Version badge (UpdateAvailableEvent) ────────────────────────────────
            if (event is UpdateAvailableEvent) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                color = AppColors.cardBadgeContainerColor(contentColor),
                                shape = RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
                    ) {
                        Text(
                            text = "v${event.currentVersion} → v${event.latestVersion}",
                            style = AppTextStyles.fieldLabel,
                            color = contentColor,
                        )
                    }
                }
                Spacer(Modifier.height(Spacing.micro))
            }

            // ── Container name (indexing events) / tier label (whisper download events) ────
            if (isIndexingEvent) {
                val containerName = when (event) {
                    is IndexingQueuedEvent -> event.containerName
                    is IndexingStartedEvent -> event.containerName
                    is IndexingCompletedEvent -> event.containerName
                    is IndexingFailedEvent -> event.containerName
                    is FileRemovedFromIndexEvent -> event.containerName
                    else -> null
                }
                if (containerName != null) {
                    Text(
                        text = containerName,
                        style = AppTextStyles.fieldLabel,
                        color = contentColor,
                    )
                }
            }
            if (isWhisperDownloadStarted || isWhisperDownloadCompleted || isWhisperDownloadFailed) {
                val tierLabel = when (event) {
                    is WhisperModelDownloadStartedEvent -> event.tierLabel
                    is WhisperModelDownloadCompletedEvent -> event.tierLabel
                    is WhisperModelDownloadFailedEvent -> event.tierLabel
                    else -> null
                }
                if (tierLabel != null) {
                    Text(
                        text = tierLabel,
                        style = AppTextStyles.fieldLabel,
                        color = contentColor,
                    )
                }
            }
            if (isLlamaBinaryDownloadStarted || isLlamaBinaryDownloadCompleted || isLlamaBinaryDownloadFailed) {
                val platformLabel = when (event) {
                    is LlamaBinaryDownloadStartedEvent -> event.platformLabel
                    is LlamaBinaryDownloadCompletedEvent -> event.platformLabel
                    is LlamaBinaryDownloadFailedEvent -> event.platformLabel
                    else -> null
                }
                if (platformLabel != null) {
                    Text(
                        text = platformLabel,
                        style = AppTextStyles.fieldLabel,
                        color = contentColor,
                    )
                }
            }
            if (isLlamaModelDownloadStarted || isLlamaModelDownloadCompleted || isLlamaModelDownloadFailed) {
                val modelLabel = when (event) {
                    is LlamaModelDownloadStartedEvent -> event.modelLabel
                    is LlamaModelDownloadCompletedEvent -> event.modelLabel
                    is LlamaModelDownloadFailedEvent -> event.modelLabel
                    else -> null
                }
                if (modelLabel != null) {
                    Text(
                        text = modelLabel,
                        style = AppTextStyles.fieldLabel,
                        color = contentColor,
                    )
                }
            }

            // ── Timestamp ───────────────────────────────────────────────────────────
            Text(
                text = formatInstantDisplay(event.timestamp),
                style = AppTextStyles.caption,
                color = AppColors.cardSecondaryContentColor(contentColor),
            )

            // ── Details / file count ────────────────────────────────────────────────
            if (!isUpdateEvent) {
                SelectionContainer {
                    Text(
                        text = if (isIndexingCompleted) {
                            AnnotatedString(stringResource("event.indexing.files_indexed", event.filesIndexed))
                        } else {
                            linkifyUrls(event.getDetails(), contentColor)
                        },
                        style = AppTextStyles.caption,
                        color = contentColor,
                    )
                }
            }

            // ── Expandable stack trace (ShellErrorEvent) ────────────────────────────
            if (isShellError) {
                var isCauseVisible by remember { mutableStateOf(false) }
                expandErrorButton(expanded = isCauseVisible, onToggle = { isCauseVisible = !isCauseVisible })
                if (isCauseVisible) {
                    SelectionContainer {
                        Text(
                            text = event.cause.stackTraceToString(),
                            style = AppTextStyles.code,
                            color = AppColors.cardMonospaceDetailColor(contentColor),
                        )
                    }
                }
            }

            // ── Expandable error message (IndexingFailedEvent) ──────────────────────
            if (isIndexingFailed) {
                var isErrorVisible by remember { mutableStateOf(false) }
                expandErrorButton(expanded = isErrorVisible, onToggle = { isErrorVisible = !isErrorVisible })
                if (isErrorVisible) {
                    SelectionContainer {
                        Text(
                            text = event.errorMessage,
                            style = AppTextStyles.code,
                            color = AppColors.cardMonospaceDetailColor(contentColor),
                        )
                    }
                }
            }

            val configurationCommand = agentFailure?.configurationCommand
            if (agentFailure?.isAuthenticationRequired == true && configurationCommand != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.small),
                    horizontalArrangement = Arrangement.End,
                ) {
                    primaryButton(
                        onClick = {
                            EventBus.post(
                                RunCodeEvent(
                                    code = configurationCommand,
                                    language = "bash",
                                    windowId = windowId,
                                ),
                            )
                            onDismissPopup()
                        },
                    ) {
                        Text(
                            text = stringResource("event.agent.open.terminal"),
                            style = AppTextStyles.fieldLabel,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }

            // ── Update action buttons ───────────────────────────────────────────────
            if (event is UpdateAvailableEvent) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.small),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    linkButton(
                        onClick = {
                            onShowUpdateDetails()
                            onDismissPopup()
                        },
                    ) {
                        Text(
                            text = stringResource("event.details.action"),
                            style = AppTextStyles.fieldLabel,
                        )
                    }
                    primaryButton(
                        onClick = {
                            val _ = runCatching {
                                Desktop.getDesktop().browse(URI(event.downloadUrl))
                            }
                            onRemoveEvent()
                            onDismissPopup()
                        },
                    ) {
                        Text(
                            text = stringResource("event.update.download"),
                            style = AppTextStyles.fieldLabel,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}
