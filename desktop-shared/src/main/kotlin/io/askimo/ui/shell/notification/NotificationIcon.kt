/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.ui.graphics.vector.ImageVector
import io.askimo.core.event.Event
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.FileRemovedFromIndexEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadCompletedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadFailedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadStartedEvent
import io.askimo.core.event.user.LlamaModelDownloadCompletedEvent
import io.askimo.core.event.user.LlamaModelDownloadFailedEvent
import io.askimo.core.event.user.LlamaModelDownloadStartedEvent
import io.askimo.core.event.user.WhisperModelDownloadCompletedEvent
import io.askimo.core.event.user.WhisperModelDownloadFailedEvent
import io.askimo.core.event.user.WhisperModelDownloadStartedEvent

/** The icon in front of a notification card's title. */
internal enum class NotificationIcon(val imageVector: ImageVector) {
    ERROR(Icons.Outlined.ErrorOutline),
    UPDATE(Icons.Outlined.SystemUpdate),
    QUEUED(Icons.Outlined.HourglassEmpty),
    IN_PROGRESS(Icons.Outlined.Sync),
    COMPLETED(Icons.Outlined.CheckCircleOutline),
    REMOVED(Icons.Outlined.DeleteOutline),
    ;

    /** Whether the icon turns, to show that work is going on. */
    val isSpinning: Boolean get() = this == IN_PROGRESS
}

/** The icon for [event], or `null` for events that get none. */
internal fun notificationIconFor(event: Event): NotificationIcon? = when (event) {
    is ShellErrorEvent,
    is AgentFailureEvent,
    is IndexingFailedEvent,
    is WhisperModelDownloadFailedEvent,
    is LlamaBinaryDownloadFailedEvent,
    is LlamaModelDownloadFailedEvent,
    -> NotificationIcon.ERROR

    is UpdateAvailableEvent -> NotificationIcon.UPDATE

    is IndexingQueuedEvent -> NotificationIcon.QUEUED

    is IndexingStartedEvent,
    is WhisperModelDownloadStartedEvent,
    is LlamaBinaryDownloadStartedEvent,
    is LlamaModelDownloadStartedEvent,
    -> NotificationIcon.IN_PROGRESS

    is IndexingCompletedEvent,
    is WhisperModelDownloadCompletedEvent,
    is LlamaBinaryDownloadCompletedEvent,
    is LlamaModelDownloadCompletedEvent,
    -> NotificationIcon.COMPLETED

    is FileRemovedFromIndexEvent -> NotificationIcon.REMOVED

    else -> null
}
