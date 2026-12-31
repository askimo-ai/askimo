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
 * Emitted when the user runs a code block or starts agent setup in the terminal.
 *
 * @property code          The source code / script to run.
 * @property language      The fence language tag (e.g. "bash", "sh").
 * @property canExecute  When true the terminal will submit the command immediately.
 *                         When false (default) the command is only pasted into the
 *                         terminal input so the user can review it before pressing Enter.
 * @property windowId      The window whose terminal runs the code; null means the main window.
 * @property terminalTitle When set, the code runs in a new terminal tab with this title instead of
 *                         the selected tab.
 * @property timestamp     When the event occurred.
 * @property source        Event source/category for filtering.
 * @property setupAgentId  The agent whose setup the user requested, or null for ordinary code.
 */
data class RunCodeEvent(
    val code: String,
    val language: String,
    val canExecute: Boolean = false,
    override val windowId: String? = null,
    val terminalTitle: String? = null,
    override val timestamp: Instant = Clock.System.now(),
    override val source: EventSource = EventSource.SYSTEM,
    val setupAgentId: String? = null,
) : WindowTargetedEvent {
    override val type = EventType.INTERNAL

    override fun getDetails() = "Run $language code (autoExecute=$canExecute)"
}
