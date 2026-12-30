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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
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
import io.askimo.core.event.user.agentSetupRunEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.util.TimeUtil.formatInstantDisplay
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.linkifyUrls
import io.askimo.ui.common.ui.themedTooltip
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
    val contentColor = MaterialTheme.colorScheme.onSurfaceVariant

    severityCard(
        severity = event.severity,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            notificationCardHeader(event = event, contentColor = contentColor, onRemoveEvent = onRemoveEvent)

            if (event is UpdateAvailableEvent) updateVersionBadge(event, contentColor)

            notificationLabel(event)?.let { label ->
                Text(text = label, style = AppTextStyles.fieldLabel, color = contentColor)
            }

            Text(
                text = formatInstantDisplay(event.timestamp),
                style = AppTextStyles.caption,
                color = AppColors.cardSecondaryContentColor(contentColor),
            )

            if (event !is UpdateAvailableEvent) notificationDetails(event, contentColor)

            notificationErrorDetail(event)?.let { detail -> expandableErrorDetail(detail, contentColor) }

            if (event is AgentFailureEvent) {
                agentSetupCommand(event)?.let { command -> agentSetupButton(event, command, onDismissPopup) }
            }

            if (event is UpdateAvailableEvent) {
                updateActions(
                    event = event,
                    onShowUpdateDetails = onShowUpdateDetails,
                    onDismissPopup = onDismissPopup,
                    onRemoveEvent = onRemoveEvent,
                )
            }
        }
    }
}

/** The icon and title of a notification card, with its "Clear" button at the end. */
@Composable
private fun notificationCardHeader(
    event: Event,
    contentColor: Color,
    onRemoveEvent: () -> Unit,
) {
    val severityColor = AppColors.eventSeverityAccentColor(event.severity)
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
            notificationIconFor(event)?.let { icon -> notificationIconImage(icon, severityColor) }
            Text(
                text = notificationTitle(event),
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
}

@Composable
private fun notificationIconImage(icon: NotificationIcon, tint: Color) {
    val rotation = if (icon.isSpinning) spinnerRotation() else 0f
    Icon(
        imageVector = icon.imageVector,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(16.dp).rotate(rotation),
    )
}

/** Animated rotation, in degrees, for the sync spinner shown while work is in progress. */
@Composable
private fun spinnerRotation(): Float {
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
    return rotationAngle
}

@Composable
private fun notificationTitle(event: Event): String = when (event) {
    is UpdateAvailableEvent -> stringResource("event.update.available")
    is ShellErrorEvent -> event.title ?: stringResource("event.shell.error")
    is AgentFailureEvent -> stringResource(agentFailureTitleKey(event), event.agentName)
    else -> notificationTitleKey(event)?.let { key -> stringResource(key) } ?: (event::class.simpleName ?: "Unknown")
}

@Composable
private fun notificationDetails(event: Event, contentColor: Color) {
    SelectionContainer {
        Text(
            text = if (event is IndexingCompletedEvent) {
                AnnotatedString(stringResource("event.indexing.files_indexed", event.filesIndexed))
            } else {
                linkifyUrls(event.getDetails(), contentColor)
            },
            style = AppTextStyles.caption,
            color = contentColor,
        )
    }
}

/** A "show/hide technical details" toggle with [detail] underneath while expanded. */
@Composable
private fun expandableErrorDetail(detail: String, contentColor: Color) {
    var isVisible by remember { mutableStateOf(false) }
    expandErrorButton(expanded = isVisible, onToggle = { isVisible = !isVisible })
    if (isVisible) {
        SelectionContainer {
            Text(
                text = detail,
                style = AppTextStyles.code,
                color = AppColors.cardMonospaceDetailColor(contentColor),
            )
        }
    }
}

/** Runs the agent's setup [command] in the terminal; emphasised when the failure is known to be about signing in. */
@Composable
private fun agentSetupButton(event: AgentFailureEvent, command: String, onDismissPopup: () -> Unit) {
    val windowId = LocalAskimoWindowId.current.value
    val onClick = {
        EventBus.post(agentSetupRunEvent(event.agentName, command, windowId))
        onDismissPopup()
    }
    val label = stringResource("agents.setup.action", event.agentName)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.small),
        horizontalArrangement = Arrangement.End,
    ) {
        themedTooltip(text = command) {
            if (event.isAuthenticationRequired) {
                primaryButton(onClick = onClick) {
                    Text(text = label, style = AppTextStyles.fieldLabel, color = MaterialTheme.colorScheme.onPrimary)
                }
            } else {
                secondaryButton(onClick = onClick) {
                    Text(text = label, style = AppTextStyles.fieldLabel)
                }
            }
        }
    }
}

@Composable
private fun updateVersionBadge(event: UpdateAvailableEvent, contentColor: Color) {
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
                text = updateVersionLabel(event),
                style = AppTextStyles.fieldLabel,
                color = contentColor,
            )
        }
    }
    Spacer(Modifier.height(Spacing.micro))
}

@Composable
private fun updateActions(
    event: UpdateAvailableEvent,
    onShowUpdateDetails: () -> Unit,
    onDismissPopup: () -> Unit,
    onRemoveEvent: () -> Unit,
) {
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
