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
 * Fired when a file path in the terminal or an agent transcript link is activated.
 * The Agent view opens workspace files in its editor, with the caret on 1-based [line] when set,
 * selecting through [endLine] when that is set too, and with the file's Git changes (compared with
 * `HEAD`) when [shouldShowChanges] is set; the app shell handles other files.
 */
data class OpenFileInEditorEvent(
    val filePath: String,
    val line: Int? = null,
    val endLine: Int? = null,
    val shouldShowChanges: Boolean = false,
    override val windowId: String? = null,
    override val timestamp: Instant = Clock.System.now(),
    override val source: EventSource = EventSource.SYSTEM,
) : WindowTargetedEvent {
    override val type = EventType.INTERNAL

    override fun getDetails() = "Open file in editor: $filePath${line?.let { ":$it" }.orEmpty()}${endLine?.let { "-$it" }.orEmpty()}${if (shouldShowChanges) " (changes)" else ""}"
}
