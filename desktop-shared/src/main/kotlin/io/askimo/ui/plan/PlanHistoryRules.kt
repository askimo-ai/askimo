/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus

internal val PLAN_HISTORY_MIN_WIDTH = 240.dp
internal val PLAN_HISTORY_MAX_WIDTH = 600.dp
internal val PLAN_HISTORY_COLLAPSED_WIDTH = 56.dp

private const val MAX_INPUT_PREVIEWS = 3
private const val MAX_PREVIEW_CHARS = 40
private const val MILLIS_PER_SECOND = 1_000
private val COMPLETED_COLOR = Color(0xFF4CAF50)

/** Width of the history panel after the resize handle moves by [dragDelta] (negative widens it). */
internal fun resizedPlanHistoryPanelWidth(current: Dp, dragDelta: Dp): Dp = (current - dragDelta).coerceIn(PLAN_HISTORY_MIN_WIDTH, PLAN_HISTORY_MAX_WIDTH)

/** The restore hint, followed by the run's token counts and duration when they are known. */
internal fun planHistoryTooltip(restoreLabel: String, execution: PlanExecution): String {
    val stats = planHistoryStats(execution)
    return if (stats.isEmpty()) restoreLabel else "$restoreLabel\n${stats.joinToString(" · ")}"
}

internal fun planHistoryStats(execution: PlanExecution): List<String> = listOfNotNull(
    execution.totalTokens?.let { "Tokens: ${LocalizationManager.formatNumber(it)}" },
    execution.totalInputTokens?.let { "In: ${LocalizationManager.formatNumber(it)}" },
    execution.totalOutputTokens?.let { "Out: ${LocalizationManager.formatNumber(it)}" },
    execution.totalDurationMs?.let { "Time: ${planHistoryDuration(it)}" },
)

internal fun planHistoryDuration(millis: Long): String = if (millis >= MILLIS_PER_SECOND) {
    "${"%.1f".format(LocalizationManager.getCurrentLocale(), millis / MILLIS_PER_SECOND.toDouble())}s"
} else {
    "${millis}ms"
}

internal fun planHistoryStatusLabel(status: PlanExecutionStatus): String = status.name.lowercase().replaceFirstChar { it.uppercase() }

/** "×N runs" once a run has been repeated, otherwise null. */
internal fun planHistoryRunsLabel(runCount: Int): String? = if (runCount > 1) "×$runCount runs" else null

/** One "key: value" line for each of the first inputs whose value is not blank, with long values cut. */
internal fun planHistoryInputPreviews(inputs: Map<String, String>): List<String> = inputs.entries.take(MAX_INPUT_PREVIEWS).mapNotNull { (key, value) ->
    val preview = value.trim().take(MAX_PREVIEW_CHARS).let { if (value.length > MAX_PREVIEW_CHARS) "$it…" else it }
    if (preview.isBlank()) null else "$key: $preview"
}

internal fun planHistoryStatusColor(
    status: PlanExecutionStatus,
    error: Color,
    outline: Color,
    idle: Color,
): Color = when (status) {
    PlanExecutionStatus.COMPLETED -> COMPLETED_COLOR
    PlanExecutionStatus.FAILED -> error
    PlanExecutionStatus.RUNNING -> outline
    PlanExecutionStatus.IDLE, PlanExecutionStatus.CANCELLED -> idle
}

/** A run can only be pinned for comparison when the panel supports it and the run produced output. */
internal fun planHistoryPinAction(execution: PlanExecution, onPin: ((PlanExecution) -> Unit)?): (() -> Unit)? = if (onPin != null && execution.output != null) {
    { onPin(execution) }
} else {
    null
}
