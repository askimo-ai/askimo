/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.event.EventBus
import io.askimo.core.plan.PlanInputChannel
import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanService
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanInput
import io.askimo.core.plan.domain.PlanStep
import io.askimo.core.plan.domain.WorkflowNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PlansViewModelRunPlanTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val planService: PlanService = mock()
    private val vm = PlansViewModel(scope = scope, planService = planService)

    @AfterEach
    fun stopScope() {
        scope.cancel()
    }

    private fun plan(id: String = "p", vararg inputs: PlanInput) = PlanDef(
        id = id,
        name = "Plan $id",
        inputs = inputs.toList(),
        steps = mapOf("s" to PlanStep(id = "s", message = "hi")),
        workflow = WorkflowNode.Step("s"),
    )

    private fun awaitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out waiting for $message" }
            Thread.sleep(10)
        }
    }

    private fun awaitIdle() {
        awaitUntil("the run to finish") { !vm.isRunning }
    }

    private fun stubRun(result: Result<PlanRunResult>) {
        whenever(planService.run(any(), any())).thenReturn(result)
    }

    // A function returning kotlin.Result is compiled to return the unwrapped value, so an Answer must
    // hand back the payload itself rather than a boxed Result.
    private fun stubRunBlocking(release: CountDownLatch, result: Result<PlanRunResult>) {
        whenever(planService.run(any(), any())).thenAnswer {
            release.await(30, TimeUnit.SECONDS)
            result.getOrThrow()
        }
    }

    private fun startRun(plan: PlanDef) {
        vm.selectPlan(plan)
        vm.runPlan()
    }

    /** Lets the run's step-event collector subscribe before anything is emitted. */
    private fun awaitRunStarted() {
        awaitUntil("the run to start") { vm.isRunning }
        Thread.sleep(300)
    }

    private fun emit(event: PlanStepEvent) = runBlocking { EventBus.emit(event) }

    private fun started(executionId: String, step: String = "s") = PlanStepEvent.Started(planId = "p", stepName = step, executionId = executionId)

    private fun completed(executionId: String, step: String = "s") = PlanStepEvent.Completed(planId = "p", stepName = step, executionId = executionId, output = "out")

    // ── validation ───────────────────────────────────────────────────────────

    @Test
    fun `does nothing without a selected plan`() {
        vm.runPlan()

        Thread.sleep(200)
        assertFalse(vm.isRunning)
        verify(planService, never()).run(any(), any())
    }

    @Test
    fun `blank required input is reported and the run does not start`() {
        vm.selectPlan(plan("p", PlanInput(key = "topic", label = "Topic", isRequired = true)))

        vm.runPlan()

        assertEquals(mapOf("topic" to "Topic is required"), vm.inputErrors)
        Thread.sleep(200)
        assertFalse(vm.isRunning)
        verify(planService, never()).run(any(), any())
    }

    @Test
    fun `whitespace only required input counts as blank`() {
        vm.selectPlan(plan("p", PlanInput(key = "topic", label = "Topic", isRequired = true)))
        vm.updateInput("topic", "   ")

        vm.runPlan()

        assertEquals(mapOf("topic" to "Topic is required"), vm.inputErrors)
    }

    @Test
    fun `non numeric number input is reported and the run does not start`() {
        vm.selectPlan(plan("p", PlanInput(key = "count", label = "Count", type = "number")))
        vm.updateInput("count", "abc")
        vm.runPlan()

        assertEquals(mapOf("count" to "Count must be a number"), vm.inputErrors)
        Thread.sleep(200)
        verify(planService, never()).run(any(), any())
    }

    @Test
    fun `a required number input that is blank is reported as required not as a bad number`() {
        vm.selectPlan(plan("p", PlanInput(key = "count", label = "Count", type = "number", isRequired = true)))

        vm.runPlan()

        assertEquals(mapOf("count" to "Count is required"), vm.inputErrors)
    }

    @Test
    fun `every invalid input is reported together`() {
        vm.selectPlan(
            plan(
                "p",
                PlanInput(key = "topic", label = "Topic", isRequired = true),
                PlanInput(key = "count", label = "Count", type = "number"),
                PlanInput(key = "note", label = "Note"),
            ),
        )
        vm.updateInput("count", "x1")

        vm.runPlan()

        assertEquals(mapOf("topic" to "Topic is required", "count" to "Count must be a number"), vm.inputErrors)
    }

    @Test
    fun `blank optional number input and valid decimals pass validation`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        vm.selectPlan(
            plan(
                "p",
                PlanInput(key = "a", label = "A", type = "number"),
                PlanInput(key = "b", label = "B", type = "number"),
            ),
        )
        vm.updateInput("b", "3.5")

        vm.runPlan()

        awaitUntil("the result") { vm.runResult != null }
        assertEquals(emptyMap<String, String>(), vm.inputErrors)
    }

    @Test
    fun `a rerun replaces earlier input errors`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        vm.selectPlan(plan("p", PlanInput(key = "topic", label = "Topic", isRequired = true)))
        vm.runPlan()
        assertEquals(mapOf("topic" to "Topic is required"), vm.inputErrors)

        vm.updateInput("topic", "kotlin")
        vm.runPlan()

        awaitUntil("the result") { vm.runResult != null }
    }

    // ── execution ────────────────────────────────────────────────────────────

    @Test
    fun `runs the selected plan with the current input values`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        vm.selectPlan(plan("p", PlanInput(key = "topic", label = "Topic", default = "dflt"), PlanInput(key = "tone", label = "Tone")))
        vm.updateInput("tone", "formal")

        vm.runPlan()

        awaitUntil("the result") { vm.runResult != null }
        verify(planService).run("p", mapOf("topic" to "dflt", "tone" to "formal"))
    }

    @Test
    fun `marks the run as in flight and clears the previous error while it runs`() {
        stubRun(Result.failure(IllegalStateException("boom")))
        startRun(plan())
        awaitUntil("the error") { vm.runError == "boom" }
        awaitIdle()

        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        vm.runPlan()

        awaitUntil("the run to start") { vm.isRunning }
        assertNull(vm.runError)
        assertEquals(emptyList<PlanStepEvent>(), vm.stepProgress)
        release.countDown()
        awaitIdle()
    }

    @Test
    fun `a successful run exposes the result and clears the running state`() {
        stubRun(Result.success(PlanRunResult("e1", "final answer")))

        startRun(plan())

        awaitUntil("the result") { vm.runResult != null }
        awaitIdle()
        assertEquals(PlanRunResult("e1", "final answer"), vm.runResult)
        assertNull(vm.runError)
        assertNull(vm.pendingQuestion)
        assertEquals("", vm.pendingAnswerText)
    }

    @Test
    fun `token and duration totals come from the saved execution`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        whenever(planService.getExecution("e1")).thenReturn(
            PlanExecution(id = "e1", planId = "p", planName = "Plan p", totalInputTokens = 11, totalOutputTokens = 22, totalTokens = 33, totalDurationMs = 4_400L),
        )

        startRun(plan())

        awaitUntil("the totals") { vm.planTotalTokens != null }
        assertEquals(11, vm.planTotalInputTokens)
        assertEquals(22, vm.planTotalOutputTokens)
        assertEquals(33, vm.planTotalTokens)
        assertEquals(4_400L, vm.planTotalDurationMs)
    }

    @Test
    fun `totals stay empty when the execution was not persisted`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        whenever(planService.getExecution("e1")).thenReturn(null)

        startRun(plan())

        awaitUntil("the result") { vm.runResult != null }
        awaitIdle()
        assertNull(vm.planTotalInputTokens)
        assertNull(vm.planTotalOutputTokens)
        assertNull(vm.planTotalTokens)
        assertNull(vm.planTotalDurationMs)
    }

    @Test
    fun `the history is reloaded after a run`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        val saved = PlanExecution(id = "e1", planId = "p", planName = "Plan p")
        whenever(planService.getExecutions("p")).thenReturn(listOf(saved))

        startRun(plan())

        verify(planService, timeout(30_000).times(2)).getExecutions("p")
        awaitUntil("executions") { vm.executions == listOf(saved) }
    }

    @Test
    fun `a failed run reports its message`() {
        stubRun(Result.failure(IllegalArgumentException("plan exploded")))

        startRun(plan())

        awaitUntil("the error") { vm.runError != null }
        awaitIdle()
        assertEquals("plan exploded", vm.runError)
        assertNull(vm.runResult)
    }

    @Test
    fun `a failed run without a message falls back to a generic one`() {
        stubRun(Result.failure(RuntimeException()))

        startRun(plan())

        awaitUntil("the error") { vm.runError != null }
        assertEquals("Plan failed", vm.runError)
    }

    @Test
    fun `an exception thrown by the service is reported`() {
        whenever(planService.run(any(), any())).thenThrow(IllegalStateException("service down"))

        startRun(plan())

        awaitUntil("the error") { vm.runError != null }
        awaitIdle()
        assertEquals("service down", vm.runError)
        assertNull(vm.runResult)
    }

    @Test
    fun `an exception without a message falls back to a generic one`() {
        whenever(planService.run(any(), any())).thenThrow(IllegalStateException())

        startRun(plan())

        awaitUntil("the error") { vm.runError != null }
        assertEquals("Unexpected error", vm.runError)
    }

    @Test
    fun `the running flag is cleared after a failure`() {
        whenever(planService.run(any(), any())).thenThrow(IllegalStateException("x"))

        startRun(plan())

        awaitUntil("the error") { vm.runError != null }
        awaitIdle()
        assertFalse(vm.isRunning)
    }

    // ── step progress ────────────────────────────────────────────────────────

    @Test
    fun `step events are collected while the run is in flight`() {
        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        startRun(plan())
        awaitRunStarted()

        val first = started("e1")
        val second = completed("e1")
        emit(first)
        emit(second)

        awaitUntil("both events") { vm.stepProgress.size == 2 }
        assertEquals(listOf<PlanStepEvent>(first, second), vm.stepProgress)
        release.countDown()
        awaitIdle()
    }

    @Test
    fun `events from other executions are ignored once the active one is known`() {
        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        startRun(plan())
        awaitRunStarted()

        val own = started("e1")
        val foreign = started("other", step = "x")
        val ownLater = completed("e1")
        emit(own)
        awaitUntil("the first event") { vm.stepProgress.size == 1 }
        emit(foreign)
        emit(ownLater)

        awaitUntil("the later event") { vm.stepProgress.size == 2 }
        assertEquals(listOf<PlanStepEvent>(own, ownLater), vm.stepProgress)
        release.countDown()
        awaitIdle()
    }

    @Test
    fun `a question event is surfaced for the user`() {
        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        startRun(plan())
        awaitRunStarted()

        val question = PlanStepEvent.WaitingForInput(
            planId = "p",
            stepName = "ask",
            executionId = "e1",
            question = "Which one?",
            inputKey = "ask",
            channel = PlanInputChannel(),
        )
        emit(question)

        awaitUntil("the question") { vm.pendingQuestion != null }
        assertEquals(question, vm.pendingQuestion)
        assertEquals(listOf<PlanStepEvent>(question), vm.stepProgress)
        release.countDown()
        awaitIdle()
    }

    @Test
    fun `a pending question and its answer draft are dropped when the run ends`() {
        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        startRun(plan())
        awaitRunStarted()
        emit(PlanStepEvent.WaitingForInput("p", "ask", "e1", "Which?", "ask", PlanInputChannel()))
        awaitUntil("the question") { vm.pendingQuestion != null }
        vm.updatePendingAnswer("my draft")

        release.countDown()

        awaitIdle()
        assertNull(vm.pendingQuestion)
        assertEquals("", vm.pendingAnswerText)
    }

    @Test
    fun `step events are no longer collected after the run ends`() {
        stubRun(Result.success(PlanRunResult("e1", "done")))
        startRun(plan())
        awaitUntil("the result") { vm.runResult != null }
        awaitIdle()
        Thread.sleep(300)

        emit(started("e1"))

        Thread.sleep(300)
        assertEquals(emptyList<PlanStepEvent>(), vm.stepProgress)
    }

    @Test
    fun `a new run clears the progress of the previous one`() {
        val firstRelease = CountDownLatch(1)
        stubRunBlocking(firstRelease, Result.success(PlanRunResult("e1", "done")))
        startRun(plan())
        awaitRunStarted()
        emit(started("e1"))
        awaitUntil("the event") { vm.stepProgress.size == 1 }
        firstRelease.countDown()
        awaitIdle()

        val secondRelease = CountDownLatch(1)
        stubRunBlocking(secondRelease, Result.success(PlanRunResult("e2", "again")))
        vm.runPlan()

        awaitUntil("the run to start") { vm.isRunning }
        assertEquals(emptyList<PlanStepEvent>(), vm.stepProgress)
        secondRelease.countDown()
        awaitIdle()
    }

    // ── per-plan state cache ─────────────────────────────────────────────────

    @Test
    fun `a finished run leaves no cached state behind for the plan`() {
        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        val planA = plan("a")
        val planB = plan("b")
        startRun(planA)
        awaitRunStarted()
        emit(started("e1"))
        awaitUntil("the event") { vm.stepProgress.size == 1 }
        vm.selectPlan(planB)
        release.countDown()
        awaitIdle()
        Thread.sleep(200)

        vm.selectPlan(planA)

        assertEquals(emptyList<PlanStepEvent>(), vm.stepProgress)
        assertNull(vm.runError)
    }

    @Test
    fun `leaving a plan mid run keeps its progress for when the user comes back`() {
        val release = CountDownLatch(1)
        stubRunBlocking(release, Result.success(PlanRunResult("e1", "done")))
        val planA = plan("a")
        startRun(planA)
        awaitRunStarted()
        val event = started("e1")
        emit(event)
        awaitUntil("the event") { vm.stepProgress.size == 1 }

        vm.selectPlan(plan("b"))
        vm.selectPlan(planA)

        assertTrue(vm.isRunning)
        assertEquals(listOf<PlanStepEvent>(event), vm.stepProgress)
        release.countDown()
        awaitIdle()
    }
}
