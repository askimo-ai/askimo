/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.PlanInputChannel
import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanInput
import io.askimo.core.plan.domain.PlanScope
import io.askimo.core.plan.domain.PlanStep
import io.askimo.core.plan.domain.WorkflowNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.time.Clock

class PlanDetailRulesTest {
    private fun plan(isBuiltIn: Boolean = false, scope: PlanScope = PlanScope.PERSONAL) = PlanDef(
        id = "p",
        name = "Plan",
        steps = mapOf("s1" to PlanStep(id = "s1", message = "hi")),
        workflow = WorkflowNode.Step("s1"),
        isBuiltIn = isBuiltIn,
        scope = scope,
    )

    private fun started(step: String) = PlanStepEvent.Started(planId = "p", stepName = step, executionId = "e", timestamp = Clock.System.now())

    private fun completed(step: String, output: Any? = "out") = PlanStepEvent.Completed(planId = "p", stepName = step, executionId = "e", output = output)

    private fun failed(step: String) = PlanStepEvent.Failed(planId = "p", stepName = step, executionId = "e", error = IllegalStateException("boom"))

    private fun waiting(step: String) = PlanStepEvent.WaitingForInput(planId = "p", stepName = step, executionId = "e", question = "q", inputKey = "k", channel = PlanInputChannel())

    @Nested
    inner class Scrolling {
        @Test
        fun `a view within the threshold of the bottom is not scrolled away`() {
            assertFalse(hasScrolledAwayFromBottom(maxValue = 1_000, value = 1_000))
            assertFalse(hasScrolledAwayFromBottom(maxValue = 1_000, value = 900))
        }

        @Test
        fun `a view more than the threshold above the bottom is scrolled away`() {
            assertTrue(hasScrolledAwayFromBottom(maxValue = 1_000, value = 899))
            assertTrue(hasScrolledAwayFromBottom(maxValue = 1_000, value = 0))
        }
    }

    @Nested
    inner class HeaderActions {
        @Test
        fun `a personal plan can be edited and not duplicated`() {
            val personal = plan()

            assertTrue(canEditPlan(personal))
            assertFalse(canDuplicatePlan(personal))
        }

        @Test
        fun `a built-in plan can be duplicated and not edited`() {
            val builtIn = plan(isBuiltIn = true)

            assertFalse(canEditPlan(builtIn))
            assertTrue(canDuplicatePlan(builtIn))
        }

        @Test
        fun `a team plan can be duplicated and not edited`() {
            val team = plan(scope = PlanScope.TEAM)

            assertFalse(canEditPlan(team))
            assertTrue(canDuplicatePlan(team))
        }

        @Test
        fun `a built-in team plan is duplicated only`() {
            val both = plan(isBuiltIn = true, scope = PlanScope.TEAM)

            assertFalse(canEditPlan(both))
            assertTrue(canDuplicatePlan(both))
        }
    }

    @Nested
    inner class StepsOverview {
        @Test
        fun `the tooltip numbers the steps one per line`() {
            assertEquals("1. fetch\n2. summarize\n3. send", stepsOverviewTooltip(listOf("fetch", "summarize", "send")))
        }

        @Test
        fun `the tooltip of no steps is empty`() {
            assertEquals("", stepsOverviewTooltip(emptyList()))
        }

        @Test
        fun `the title counts one step in the singular`() {
            assertEquals("How it works (1 step)", stepsOverviewTitle("How it works", 1, "step", "steps"))
        }

        @Test
        fun `the title counts other numbers in the plural`() {
            assertEquals("How it works (3 steps)", stepsOverviewTitle("How it works", 3, "step", "steps"))
            assertEquals("How it works (0 steps)", stepsOverviewTitle("How it works", 0, "step", "steps"))
        }
    }

    @Nested
    inner class Clearing {
        private val result = PlanRunResult(executionId = "e", output = "o")

        @Test
        fun `nothing can be cleared before anything ran`() {
            assertFalse(canClearResult(isRunning = false, runResult = null, runError = null, stepProgress = emptyList()))
        }

        @Test
        fun `a result an error or progress can each be cleared`() {
            assertTrue(canClearResult(false, result, null, emptyList()))
            assertTrue(canClearResult(false, null, "failed", emptyList()))
            assertTrue(canClearResult(false, null, null, listOf(started("s1"))))
        }

        @Test
        fun `nothing can be cleared while a run is in progress`() {
            assertFalse(canClearResult(true, result, "failed", listOf(started("s1"))))
        }
    }

