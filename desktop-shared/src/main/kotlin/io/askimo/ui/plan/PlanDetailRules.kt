/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanInput
import io.askimo.core.plan.domain.PlanScope

private const val SCROLLED_AWAY_THRESHOLD = 100
private const val MAX_DOT_COUNT = 3
private const val SECONDS_PER_MINUTE = 60

/** Characters revealed per tick during the simulated-streaming animation. */
internal const val STREAM_CHUNK_SIZE = 12

internal const val STREAM_CURSOR = "▍"

internal enum class PlanInputKind { TOGGLE, MULTILINE, NUMBER, TEXT }

/** The view stops following new output once it is scrolled this far (in pixels) above the bottom. */
internal fun hasScrolledAwayFromBottom(maxValue: Int, value: Int): Boolean = maxValue - value > SCROLLED_AWAY_THRESHOLD

internal fun canEditPlan(plan: PlanDef): Boolean = !plan.isBuiltIn && plan.scope != PlanScope.TEAM

/** Plans that cannot be edited in place are offered for duplication instead. */
internal fun canDuplicatePlan(plan: PlanDef): Boolean = plan.isBuiltIn || plan.scope == PlanScope.TEAM

/** "1. first" and so on, one line per step. */
internal fun stepsOverviewTooltip(stepIds: Collection<String>): String = stepIds.mapIndexed { index, stepId -> "${index + 1}. $stepId" }.joinToString("\n")

internal fun stepsOverviewTitle(prefix: String, count: Int, singular: String, plural: String): String = "$prefix ($count ${if (count == 1) singular else plural})"

/** A finished or failed run can be cleared, a running one cannot. */
internal fun canClearResult(
    isRunning: Boolean,
    runResult: PlanRunResult?,
    runError: String?,
    stepProgress: List<PlanStepEvent>,
): Boolean = !isRunning && (runResult != null || runError != null || stepProgress.isNotEmpty())

/** The step whose output the result already shows, so the progress list does not repeat it. */
internal fun lastCompletedStepName(hasResult: Boolean, stepProgress: List<PlanStepEvent>): String? = if (hasResult) {
    stepProgress.filterIsInstance<PlanStepEvent.Completed>().lastOrNull()?.stepName
} else {
    null
}

/** The pinned result when it is a different run than the current one, so the two can be compared. */
internal fun comparisonPinnedResult(current: PlanRunResult, pinned: PlanRunResult?): PlanRunResult? = pinned?.takeIf { it.executionId != current.executionId }

/** The latest event of each step in order of first appearance; a Started event never replaces an earlier one. */
internal fun orderedStepEvents(steps: List<PlanStepEvent>): List<PlanStepEvent> {
    val ordered = linkedMapOf<String, PlanStepEvent>()
    steps.forEach { event ->
        if (ordered[event.stepName] == null || event !is PlanStepEvent.Started) {
            ordered[event.stepName] = event
        }
    }
    return ordered.values.toList()
}

/** The output of a completed step that can be shown and copied; null when there is none. */
internal fun copyableStepOutput(event: PlanStepEvent): String? {
    val output = (event as? PlanStepEvent.Completed)?.output ?: return null
    return output.toString().trim().takeIf { it.isNotBlank() }
}

internal fun stepFailureMessage(error: Throwable): String = error.message ?: error.javaClass.simpleName

/** " (1m 5s)", " (5s)", or nothing before the first second has passed. */
internal fun stepElapsedLabel(elapsedSeconds: Long): String {
    if (elapsedSeconds <= 0) return ""
    val minutes = elapsedSeconds / SECONDS_PER_MINUTE
    val seconds = elapsedSeconds % SECONDS_PER_MINUTE
    return " (${if (minutes > 0) "${minutes}m " else ""}${seconds}s)"
}

/** Cycles 1, 2, 3, 1, … */
internal fun nextDotCount(current: Int): Int = if (current >= MAX_DOT_COUNT) 1 else current + 1

internal fun stepRunningLabel(running: String, elapsedSeconds: Long, dotCount: Int): String = running + stepElapsedLabel(elapsedSeconds) + ".".repeat(dotCount)

internal fun nextDisplayedLength(current: Int, total: Int): Int = minOf(current + STREAM_CHUNK_SIZE, total)

/** The part of [output] revealed so far, followed by a cursor while more is still to come. */
internal fun streamingMarkdown(output: String, displayedLength: Int): String = if (displayedLength >= output.length) output else "${output.take(displayedLength)}$STREAM_CURSOR"

internal fun planInputKind(type: String): PlanInputKind = when (type) {
    "toggle" -> PlanInputKind.TOGGLE
    "multiline" -> PlanInputKind.MULTILINE
    "number" -> PlanInputKind.NUMBER
    else -> PlanInputKind.TEXT
}

/** The input's label, with an asterisk when it is required. */
internal fun planInputLabel(input: PlanInput): String = input.label + if (input.isRequired) " *" else ""

internal fun isToggleOn(value: String): Boolean = value.lowercase() == "true"
