/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import io.askimo.core.event.Event
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.AgentFailureOperation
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

/**
 * The i18n key of the title of [event], or `null` when the title is not a fixed text — the events that
 * name themselves ([ShellErrorEvent], [AgentFailureEvent], [UpdateAvailableEvent]) and the ones the card
 * does not know.
 */
internal fun notificationTitleKey(event: Event): String? = when (event) {
    is IndexingQueuedEvent -> "event.indexing.queued"
    is IndexingStartedEvent -> "event.indexing.started"
    is IndexingCompletedEvent -> "event.indexing.completed"
    is IndexingFailedEvent -> "event.indexing.failed"
    is FileRemovedFromIndexEvent -> "event.file.removed"
    is WhisperModelDownloadStartedEvent -> "event.whisper_download.started"
    is WhisperModelDownloadCompletedEvent -> "event.whisper_download.completed"
    is WhisperModelDownloadFailedEvent -> "event.whisper_download.failed"
    is LlamaBinaryDownloadStartedEvent -> "event.llama_download.binary.started"
    is LlamaBinaryDownloadCompletedEvent -> "event.llama_download.binary.completed"
    is LlamaBinaryDownloadFailedEvent -> "event.llama_download.binary.failed"
    is LlamaModelDownloadStartedEvent -> "event.llama_download.model.started"
    is LlamaModelDownloadCompletedEvent -> "event.llama_download.model.completed"
    is LlamaModelDownloadFailedEvent -> "event.llama_download.model.failed"
    else -> null
}

/** The i18n key of the title of [event]: signing in beats the operation that failed. */
internal fun agentFailureTitleKey(event: AgentFailureEvent): String = when {
    event.isAuthenticationRequired -> "event.agent.authentication.required"
    event.operation == AgentFailureOperation.SLASH_DISCOVERY -> "event.agent.discovery.failed"
    else -> "event.agent.run.failed"
}

/** What the event concerns, shown under the title: the container, Whisper tier, llama platform or model. */
internal fun notificationLabel(event: Event): String? = when (event) {
    is IndexingQueuedEvent -> event.containerName
    is IndexingStartedEvent -> event.containerName
    is IndexingCompletedEvent -> event.containerName
    is IndexingFailedEvent -> event.containerName
    is FileRemovedFromIndexEvent -> event.containerName
    is WhisperModelDownloadStartedEvent -> event.tierLabel
    is WhisperModelDownloadCompletedEvent -> event.tierLabel
    is WhisperModelDownloadFailedEvent -> event.tierLabel
    is LlamaBinaryDownloadStartedEvent -> event.platformLabel
    is LlamaBinaryDownloadCompletedEvent -> event.platformLabel
    is LlamaBinaryDownloadFailedEvent -> event.platformLabel
    is LlamaModelDownloadStartedEvent -> event.modelLabel
    is LlamaModelDownloadCompletedEvent -> event.modelLabel
    is LlamaModelDownloadFailedEvent -> event.modelLabel
    else -> null
}

/** The technical text a user can expand under [event]: the stack trace of a shell error or an indexing failure's message. */
internal fun notificationErrorDetail(event: Event): String? = when (event) {
    is ShellErrorEvent -> event.cause.stackTraceToString()
    is IndexingFailedEvent -> event.errorMessage
    else -> null
}

/** The command that sets up the failed agent, offered for any of its failures since not every setup problem is recognised. */
internal fun agentSetupCommand(event: Event): String? = (event as? AgentFailureEvent)?.configurationCommand

/** The "current → latest" version text of an update. */
internal fun updateVersionLabel(event: UpdateAvailableEvent): String = "v${event.currentVersion} → v${event.latestVersion}"
