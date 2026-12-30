/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@AskimoTestHome
class PlanHistoryRulesTest {
    private val now = Instant.fromEpochMilliseconds(1_700_000_000_000)

    private fun execution(
        output: String? = null,
        totalTokens: Int? = null,
        totalInputTokens: Int? = null,
        totalOutputTokens: Int? = null,
        totalDurationMs: Long? = null,
    ) = PlanExecution(
        id = "e",
        planId = "p",
        planName = "Plan",
        output = output,
        totalTokens = totalTokens,
        totalInputTokens = totalInputTokens,
        totalOutputTokens = totalOutputTokens,
        totalDurationMs = totalDurationMs,
        createdAt = now,
        updatedAt = now,
    )

    // ── width ────────────────────────────────────────────────────────────────

    @Test
    fun `dragging left widens the panel and dragging right narrows it`() {
        assertEquals(350.dp, resizedPlanHistoryPanelWidth(300.dp, (-50).dp))
        assertEquals(250.dp, resizedPlanHistoryPanelWidth(300.dp, 50.dp))
    }

    @Test
    fun `the width never leaves its bounds`() {
        assertEquals(600.dp, resizedPlanHistoryPanelWidth(590.dp, (-500).dp))
        assertEquals(240.dp, resizedPlanHistoryPanelWidth(250.dp, 500.dp))
    }

    @Test
    fun `the bounds themselves are allowed`() {
        assertEquals(600.dp, resizedPlanHistoryPanelWidth(600.dp, 0.dp))
        assertEquals(240.dp, resizedPlanHistoryPanelWidth(240.dp, 0.dp))
    }

    // ── tooltip ──────────────────────────────────────────────────────────────

    @Test
    fun `the tooltip is only the restore hint when nothing is known about the run`() {
        assertEquals("Restore", planHistoryTooltip("Restore", execution()))
    }

    @Test
    fun `the tooltip lists the known figures in a fixed order`() {
        val run = execution(totalTokens = 1_500, totalInputTokens = 1_000, totalOutputTokens = 500, totalDurationMs = 2_500)

        val tokens = LocalizationManager.formatNumber(1_500)
        val input = LocalizationManager.formatNumber(1_000)
        val output = LocalizationManager.formatNumber(500)
        val seconds = "%.1f".format(LocalizationManager.getCurrentLocale(), 2.5)
        assertEquals("Restore\nTokens: $tokens · In: $input · Out: $output · Time: ${seconds}s", planHistoryTooltip("Restore", run))
    }

    @Test
    fun `figures that are unknown are left out`() {
        assertEquals(listOf("Out: 7"), planHistoryStats(execution(totalOutputTokens = 7)))
        assertEquals(listOf("Time: 5ms"), planHistoryStats(execution(totalDurationMs = 5)))
        assertEquals(emptyList<String>(), planHistoryStats(execution()))
    }

    @Test
    fun `a duration is in milliseconds below a second and in seconds from a second`() {
        assertEquals("0ms", planHistoryDuration(0))
        assertEquals("999ms", planHistoryDuration(999))
        val oneSecond = "%.1f".format(LocalizationManager.getCurrentLocale(), 1.0)
        assertEquals("${oneSecond}s", planHistoryDuration(1_000))
        val twoAndAHalf = "%.1f".format(LocalizationManager.getCurrentLocale(), 2.5)
        assertEquals("${twoAndAHalf}s", planHistoryDuration(2_500))
    }

    // ── labels ───────────────────────────────────────────────────────────────

    @Test
    fun `a status is shown by its capitalized name`() {
        assertEquals("Idle", planHistoryStatusLabel(PlanExecutionStatus.IDLE))
        assertEquals("Running", planHistoryStatusLabel(PlanExecutionStatus.RUNNING))
        assertEquals("Completed", planHistoryStatusLabel(PlanExecutionStatus.COMPLETED))
        assertEquals("Cancelled", planHistoryStatusLabel(PlanExecutionStatus.CANCELLED))
        assertEquals("Failed", planHistoryStatusLabel(PlanExecutionStatus.FAILED))
    }

    @Test
    fun `a run count is labelled only from the second run on`() {
        assertNull(planHistoryRunsLabel(0))
        assertNull(planHistoryRunsLabel(1))
        assertEquals("×2 runs", planHistoryRunsLabel(2))
        assertEquals("×12 runs", planHistoryRunsLabel(12))
    }

    // ── input previews ───────────────────────────────────────────────────────

    @Test
    fun `at most three inputs are previewed in order`() {
        val inputs = linkedMapOf("a" to "1", "b" to "2", "c" to "3", "d" to "4")

        assertEquals(listOf("a: 1", "b: 2", "c: 3"), planHistoryInputPreviews(inputs))
    }

    @Test
    fun `a blank value is skipped but still uses one of the three places`() {
        val inputs = linkedMapOf("a" to "  ", "b" to "2", "c" to "3", "d" to "4")

        assertEquals(listOf("b: 2", "c: 3"), planHistoryInputPreviews(inputs))
    }

    @Test
    fun `a value is trimmed and cut at forty characters with an ellipsis`() {
        val inputs = linkedMapOf("padded" to "  hi  ", "long" to "x".repeat(41), "exact" to "y".repeat(40))

        assertEquals(
            listOf("padded: hi", "long: ${"x".repeat(40)}…", "exact: ${"y".repeat(40)}"),
            planHistoryInputPreviews(inputs),
        )
    }

    @Test
    fun `no inputs give no previews`() {
        assertEquals(emptyList<String>(), planHistoryInputPreviews(emptyMap()))
    }

    // ── status color ─────────────────────────────────────────────────────────

    @Test
    fun `each status has its own dot color`() {
        val error = Color.Red
        val outline = Color.Blue
        val idle = Color.Gray

        assertEquals(Color(0xFF4CAF50), planHistoryStatusColor(PlanExecutionStatus.COMPLETED, error, outline, idle))
        assertEquals(error, planHistoryStatusColor(PlanExecutionStatus.FAILED, error, outline, idle))
        assertEquals(outline, planHistoryStatusColor(PlanExecutionStatus.RUNNING, error, outline, idle))
        assertEquals(idle, planHistoryStatusColor(PlanExecutionStatus.IDLE, error, outline, idle))
        assertEquals(idle, planHistoryStatusColor(PlanExecutionStatus.CANCELLED, error, outline, idle))
    }

    // ── pinning ──────────────────────────────────────────────────────────────

    @Test
    fun `a run with output can be pinned and pins itself`() {
        val pinned = mutableListOf<PlanExecution>()
        val run = execution(output = "result")

        val action = planHistoryPinAction(run) { pinned += it }

        assertNotNull(action)
        action!!()
        assertEquals(listOf(run), pinned)
    }

    @Test
    fun `a run without output cannot be pinned`() {
        assertNull(planHistoryPinAction(execution(output = null)) {})
    }

    @Test
    fun `nothing can be pinned without a pin handler`() {
        assertNull(planHistoryPinAction(execution(output = "result"), null))
    }
}
