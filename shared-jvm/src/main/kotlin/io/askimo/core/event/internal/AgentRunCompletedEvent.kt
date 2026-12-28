/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.event.internal

import io.askimo.core.event.EventSource
import io.askimo.core.event.EventType
import io.askimo.core.event.WorkspaceTargetedEvent
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Emitted when an agent run completes and is persisted to history.
 * Observers listening to this event (e.g., AgentsViewModel's history panel) will be notified
 * regardless of when they attached, preventing stale callback issues when ViewModels survive
 * navigation and observers change.
 *
 * @property workspaceId The workspace where the run completed
 * @property timestamp When the event occurred.
 * @property source Event source/category for filtering.
 */
data class AgentRunCompletedEvent(
    override val workspaceId: String,
    override val timestamp: Instant = Clock.System.now(),
    override val source: EventSource = EventSource.SYSTEM,
) : WorkspaceTargetedEvent {
    override val type = EventType.INTERNAL

    override fun getDetails() = "Agent run completed in workspace $workspaceId"
}
