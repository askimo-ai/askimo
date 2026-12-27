/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

internal fun agentPickerStatus(isRunning: Boolean, fallbackStatus: String): String = if (isRunning) "" else fallbackStatus

internal fun agentRunningBadgeAlpha(isRunning: Boolean, pulseAlpha: Float): Float = if (isRunning) pulseAlpha else 1f
