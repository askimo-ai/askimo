/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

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
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadStartedEvent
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
    val state = remember { NotificationState() }
    val windowId = LocalAskimoWindowId.current
    val windowController = LocalAgentWindowController.current

    LaunchedEffect(Unit) {
        EventBus.userEvents.collect { event ->
            if (event.presentation.shouldShowNotification && windowController?.presents(windowId, event) != false) {
                state.onUserEvent(event)
            }
        }
    }

    LaunchedEffect(Unit) {
        EventBus.internalEvents.filter { windowController?.presents(windowId, it) != false }.collect { event ->
            state.onInternalEvent(event)
        }
    }

    Box {
        IconButton(
            onClick = state::togglePopup,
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

        if (state.unreadCount > 0) {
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
                    text = if (state.unreadCount > 9) "9+" else state.unreadCount.toString(),
                    style = AppTextStyles.badge,
                    color = MaterialTheme.colorScheme.onError,
                    maxLines = 1,
                )
            }
        }

        if (state.isPopupVisible) {
            // The popup opens upward from the footer, over the terminal panel.
            freezeTerminalWhileShown()
            Popup(
                alignment = Alignment.BottomEnd,
                offset = IntOffset(0, -40),
                onDismissRequest = state::dismissPopup,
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
                        events = state.events,
                        onShowUpdateDetails = onShowUpdateDetails,
                        onDismissPopup = state::closePopup,
                        onRemoveEvent = state::removeEvent,
                        onClearAll = state::clear,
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
 * since a project and a resource collection can share the same id.
 * Reusing this id across an indexing run's queued/started/completed/failed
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
                    Text(text = stringResource("event.notification.clear.all"))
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
            notificationEventList(
                events = events,
                height = dynamicHeight,
                showScrollbar = estimatedItemHeight * events.size.toFloat() > maxHeight,
                onShowUpdateDetails = onShowUpdateDetails,
                onDismissPopup = onDismissPopup,
                onRemoveEvent = onRemoveEvent,
            )
        }
    }
}

@Composable
private fun notificationEventList(
    events: List<NotificationEventItem>,
    height: Dp,
    showScrollbar: Boolean,
    onShowUpdateDetails: () -> Unit,
    onDismissPopup: () -> Unit,
    onRemoveEvent: (NotificationEventItem) -> Unit,
) {
    val listState = rememberLazyListState()
    val pinnedEvents = events.filter { it.event is UpdateAvailableEvent }
    val otherEvents = events.filter { it.event !is UpdateAvailableEvent }

    Box(
        modifier = Modifier.fillMaxWidth().height(height).padding(top = Spacing.small),
    ) {
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            notificationEventItems(pinnedEvents, onShowUpdateDetails, onDismissPopup, onRemoveEvent)
            if (pinnedEvents.isNotEmpty() && otherEvents.isNotEmpty()) {
                item(key = "group-divider") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraSmall),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        HorizontalDivider(modifier = Modifier.weight(1f))
                        Text(text = stringResource("event.notification.group.errors"), style = AppTextStyles.hint)
                        HorizontalDivider(modifier = Modifier.weight(1f))
                    }
                }
            }
            notificationEventItems(otherEvents, onShowUpdateDetails, onDismissPopup, onRemoveEvent)
        }
        if (showScrollbar) {
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

private fun LazyListScope.notificationEventItems(
    events: List<NotificationEventItem>,
    onShowUpdateDetails: () -> Unit,
    onDismissPopup: () -> Unit,
    onRemoveEvent: (NotificationEventItem) -> Unit,
) {
    items(items = events, key = { it.id }) { item ->
        notificationEventCard(
            event = item.event,
            onShowUpdateDetails = onShowUpdateDetails,
            onDismissPopup = onDismissPopup,
            onRemoveEvent = { onRemoveEvent(item) },
        )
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
        EventBus.post(agentSetupRunEvent(event.agentId, event.agentName, command, windowId))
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
                    Text(text = label)
                }
            } else {
                secondaryButton(onClick = onClick) {
                    Text(text = label)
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
            Text(text = stringResource("event.update.download"))
        }
    }
}