    @Nested
    inner class StepEvents {
        @Test
        fun `the last completed step is only named once there is a result`() {
            val steps = listOf(completed("a"), completed("b"), started("c"))

            assertEquals("b", lastCompletedStepName(hasResult = true, stepProgress = steps))
            assertNull(lastCompletedStepName(hasResult = false, stepProgress = steps))
        }

        @Test
        fun `no step is named when none completed`() {
            assertNull(lastCompletedStepName(hasResult = true, stepProgress = listOf(started("a"), failed("b"))))
        }

        @Test
        fun `each step keeps its latest event in order of first appearance`() {
            val first = started("a")
            val second = started("b")
            val firstDone = completed("a")

            assertEquals(listOf(firstDone, second), orderedStepEvents(listOf(first, second, firstDone)))
        }

        @Test
        fun `a started event does not replace an earlier one`() {
            val running = started("a")
            val done = completed("a")

            assertEquals(listOf(done), orderedStepEvents(listOf(done, running)))
            assertSame(running, orderedStepEvents(listOf(running, started("a"))).single())
        }

        @Test
        fun `a failure replaces a started event and keeps its position`() {
            val failure = failed("b")

            val ordered = orderedStepEvents(listOf(started("a"), started("b"), failure))

            assertEquals(listOf("a", "b"), ordered.map { it.stepName })
            assertSame(failure, ordered.last())
        }

        @Test
        fun `a completed step offers its trimmed output`() {
            assertEquals("hello", copyableStepOutput(completed("a", "  hello \n")))
            assertEquals("42", copyableStepOutput(completed("a", 42)))
        }

        @Test
        fun `a blank or missing output is not copyable`() {
            assertNull(copyableStepOutput(completed("a", "  \n")))
            assertNull(copyableStepOutput(completed("a", null)))
        }

        @Test
        fun `only a completed step has output to copy`() {
            assertNull(copyableStepOutput(started("a")))
            assertNull(copyableStepOutput(failed("a")))
            assertNull(copyableStepOutput(waiting("a")))
        }

        @Test
        fun `a failure shows its message or else its class name`() {
            assertEquals("boom", stepFailureMessage(IllegalStateException("boom")))
            assertEquals("IllegalStateException", stepFailureMessage(IllegalStateException()))
        }
    }

    @Nested
    inner class RunningLabel {
        @Test
        fun `no time is shown before the first second`() {
            assertEquals("", stepElapsedLabel(0))
            assertEquals("", stepElapsedLabel(-3))
        }

        @Test
        fun `seconds are shown alone under a minute`() {
            assertEquals(" (1s)", stepElapsedLabel(1))
            assertEquals(" (59s)", stepElapsedLabel(59))
        }

        @Test
        fun `minutes are shown with the remaining seconds`() {
            assertEquals(" (1m 0s)", stepElapsedLabel(60))
            assertEquals(" (1m 5s)", stepElapsedLabel(65))
            assertEquals(" (61m 1s)", stepElapsedLabel(3_661))
        }

        @Test
        fun `the dots cycle from one to three`() {
            assertEquals(2, nextDotCount(1))
            assertEquals(3, nextDotCount(2))
            assertEquals(1, nextDotCount(3))
            assertEquals(1, nextDotCount(4))
        }

        @Test
        fun `the label joins the text the elapsed time and the dots`() {
            assertEquals("Running.", stepRunningLabel("Running", 0, 1))
            assertEquals("Running (1m 5s)...", stepRunningLabel("Running", 65, 3))
        }
    }

    @Nested
    inner class Streaming {
        @Test
        fun `the reveal advances by a chunk`() {
            assertEquals(STREAM_CHUNK_SIZE, nextDisplayedLength(0, 100))
            assertEquals(2 * STREAM_CHUNK_SIZE, nextDisplayedLength(STREAM_CHUNK_SIZE, 100))
        }

        @Test
        fun `the reveal stops at the end of the output`() {
            assertEquals(5, nextDisplayedLength(0, 5))
            assertEquals(100, nextDisplayedLength(95, 100))
        }

        @Test
        fun `a partly revealed output ends with the cursor`() {
            assertEquals("hel$STREAM_CURSOR", streamingMarkdown("hello", 3))
            assertEquals(STREAM_CURSOR, streamingMarkdown("hello", 0))
        }

        @Test
        fun `a fully revealed output has no cursor`() {
            assertEquals("hello", streamingMarkdown("hello", 5))
            assertEquals("hello", streamingMarkdown("hello", 9))
            assertEquals("", streamingMarkdown("", 0))
        }
    }

    @Nested
    inner class Comparison {
        private val current = PlanRunResult(executionId = "now", output = "o")

        @Test
        fun `a pinned run other than the current one is compared`() {
            val pinned = PlanRunResult(executionId = "before", output = "p")

            assertSame(pinned, comparisonPinnedResult(current, pinned))
        }

        @Test
        fun `the current run pinned against itself is not compared`() {
            assertNull(comparisonPinnedResult(current, PlanRunResult(executionId = "now", output = "o")))
        }

        @Test
        fun `nothing pinned means nothing compared`() {
            assertNull(comparisonPinnedResult(current, null))
        }
    }

    @Nested
    inner class Inputs {
        private fun input(type: String = "text", label: String = "Topic", required: Boolean = false) = PlanInput(key = "k", label = label, type = type, isRequired = required)

        @Test
        fun `the type selects the kind of field`() {
            assertEquals(PlanInputKind.TOGGLE, planInputKind("toggle"))
            assertEquals(PlanInputKind.MULTILINE, planInputKind("multiline"))
            assertEquals(PlanInputKind.NUMBER, planInputKind("number"))
            assertEquals(PlanInputKind.TEXT, planInputKind("text"))
        }

        @Test
        fun `other types are plain text fields`() {
            listOf("select", "file", "folder", "url", "", "Toggle", "unknown").forEach {
                assertEquals(PlanInputKind.TEXT, planInputKind(it), it)
            }
        }

        @Test
        fun `a required input has an asterisk after its label`() {
            assertEquals("Topic *", planInputLabel(input(required = true)))
            assertEquals("Topic", planInputLabel(input(required = false)))
        }

        @Test
        fun `a toggle is on for true in any case`() {
            assertTrue(isToggleOn("true"))
            assertTrue(isToggleOn("TRUE"))
            assertTrue(isToggleOn("True"))
        }

        @Test
        fun `a toggle is off for anything else`() {
            assertFalse(isToggleOn("false"))
            assertFalse(isToggleOn(""))
            assertFalse(isToggleOn("yes"))
            assertFalse(isToggleOn(" true"))
        }
    }
}
