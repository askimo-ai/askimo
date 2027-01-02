/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.event.Event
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
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.ui.common.preferences.AccountPreferences

private fun indexingNotificationId(containerId: String, containerType: IndexingContainerType): String = "indexing_${containerType}_$containerId"
private fun whisperDownloadNotificationId(tierName: String): String = "whisper_download_$tierName"
private fun llamaBinaryDownloadNotificationId(platformId: String): String = "llama_binary_download_$platformId"
private fun llamaModelDownloadNotificationId(fileName: String): String = "llama_model_download_$fileName"

/** Per-bell state; event routing and collection remain owned by the composable. */
internal class NotificationState {
    val events = mutableStateListOf<NotificationEventItem>()
    var isPopupVisible by mutableStateOf(false)
        private set
    var unreadCount by mutableStateOf(0)
        private set
    private var eventCounter = 0

    fun onUserEvent(event: Event) {
        if (event is AgentFailureEvent) {
            upsert(event.notificationId, event)
        } else {
            addUnique(event)
        }
        if (event is UpdateAvailableEvent && AccountPreferences.device().getDismissedUpdateVersion() != event.latestVersion) {
            isPopupVisible = true
        }
        if (event is ShellErrorEvent) isPopupVisible = true
    }

    fun onInternalEvent(event: Event) {
        if (!event.presentation.shouldShowNotification &&
            event !is LlamaBinaryDownloadCancelledEvent &&
            event !is LlamaModelDownloadCancelledEvent
        ) {
            return
        }

        when (event) {
            is IndexingQueuedEvent -> upsert(indexingNotificationId(event.containerId, event.containerType), event)
            is IndexingStartedEvent -> upsert(indexingNotificationId(event.containerId, event.containerType), event)
            is IndexingCompletedEvent -> upsert(indexingNotificationId(event.containerId, event.containerType), event)
            is IndexingFailedEvent -> upsertFailure(indexingNotificationId(event.containerId, event.containerType), event)
            is FileRemovedFromIndexEvent -> addUnique(event)
            is WhisperModelDownloadStartedEvent -> upsert(whisperDownloadNotificationId(event.tierName), event)
            is WhisperModelDownloadCompletedEvent -> upsert(whisperDownloadNotificationId(event.tierName), event)
            is WhisperModelDownloadFailedEvent -> upsertFailure(whisperDownloadNotificationId(event.tierName), event)
            is LlamaBinaryDownloadStartedEvent -> upsert(llamaBinaryDownloadNotificationId(event.platformId), event)
            is LlamaBinaryDownloadCompletedEvent -> upsert(llamaBinaryDownloadNotificationId(event.platformId), event)
            is LlamaBinaryDownloadFailedEvent -> upsertFailure(llamaBinaryDownloadNotificationId(event.platformId), event)
            is LlamaBinaryDownloadCancelledEvent -> removeById(llamaBinaryDownloadNotificationId(event.platformId))
            is LlamaModelDownloadStartedEvent -> upsert(llamaModelDownloadNotificationId(event.fileName), event)
            is LlamaModelDownloadCompletedEvent -> upsert(llamaModelDownloadNotificationId(event.fileName), event)
            is LlamaModelDownloadFailedEvent -> upsertFailure(llamaModelDownloadNotificationId(event.fileName), event)
            is LlamaModelDownloadCancelledEvent -> removeById(llamaModelDownloadNotificationId(event.fileName))
        }
    }

    fun togglePopup() {
        if (isPopupVisible) persistLatestUpdate()
        isPopupVisible = !isPopupVisible
    }

    fun dismissPopup() {
        isPopupVisible = false
        persistLatestUpdate()
    }

    fun closePopup() {
        isPopupVisible = false
    }

    fun removeEvent(item: NotificationEventItem) {
        events.remove(item)
        if (unreadCount > 0) unreadCount--
    }

    fun clear() {
        events.clear()
        unreadCount = 0
    }

    private fun persistLatestUpdate() {
        val latestUpdate = events.firstNotNullOfOrNull { it.event as? UpdateAvailableEvent }
        if (latestUpdate != null) {
            AccountPreferences.device().setDismissedUpdateVersion(latestUpdate.latestVersion)
        }
    }

    private fun upsert(id: String, event: Event) {
        val index = events.indexOfFirst { it.id == id }
        val item = NotificationEventItem(id, event)
        if (index >= 0) {
            events[index] = item
        } else {
            add(item)
        }
    }

    private fun upsertFailure(id: String, event: Event) {
        upsert(id, event)
        isPopupVisible = true
    }

    private fun addUnique(event: Event) {
        add(NotificationEventItem("${eventCounter++}_${event.timestamp.toEpochMilliseconds()}", event))
    }

    private fun add(item: NotificationEventItem) {
        events.add(0, item)
        unreadCount++
        while (events.size > 100) events.removeAt(events.lastIndex)
    }

    private fun removeById(id: String) {
        val index = events.indexOfFirst { it.id == id }
        if (index >= 0) events.removeAt(index)
    }
}
