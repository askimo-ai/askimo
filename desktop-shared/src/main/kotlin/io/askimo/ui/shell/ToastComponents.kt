/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.EventSeverity
import io.askimo.core.event.EventText
import io.askimo.core.event.EventToastContent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.shell.state.LocalAgentWindowController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun toastHost(modifier: Modifier = Modifier) {
    val queue = remember { ToastQueue() }
    var snapshot by remember { mutableStateOf(queue.snapshot()) }
    val windowId = LocalAskimoWindowId.current
    val windowController = LocalAgentWindowController.current

    LaunchedEffect(Unit) {
        merge(EventBus.userEvents, EventBus.internalEvents, EventBus.errorEvents)
            .filter { windowController?.presents(windowId, it) != false }
            .collect { event ->
                val content = if (event.presentation.shouldShowToast) event.toastContent else null
                if (content != null) {
                    queue.enqueue(content.copy(severity = event.severity))
                    snapshot = queue.snapshot()
                }
            }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(ToastConstants.HOST_INSET)
                .widthIn(max = ToastConstants.TOAST_WIDTH),
            verticalArrangement = Arrangement.spacedBy(ToastConstants.TOAST_GAP),
        ) {
            snapshot.visible.forEach { content ->
                toastCard(
                    content = content,
                    onDismiss = {
                        queue.dismiss(content.id)
                        snapshot = queue.snapshot()
                    },
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
private fun toastCard(
    content: EventToastContent,
    onDismiss: () -> Unit,
) {
    val windowId = LocalAskimoWindowId.current.value
    var isHovered by remember(content.id) { mutableStateOf(false) }
    val durationMs = content.duration?.inWholeMilliseconds ?: ToastConstants.durationFor(content.severity)
    var remainingMs by remember(content.id) { mutableStateOf(durationMs.coerceAtLeast(0L)) }

    LaunchedEffect(content.id, isHovered) {
        while (remainingMs > 0L) {
            delay(minOf(ToastConstants.TIMER_TICK_MS, remainingMs).milliseconds)
            if (!isHovered) {
                remainingMs = (remainingMs - ToastConstants.TIMER_TICK_MS).coerceAtLeast(0L)
            }
        }
        if (!isHovered) onDismiss()
    }

    val accentColor = AppColors.eventSeverityAccentColor(content.severity)
    val icon = when (content.severity) {
        EventSeverity.INFO -> Icons.Outlined.Info
        EventSeverity.SUCCESS -> Icons.Outlined.CheckCircleOutline
        EventSeverity.WARNING -> Icons.Filled.Warning
        EventSeverity.ERROR -> Icons.Outlined.ErrorOutline
    }

    severityCard(
        severity = content.severity,
        modifier = Modifier
            .fillMaxWidth()
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier
                        .padding(top = Spacing.micro)
                        .size(ToastConstants.ICON_SIZE),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = localizedText(content.title),
                        style = AppTextStyles.fieldLabel,
                        color = accentColor,
                    )
                    Text(
                        text = localizedText(content.message),
                        style = AppTextStyles.body,
                        maxLines = ToastConstants.MAX_MESSAGE_LINES,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(ToastConstants.CLOSE_BUTTON_SIZE),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource("event.toast.dismiss"),
                        modifier = Modifier.size(ToastConstants.ICON_SIZE),
                    )
                }
            }

            content.action?.let { action ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    themedTooltip(text = action.tooltip.orEmpty()) {
                        TextButton(
                            onClick = {
                                EventBus.post(action.event.targeting(windowId))
                                onDismiss()
                            },
                            contentPadding = PaddingValues(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                        ) {
                            Text(
                                text = localizedText(action.label),
                                style = AppTextStyles.fieldLabel,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun localizedText(text: EventText): String = stringResource(text.key, *text.arguments.toTypedArray())

/** Tags an untargeted toast action with the window it was clicked in, so it runs there. */
private fun Event.targeting(windowId: String): Event = if (this is RunCodeEvent && this.windowId == null) copy(windowId = windowId) else this
