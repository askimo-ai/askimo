/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity

internal object ToastConstants {
    const val MAX_VISIBLE_TOASTS = 3
    const val INFO_DURATION_MS = 5_000L
    const val SUCCESS_DURATION_MS = 5_000L
    const val WARNING_DURATION_MS = 8_000L
    const val ERROR_DURATION_MS = 10_000L
    const val TIMER_TICK_MS = 100L
    const val MAX_MESSAGE_LINES = 3
    const val SEVERITY_BORDER_ALPHA = 0.45f
    const val SEVERITY_BORDER_WIDTH_DP = 1
    const val SEVERITY_ACCENT_WIDTH_DP = 4

    val HOST_INSET = 16.dp
    val TOAST_GAP = 8.dp
    val TOAST_WIDTH = 380.dp
    val CARD_CORNER_RADIUS = 12.dp
    val ICON_SIZE = 20.dp
    val CLOSE_BUTTON_SIZE = 32.dp

    fun durationFor(severity: EventSeverity): Long = when (severity) {
        EventSeverity.INFO -> INFO_DURATION_MS
        EventSeverity.SUCCESS -> SUCCESS_DURATION_MS
        EventSeverity.WARNING -> WARNING_DURATION_MS
        EventSeverity.ERROR -> ERROR_DURATION_MS
    }
}
