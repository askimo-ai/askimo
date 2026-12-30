/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.event.internal

import io.askimo.core.event.EventSource
import io.askimo.core.event.EventType
import io.askimo.core.event.WindowTargetedEvent
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Emitted when a component requests the UI to navigate to the provider settings wizard.
 */
data class NavigateToProviderSettingsEvent(
    override val windowId: String? = null,
    override val timestamp: Instant = Clock.System.now(),
    override val source: EventSource = EventSource.SYSTEM,
) : WindowTargetedEvent {
    override val type = EventType.INTERNAL
    override fun getDetails(): String = "Navigate to provider settings requested"
}
