/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.context.ExecutionMode
import io.askimo.core.event.EventBus
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.PlanInputChannel
import io.askimo.core.plan.PlanRunResult
import io.askimo.core.plan.PlanService
import io.askimo.core.plan.PlanStepEvent
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus
import io.askimo.core.plan.domain.PlanInput
import io.askimo.core.plan.domain.PlanScope
import io.askimo.core.plan.domain.PlanStep
import io.askimo.core.plan.domain.PlanStepOutput
import io.askimo.core.plan.domain.WorkflowNode
import io.askimo.core.util.TimeUtil
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.plan.PlanExportService.ExportMode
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * Pins the behavior of [planDetailView] through its UI: the header with its actions, the steps overview,
 * the input fields, the run controls, the progress of the steps, the question, error and result panels,
 * and the history panel beside them.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class PlanDetailViewUiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val planService: PlanService = mock()
    private val viewModel = PlansViewModel(scope = scope, planService = planService)
    private val clipboard = RecordingClipboard()
    private val releases = mutableListOf<CountDownLatch>()

    private class RecordingClipboard : ClipboardManager {
        var copied: AnnotatedString? = null

        override fun setText(annotatedString: AnnotatedString) {
            copied = annotatedString
        }

        override fun getText(): AnnotatedString? = copied
    }

    @BeforeEach
    fun initContext() {
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams())
    }

    @AfterEach
    fun cleanUp() {
        releases.forEach { it.countDown() }
        scope.cancel()
        AppContext.reset()
        ApplicationPreferences.setPlanHistorySidePanelExpanded(true)
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun plan(
        id: String = "p",
        name: String = "Plan $id",
        icon: String = "",
        description: String = "",
        steps: Map<String, PlanStep> = mapOf("s1" to PlanStep(id = "s1", message = "hi")),
        inputs: List<PlanInput> = emptyList(),
        isBuiltIn: Boolean = false,
        planScope: PlanScope = PlanScope.PERSONAL,
    ) = PlanDef(
        id = id,
        name = name,
        icon = icon,
        description = description,
        inputs = inputs,
        steps = steps,
        workflow = WorkflowNode.Step(steps.keys.first()),
        isBuiltIn = isBuiltIn,
        scope = planScope,
    )

    private fun execution(
        id: String,
        output: String? = null,
        errorMessage: String? = null,
        inputs: Map<String, String> = mapOf("topic" to "topic-$id"),
        steps: List<PlanStepOutput> = emptyList(),
        totalTokens: Int? = null,
        totalInputTokens: Int? = null,
        totalOutputTokens: Int? = null,
        totalDurationMs: Long? = null,
    ) = PlanExecution(
        id = id,
        planId = "p",
        planName = "Plan p",
        inputs = inputs,
        status = PlanExecutionStatus.COMPLETED,
        output = output,
        errorMessage = errorMessage,
        stepOutputs = steps,
        totalTokens = totalTokens,
        totalInputTokens = totalInputTokens,
        totalOutputTokens = totalOutputTokens,
        totalDurationMs = totalDurationMs,
    )

    private fun stepOutput(
        name: String,
        output: String = "",
        durationMs: Long? = null,
        inputTokens: Int? = null,
        outputTokens: Int? = null,
        totalTokens: Int? = null,
    ) = PlanStepOutput(name, output, inputTokens, outputTokens, totalTokens, durationMs)

    private fun ComposeUiTest.show(
        plan: PlanDef = plan(),
        shown: PlanExecution? = null,
        onBack: () -> Unit = {},
        onEditPlan: (() -> Unit)? = null,
        onDuplicatePlan: (() -> Unit)? = null,
    ) {
        viewModel.selectPlan(plan)
        if (shown != null) viewModel.openExecution(plan, shown)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                    planDetailView(
                        viewModel = viewModel,
                        onBack = onBack,
                        onEditPlan = onEditPlan,
                        onDuplicatePlan = onDuplicatePlan,
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.exists(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasDescription(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.awaitShown(text: String, substring: Boolean = false) {
        waitUntil(timeoutMillis = 30_000) { exists(text, substring) }
    }

    private fun ComposeUiTest.awaitGone(text: String) {
        waitUntil(timeoutMillis = 30_000) { !exists(text) }
    }

    private fun ComposeUiTest.runButton() = onNode(hasClickAction() and hasText(text("plans.run")))

    private fun blockRuns(output: String = "final output"): CountDownLatch {
        val release = CountDownLatch(1)
        releases += release
        // A function returning kotlin.Result is compiled to return the unwrapped value, so an Answer must
        // hand back the payload itself rather than a boxed Result.
        whenever(planService.run(any(), any())).thenAnswer {
            release.await(30, TimeUnit.SECONDS)
            PlanRunResult(executionId = "run", output = output)
        }
        return release
    }

    /** Starts a run that stays in progress until the returned latch is released, with its step events subscribed. */
    private fun ComposeUiTest.startBlockedRun(output: String = "final output"): CountDownLatch {
        val release = blockRuns(output)
        runButton().performClick()
        waitUntil(timeoutMillis = 30_000) { viewModel.isRunning }
        Thread.sleep(300)
        return release
    }

    private fun emit(event: PlanStepEvent) = runBlocking { EventBus.emit(event) }

    private fun started(step: String, executionId: String = "run", at: kotlin.time.Instant = Clock.System.now()) = PlanStepEvent.Started(planId = "p", stepName = step, executionId = executionId, timestamp = at)

    private fun completed(step: String, output: Any? = "out", executionId: String = "run") = PlanStepEvent.Completed(planId = "p", stepName = step, executionId = executionId, output = output)

    private fun duration(ms: Long) = TimeUtil.formatDurationMs(
        durationMs = ms,
        hourLabel = text("plans.steps.duration.hour"),
        minuteLabel = text("plans.steps.duration.minute"),
        secondLabel = text("plans.steps.duration.second"),
        lessThanOne = text("plans.steps.duration.less.than.one.second"),
    )

    // ── header ───────────────────────────────────────────────────────────────

    @Test
    fun `the header shows the plan name, icon and description`() = runComposeUiTest {
        show(plan(name = "Summarize", icon = "🚀", description = "Boils it down"))

        assertTrue(exists("Summarize"))
        assertTrue(exists("🚀"))
        assertTrue(exists("Boils it down"))
    }

    @Test
    fun `a plan without an icon shows the clipboard`() = runComposeUiTest {
        show(plan(icon = " "))

        assertTrue(exists("📋"))
    }

    @Test
    fun `the back arrow and the Plans button both go back`() = runComposeUiTest {
        var backs = 0
        show(onBack = { backs++ })

        onNodeWithContentDescription(text("action.back")).performClick()
        assertEquals(1, backs)

        onNodeWithText(text("plans.title")).performClick()
        assertEquals(2, backs)
    }

    @Test
    fun `a personal plan can be edited`() = runComposeUiTest {
        var edits = 0
        show(plan(), onEditPlan = { edits++ }, onDuplicatePlan = {})

        onNodeWithContentDescription(text("plans.editor.menu.edit")).performClick()

        assertEquals(1, edits)
        assertFalse(hasDescription(text("plans.duplicate")))
    }

    @Test
    fun `a built-in or team plan cannot be edited but can be duplicated`() {
        listOf(
            plan(isBuiltIn = true),
            plan(planScope = PlanScope.TEAM),
            plan(isBuiltIn = true, planScope = PlanScope.TEAM),
        ).forEach { shownPlan ->
            runComposeUiTest {
                var duplicates = 0
                show(shownPlan, onEditPlan = {}, onDuplicatePlan = { duplicates++ })

                assertFalse(hasDescription(text("plans.editor.menu.edit")))
                onNodeWithContentDescription(text("plans.duplicate")).performClick()
                assertEquals(1, duplicates)
            }
        }
    }

    @Test
    fun `an action without a callback is not offered`() {
        listOf(plan(), plan(isBuiltIn = true)).forEach { shownPlan ->
            runComposeUiTest {
                show(shownPlan, onEditPlan = null, onDuplicatePlan = null)

                assertFalse(hasDescription(text("plans.editor.menu.edit")))
                assertFalse(hasDescription(text("plans.duplicate")))
            }
        }
    }

    // ── steps overview ───────────────────────────────────────────────────────

    private val twoSteps = mapOf(
        "first" to PlanStep(id = "first", system = "Be brief", message = "Say hi"),
        "second" to PlanStep(id = "second", message = "Say bye"),
    )

    private fun overviewHeader(count: Int, word: String) = text("plans.detail.how.it.works") + " ($count $word)"

    @Test
    fun `the overview counts the steps`() = runComposeUiTest {
        show(plan(steps = twoSteps))

        assertTrue(exists(overviewHeader(2, text("plans.detail.steps"))))
    }

    @Test
    fun `the overview of one step uses the singular`() = runComposeUiTest {
        show(plan())

        assertTrue(exists(overviewHeader(1, text("plans.detail.step"))))
    }

    @Test
    fun `the overview starts collapsed and toggles with its header`() = runComposeUiTest {
        show(plan(steps = twoSteps))
        val header = overviewHeader(2, text("plans.detail.steps"))

        assertFalse(exists("Say hi"))

        onNodeWithText(header).performClick()
        awaitShown("Say hi")

        onNodeWithText(header).performClick()
        awaitGone("Say hi")
    }

    @Test
    fun `the expanded overview lists every step with its number, system prompt and message`() = runComposeUiTest {
        show(plan(steps = twoSteps))

        onNodeWithText(overviewHeader(2, text("plans.detail.steps"))).performClick()
        awaitShown("Say hi")

        assertTrue(exists("1"))
        assertTrue(exists("2"))
        assertTrue(exists("first"))
        assertTrue(exists("second"))
        assertTrue(exists("Be brief"))
        assertTrue(exists("Say bye"))
        assertEquals(1, onAllNodesWithText("Be brief").fetchSemanticsNodes().size)
    }

    // ── inputs ───────────────────────────────────────────────────────────────

    @Test
    fun `a plan without inputs shows no inputs section`() = runComposeUiTest {
        show(plan())

        assertFalse(exists(text("plans.detail.inputs")))
    }

    @Test
    fun `a plan with inputs shows the section and a field for each kind`() = runComposeUiTest {
        show(
            plan(
                inputs = listOf(
                    PlanInput(key = "topic", label = "Topic", isRequired = true),
                    PlanInput(key = "notes", label = "Notes", type = "multiline"),
                    PlanInput(key = "count", label = "Count", type = "number"),
                    PlanInput(key = "loud", label = "Loud", type = "toggle", hint = "Shout it"),
                ),
            ),
        )

        assertTrue(exists(text("plans.detail.inputs")))
        assertTrue(exists("Topic *"))
        assertTrue(exists("Notes"))
        assertTrue(exists("Count"))
        assertTrue(exists("Loud"))
        assertTrue(exists("Shout it"))
    }

    @Test
    fun `a required toggle is marked with a star`() = runComposeUiTest {
        show(plan(inputs = listOf(PlanInput(key = "loud", label = "Loud", type = "toggle", isRequired = true))))

        assertTrue(exists("Loud *"))
    }

    @Test
    fun `a field shows the value held by the model and reports typing`() = runComposeUiTest {
        show(plan(inputs = listOf(PlanInput(key = "topic", label = "Topic", default = "cats"))))
        val field = onNode(hasSetTextAction() and hasText("Topic"))

        field.assertExists()
        assertTrue(exists("cats"))

        field.performTextInput("!")

        waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["topic"] == "!cats" }
    }

    @Test
    fun `typing in each text kind reaches the model`() {
        listOf("text", "multiline", "number", "url").forEach { type ->
            runComposeUiTest {
                show(plan(inputs = listOf(PlanInput(key = "k", label = "Label", type = type))))

                onNode(hasSetTextAction() and hasText("Label")).performTextInput("7")

                waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["k"] == "7" }
            }
        }
    }

    @Test
    fun `enter adds a line break in a multiline field but not in a text field`() = runComposeUiTest {
        show(
            plan(
                inputs = listOf(
                    PlanInput(key = "notes", label = "Notes", type = "multiline"),
                    PlanInput(key = "topic", label = "Topic"),
                ),
            ),
        )

        listOf("Notes", "Topic").forEach { label ->
            val field = onNode(hasSetTextAction() and hasText(label))
            field.performTextInput("a")
            field.performKeyInput { pressKey(Key.Enter) }
            field.performTextInput("b")
        }

        waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["notes"] == "a\nb" }
        assertEquals("ab", viewModel.inputValues["topic"])
    }

    @Test
    fun `a toggle follows its switch as well`() = runComposeUiTest {
        show(plan(inputs = listOf(PlanInput(key = "loud", label = "Loud", type = "toggle", default = "false"))))

        onNodeWithText("Loud").performTouchInput { click(Offset(width - 20f, centerY)) }

        waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["loud"] == "true" }
    }

    @Test
    fun `a toggle follows its row and the model value`() = runComposeUiTest {
        show(plan(inputs = listOf(PlanInput(key = "loud", label = "Loud", type = "toggle", default = "TRUE"))))

        onNodeWithText("Loud").performClick()
        waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["loud"] == "false" }

        onNodeWithText("Loud").performClick()
        waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["loud"] == "true" }
    }

    @Test
    fun `a field shows the error of a refused run`() = runComposeUiTest {
        show(plan(inputs = listOf(PlanInput(key = "topic", label = "Topic", isRequired = true))))

        runButton().performClick()

        awaitShown("Topic is required")
    }

    @Test
    fun `a toggle shows no error text`() = runComposeUiTest {
        show(plan(inputs = listOf(PlanInput(key = "loud", label = "Loud", type = "toggle", isRequired = true, default = "true"))))

        assertFalse(exists("Loud is required"))
    }

    // ── run controls ─────────────────────────────────────────────────────────

    @Test
    fun `the run button starts the plan with the inputs`() = runComposeUiTest {
        whenever(planService.run(any(), any())).thenReturn(Result.success(PlanRunResult("run", "done")))
        show(plan(inputs = listOf(PlanInput(key = "topic", label = "Topic", default = "cats"))))

        runButton().performClick()

        verify(planService, timeout(30_000).times(1)).run("p", mapOf("topic" to "cats"))
    }

    @Test
    fun `while running the button says so and is disabled`() = runComposeUiTest {
        show()
        startBlockedRun()

        awaitShown(text("plans.running"))
        onNode(hasClickAction() and hasText(text("plans.running"))).assertIsNotEnabled()
        assertFalse(exists(text("plans.run")))
    }

    @Test
    fun `an idle plan can be run`() = runComposeUiTest {
        show()

        runButton().assertIsEnabled()
        assertFalse(exists(text("plans.running")))
    }

    @Test
    fun `there is nothing to clear before a run`() = runComposeUiTest {
        show()

        assertFalse(exists(text("plans.clear.result")))
    }

    @Test
    fun `a result can be cleared`() = runComposeUiTest {
        show(shown = execution("a", output = "the output"))

        onNode(hasClickAction() and hasText(text("plans.clear.result"))).performClick()

        waitUntil(timeoutMillis = 30_000) { viewModel.runResult == null }
        awaitGone("the output")
        assertFalse(exists(text("plans.clear.result")))
    }

    @Test
    fun `an error alone can be cleared`() = runComposeUiTest {
        show(shown = execution("a", errorMessage = "it broke"))

        assertTrue(exists(text("plans.clear.result")))
    }

    @Test
    fun `step progress alone can be cleared`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("s1"))))

        assertTrue(exists(text("plans.clear.result")))
    }

    @Test
    fun `an execution with nothing to show has nothing to clear`() = runComposeUiTest {
        show(shown = execution("a"))

        assertFalse(exists(text("plans.clear.result")))
    }

    @Test
    fun `nothing can be cleared while a run is in progress`() = runComposeUiTest {
        show(shown = execution("a", output = "old"))
        startBlockedRun()

        emit(started("s1"))
        awaitShown("1. s1")

        assertFalse(exists(text("plans.clear.result")))
    }

    @Test
    fun `running again drops the pinned result and the previous result`() = runComposeUiTest {
        show(shown = execution("a", output = "the output"))
        viewModel.pinExecution(execution("b", output = "older output"))
        awaitShown(text("plans.result.pinned"))
        blockRuns()

        runButton().performClick()

        waitUntil(timeoutMillis = 30_000) { viewModel.pinnedResult == null && viewModel.runResult == null }
    }

    // ── step progress ────────────────────────────────────────────────────────

    @Test
    fun `without progress there is no steps panel`() = runComposeUiTest {
        show()

        assertFalse(exists(text("plans.steps.title")))
    }

    @Test
    fun `finished steps are listed in order with their duration`() = runComposeUiTest {
        show(
            shown = execution(
                "a",
                steps = listOf(
                    stepOutput("fetch", "fetched", durationMs = 1_500),
                    stepOutput("write", "written", durationMs = 65_000),
                    stepOutput("quick", "fast", durationMs = 120),
                ),
            ),
        )

        assertTrue(exists(text("plans.steps.title")))
        assertTrue(exists("1. fetch"))
        assertTrue(exists("2. write"))
        assertTrue(exists("3. quick"))
        assertTrue(exists(duration(1_500)))
        assertTrue(exists(duration(65_000)))
        assertTrue(exists(duration(120)))
    }

    @Test
    fun `a finished step shows its output`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "fetched stuff"))))

        awaitShown("fetched stuff")
    }

    @Test
    fun `a step with a blank output shows neither output nor actions`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "  "))))

        assertTrue(exists("1. fetch"))
        assertFalse(hasDescription("Collapse"))
        assertFalse(hasDescription(text("message.copy.description")))
    }

    @Test
    fun `a step output collapses and expands`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "fetched stuff"))))
        awaitShown("fetched stuff")

        onNodeWithContentDescription("Collapse").performClick()
        awaitGone("fetched stuff")
        assertFalse(hasDescription(text("message.copy.description")))

        onNodeWithContentDescription("Expand").performClick()
        awaitShown("fetched stuff")
        assertTrue(hasDescription(text("message.copy.description")))
    }

    @Test
    fun `a step output can be copied`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "  fetched stuff  "))))
        awaitShown("fetched stuff")

        onNodeWithContentDescription(text("message.copy.description")).performClick()

        assertEquals("fetched stuff", clipboard.copied?.text)
        awaitShown(text("mermaid.feedback.copied"))
    }

    @Test
    fun `the copied note goes away by itself`() = runComposeUiTest {
        mainClock.autoAdvance = false
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "fetched stuff"))))
        mainClock.advanceTimeBy(500)
        onNodeWithContentDescription(text("message.copy.description")).performClick()
        mainClock.advanceTimeBy(100)
        assertTrue(exists(text("mermaid.feedback.copied")))

        mainClock.advanceTimeBy(2_500)

        assertFalse(exists(text("mermaid.feedback.copied")))
    }

    @Test
    fun `the last step is not repeated when the result shows the same output`() = runComposeUiTest {
        show(
            shown = execution(
                "a",
                output = "final answer",
                steps = listOf(stepOutput("one", "output of one"), stepOutput("two", "output of two")),
            ),
        )

        awaitShown("output of one")
        assertTrue(exists("2. two"))
        assertFalse(exists("output of two"))
        assertEquals(1, onAllNodesWithContentDescription("Collapse").fetchSemanticsNodes().size)
    }

    @Test
    fun `without a result the last step shows its output`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("one", "output of one"), stepOutput("two", "output of two"))))

        awaitShown("output of two")
    }

    @Test
    fun `hovering a step shows what it cost in tokens`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "x", durationMs = 2_000, inputTokens = 1_000, outputTokens = 234, totalTokens = 1_234))))
        val usage = text("message.token.usage", LocalizationManager.formatNumber(1_234), LocalizationManager.formatNumber(1_000), LocalizationManager.formatNumber(234))
        assertFalse(exists(usage))

        onNodeWithText(duration(2_000)).performMouseInput { moveTo(center) }

        awaitShown(usage)
    }

    @Test
    fun `a step without a token split shows only the total`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "x", durationMs = 2_000, totalTokens = 1_234))))

        onNodeWithText(duration(2_000)).performMouseInput { moveTo(center) }

        awaitShown("${LocalizationManager.formatNumber(1_234)} tokens")
    }

    @Test
    fun `a step without tokens shows no usage`() = runComposeUiTest {
        show(shown = execution("a", steps = listOf(stepOutput("fetch", "x", durationMs = 2_000), stepOutput("none", "y", durationMs = 3_000, totalTokens = 0))))

        onNodeWithText(duration(2_000)).performMouseInput { moveTo(center) }

        waitForIdle()
        assertFalse(exists("tokens", substring = true))
    }

    @Test
    fun `a running step shows that it runs`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(started("s1"))

        awaitShown("1. s1")
        awaitShown(text("plans.steps.running"), substring = true)
    }

    @Test
    fun `a running step animates its dots`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(started("s1"))

        // The run button also says "Running...", so wait for the two-dot state only the step shows.
        val twoDots = Regex("^${Regex.escape(text("plans.steps.running"))}( \\(.*\\))?\\.\\.$")
        waitUntil(timeoutMillis = 30_000) {
            onAllNodesWithText(text("plans.steps.running"), substring = true)
                .fetchSemanticsNodes()
                .any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { twoDots.matches(it.text) } == true }
        }
    }

    @Test
    fun `a running step counts the time it has run`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(started("s1", at = Clock.System.now() - 125.seconds))

        awaitShown("(2m 5s)", substring = true)
    }

    @Test
    fun `a step that started and finished is one card`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(started("s1"))
        emit(started("s2"))
        emit(completed("s1", "first output"))
        awaitShown("first output")

        assertEquals(1, onAllNodesWithText("1. s1").fetchSemanticsNodes().size)
        assertTrue(exists("2. s2"))
    }

    @Test
    fun `a late start does not replace a finished step`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(started("s1"))
        emit(completed("s1", "first output"))
        awaitShown("first output")
        emit(started("s1"))
        emit(started("s2"))
        awaitShown("2. s2")

        assertTrue(exists("first output"))
    }

    @Test
    fun `a failed step shows its error and duration`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(PlanStepEvent.Failed(planId = "p", stepName = "s1", executionId = "run", error = IllegalStateException("kaput"), durationMs = 3_000))

        awaitShown("kaput")
        assertTrue(exists("1. s1"))
        assertTrue(exists(duration(3_000)))
    }

    @Test
    fun `a failed step without a message shows the kind of error`() = runComposeUiTest {
        show()
        startBlockedRun()

        emit(PlanStepEvent.Failed(planId = "p", stepName = "s1", executionId = "run", error = IllegalStateException(), durationMs = 1_000))

        awaitShown("IllegalStateException")
    }

    // ── question ─────────────────────────────────────────────────────────────

    private fun ask(question: String = "Which one?", channel: PlanInputChannel = PlanInputChannel()): PlanInputChannel {
        emit(PlanStepEvent.WaitingForInput(planId = "p", stepName = "s1", executionId = "run", question = question, inputKey = "k", channel = channel))
        return channel
    }

    @Test
    fun `a step that waits for input shows the question panel`() = runComposeUiTest {
        show()
        startBlockedRun()

        ask("Which one?")

        awaitShown(text("plans.interactive.question.label"))
        assertEquals(2, onAllNodesWithText("Which one?").fetchSemanticsNodes().size)
        assertTrue(exists(text("plans.interactive.answer.placeholder")))
        assertTrue(exists(text("plans.interactive.skip")))
    }

    @Test
    fun `an answer typed in the question panel is held by the model`() = runComposeUiTest {
        show()
        startBlockedRun()
        ask()
        awaitShown(text("plans.interactive.question.label"))

        onNode(hasSetTextAction()).performTextInput("the second")

        waitUntil(timeoutMillis = 30_000) { viewModel.pendingAnswerText == "the second" }
    }

    /** The channel is a rendezvous queue, so a consumer must already wait when the answer is delivered. */
    private fun awaitAnswer(channel: PlanInputChannel) = CompletableFuture.supplyAsync { channel.waitForAnswer(10_000) }

    @Test
    fun `submitting delivers the answer and closes the panel`() = runComposeUiTest {
        show()
        startBlockedRun()
        val channel = ask()
        awaitShown(text("plans.interactive.question.label"))
        onNode(hasSetTextAction()).performTextInput("  the second ")
        waitUntil(timeoutMillis = 30_000) { viewModel.pendingAnswerText == "  the second " }
        val answer = awaitAnswer(channel)
        Thread.sleep(200)

        onNodeWithContentDescription(text("plans.interactive.send")).performClick()

        assertEquals("the second", answer.get(5, TimeUnit.SECONDS))
        assertNull(viewModel.pendingQuestion)
        awaitGone(text("plans.interactive.question.label"))
    }

    @Test
    fun `skipping delivers a blank answer and closes the panel`() = runComposeUiTest {
        show()
        startBlockedRun()
        val channel = ask()
        awaitShown(text("plans.interactive.question.label"))
        val answer = awaitAnswer(channel)
        Thread.sleep(200)

        onNodeWithText(text("plans.interactive.skip")).performClick()

        assertEquals("", answer.get(5, TimeUnit.SECONDS))
        assertTrue(channel.isAnswered)
        assertNull(viewModel.pendingQuestion)
        awaitGone(text("plans.interactive.question.label"))
    }

    // ── error ────────────────────────────────────────────────────────────────

    @Test
    fun `a failed run shows its error with a retry`() = runComposeUiTest {
        show(shown = execution("a", errorMessage = "it broke"))

        assertTrue(exists("it broke"))
        assertTrue(exists(text("plans.retry")))
        assertFalse(exists(text("plans.result.title")))
    }

    @Test
    fun `retrying clears the error and runs again`() = runComposeUiTest {
        whenever(planService.run(any(), any())).thenReturn(Result.success(PlanRunResult("run", "done")))
        show(shown = execution("a", errorMessage = "it broke"))

        onNode(hasClickAction() and hasText(text("plans.retry"))).performClick()

        verify(planService, timeout(30_000).times(1)).run(any(), any())
        awaitGone("it broke")
    }

    @Test
    fun `a run that fails shows the reason`() = runComposeUiTest {
        whenever(planService.run(any(), any())).thenReturn(Result.failure(IllegalStateException("model offline")))
        show()

        runButton().performClick()

        awaitShown("model offline")
        awaitShown(text("plans.retry"))
    }

    // ── result ───────────────────────────────────────────────────────────────

    @Test
    fun `no result shows no result panel`() = runComposeUiTest {
        show()

        assertFalse(exists(text("plans.result.title")))
        assertFalse(exists(text("plans.followup.label")))
    }

    @Test
    fun `a result shows its title and output`() = runComposeUiTest {
        show(shown = execution("a", output = "all done"))

        assertTrue(exists(text("plans.result.title")))
        awaitShown("all done")
    }

    @Test
    fun `a result is revealed gradually behind a cursor`() = runComposeUiTest {
        mainClock.autoAdvance = false
        val output = (1..80).joinToString(" ") { "word$it" }
        show(shown = execution("a", output = output))
        mainClock.advanceTimeByFrame()

        assertTrue(exists("▍", substring = true))
        assertFalse(exists("word80", substring = true))

        mainClock.advanceTimeBy(5_000)

        assertFalse(exists("▍", substring = true))
        assertTrue(exists("word80", substring = true))
    }

    @Test
    fun `a result is copied whole`() = runComposeUiTest {
        show(shown = execution("a", output = "all done"))
        awaitShown("all done")

        onNodeWithContentDescription(text("message.copy.description")).performClick()

        assertEquals("all done", clipboard.copied?.text)
    }

    @Test
    fun `a result offers every export format`() = runComposeUiTest {
        show(shown = execution("a", output = "all done"))
        val labels = listOf(
            "plans.export.result.pdf",
            "plans.export.result.word",
            "plans.export.result.markdown",
            "plans.export.fullrun.pdf",
            "plans.export.fullrun.word",
            "plans.export.fullrun.markdown",
        ).map { text(it) }
        labels.forEach { assertFalse(exists(it)) }

        onNode(hasClickAction() and hasText(text("plans.export"))).performClick()

        labels.forEach { awaitShown(it) }
    }

    @Test
    fun `a result shows the totals of its plan`() = runComposeUiTest {
        show(
            shown = execution(
                "a",
                output = "all done",
                totalTokens = 1_500,
                totalInputTokens = 1_000,
                totalOutputTokens = 500,
                totalDurationMs = 2_500,
            ),
        )

        val usage = text("message.token.usage", LocalizationManager.formatNumber(1_500), LocalizationManager.formatNumber(1_000), LocalizationManager.formatNumber(500))
        assertTrue(exists("$usage · ${"%.1f".format(LocalizationManager.getCurrentLocale(), 2.5)}s"))
    }

    @Test
    fun `a short plan duration is shown in milliseconds and without a token split only the total`() = runComposeUiTest {
        show(shown = execution("a", output = "all done", totalTokens = 1_500, totalDurationMs = 400))

        assertTrue(exists("${LocalizationManager.formatNumber(1_500)} tokens · 400ms"))
    }

    @Test
    fun `a plan without a duration shows only its tokens`() = runComposeUiTest {
        show(shown = execution("a", output = "all done", totalTokens = 1_500, totalDurationMs = 0))

        assertTrue(exists("${LocalizationManager.formatNumber(1_500)} tokens"))
    }

    @Test
    fun `a plan without tokens shows no totals`() = runComposeUiTest {
        show(shown = execution("a", output = "all done", totalTokens = 0, totalDurationMs = 2_500))

        assertFalse(exists("tokens", substring = true))
    }

    @Test
    fun `the follow-up panel appears with a result and reports typing`() = runComposeUiTest {
        show(shown = execution("a", output = "all done"))

        assertTrue(exists(text("plans.followup.label")))
        assertTrue(exists(text("plans.followup.placeholder")))

        onNode(hasSetTextAction()).performTextInput("shorter")

        waitUntil(timeoutMillis = 30_000) { viewModel.followUpText == "shorter" }
    }

    @Test
    fun `the follow-up panel stays away without a result`() = runComposeUiTest {
        show(shown = execution("a", errorMessage = "it broke"))

        assertFalse(exists(text("plans.followup.label")))
    }

    @Test
    fun `the follow-up panel waits while the plan runs again over a shown result`() = runComposeUiTest {
        show(shown = execution("a", output = "all done"))
        val release = blockRuns()

        viewModel.runPlan()
        waitUntil(timeoutMillis = 30_000) { viewModel.isRunning }
        waitForIdle()

        assertTrue(exists("all done"))
        assertFalse(exists(text("plans.followup.label")))

        release.countDown()
        awaitShown(text("plans.followup.label"))
    }

    @Test
    fun `a finished run shows its result once it ends`() = runComposeUiTest {
        show()
        val release = startBlockedRun("fresh result")

        release.countDown()

        awaitShown("fresh result")
        awaitShown(text("plans.followup.label"))
        assertEquals("run", viewModel.runResult?.executionId)
    }

    // ── pinned result ────────────────────────────────────────────────────────

    @Test
    fun `a pinned result is compared side by side with the current one`() = runComposeUiTest {
        show(shown = execution("new", output = "newer output"))
        viewModel.pinExecution(execution("old", output = "older output"))

        awaitShown(text("plans.result.pinned"))
        assertTrue(exists(text("plans.result.title")))
        awaitShown("newer output")
        awaitShown("older output")
        assertEquals(1, onAllNodesWithText(text("plans.export")).fetchSemanticsNodes().size)
        assertTrue(exists(text("plans.followup.label")))
    }

    @Test
    fun `a pinned result carries no totals of its own`() = runComposeUiTest {
        show(shown = execution("new", output = "newer output", totalTokens = 1_500, totalDurationMs = 400))
        viewModel.pinExecution(execution("old", output = "older output", totalTokens = 9_000))
        awaitShown(text("plans.result.pinned"))
        awaitShown("older output")

        assertEquals(1, onAllNodesWithText("${LocalizationManager.formatNumber(1_500)} tokens · 400ms").fetchSemanticsNodes().size)
    }

    @Test
    fun `a pinned result shows its whole output at once`() = runComposeUiTest {
        mainClock.autoAdvance = false
        val old = (1..80).joinToString(" ") { "old$it" }
        val new = (1..80).joinToString(" ") { "new$it" }
        show(shown = execution("new", output = new))
        viewModel.pinExecution(execution("old", output = old))
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()

        assertTrue(exists("old80", substring = true))
        assertFalse(exists("new80", substring = true))
    }

    @Test
    fun `a pinned result can be unpinned`() = runComposeUiTest {
        show(shown = execution("new", output = "newer output"))
        viewModel.pinExecution(execution("old", output = "older output"))
        awaitShown(text("plans.result.pinned"))

        onNodeWithContentDescription(text("plans.result.unpin")).performClick()

        assertNull(viewModel.pinnedResult)
        awaitGone(text("plans.result.pinned"))
        assertTrue(exists(text("plans.result.title")))
    }

    @Test
    fun `a result pinned against itself shows a single panel`() = runComposeUiTest {
        show(shown = execution("same", output = "the output"))
        viewModel.pinExecution(execution("same", output = "the output"))
        waitForIdle()

        assertFalse(exists(text("plans.result.pinned")))
        assertTrue(exists(text("plans.result.title")))
        assertFalse(hasDescription(text("plans.result.unpin")))
    }

    @Test
    fun `a pinned result alone shows no panel`() = runComposeUiTest {
        show(shown = execution("empty"))
        viewModel.pinExecution(execution("old", output = "older output"))
        waitForIdle()

        assertFalse(exists(text("plans.result.pinned")))
        assertFalse(exists(text("plans.result.title")))
        assertFalse(exists(text("plans.followup.label")))
    }

    // ── export error ─────────────────────────────────────────────────────────

    private fun failExport() {
        viewModel.exportPlan(File("/askimo-missing-directory/out.md"), ExportMode.RESULT_ONLY, ExportFormat.MARKDOWN) {}
        waitUntilBlocking { viewModel.exportError != null }
    }

    private fun waitUntilBlocking(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out" }
            Thread.sleep(10)
        }
    }

    @Test
    fun `a failed export is reported on the current result only`() = runComposeUiTest {
        show(shown = execution("new", output = "newer output"))
        viewModel.pinExecution(execution("old", output = "older output"))
        awaitShown(text("plans.result.pinned"))

        failExport()

        val error = viewModel.exportError.orEmpty()
        awaitShown(error)
        assertEquals(1, onAllNodesWithText(error).fetchSemanticsNodes().size)
    }

    // ── history ──────────────────────────────────────────────────────────────

    @Test
    fun `the history panel lists the runs of the plan`() = runComposeUiTest {
        whenever(planService.getExecutions("p")).thenReturn(listOf(execution("a"), execution("b")))
        show()

        awaitShown(text("plans.history.title"))
        awaitShown("topic: topic-a")
        awaitShown("topic: topic-b")
    }

    @Test
    fun `the history panel opens as the preference says`() {
        listOf(true, false).forEach { expanded ->
            runComposeUiTest {
                ApplicationPreferences.setPlanHistorySidePanelExpanded(expanded)
                show()

                assertEquals(expanded, exists(text("plans.history.title")))
            }
        }
    }

    @Test
    fun `collapsing the history panel is remembered`() = runComposeUiTest {
        ApplicationPreferences.setPlanHistorySidePanelExpanded(true)
        show()

        onNodeWithContentDescription(text("panel.collapse")).performClick()

        awaitGone(text("plans.history.title"))
        waitUntil(timeoutMillis = 30_000) { !ApplicationPreferences.getPlanHistorySidePanelExpanded() }
    }

    @Test
    fun `a run from the history can be restored`() = runComposeUiTest {
        whenever(planService.getExecutions("p")).thenReturn(listOf(execution("a", output = "old output", inputs = mapOf("topic" to "cats"))))
        show(plan(inputs = listOf(PlanInput(key = "topic", label = "Topic"))))
        awaitShown("topic: cats")

        onNode(hasClickAction() and hasText("topic: cats")).performClick()

        waitUntil(timeoutMillis = 30_000) { viewModel.inputValues["topic"] == "cats" && viewModel.runResult?.output == "old output" }
        awaitShown("old output")
    }

    @Test
    fun `a run from the history can be deleted`() = runComposeUiTest {
        whenever(planService.getExecutions("p")).thenReturn(listOf(execution("a")))
        show()
        awaitShown("topic: topic-a")
        onNode(hasClickAction() and hasText("topic: topic-a")).performMouseInput { moveTo(center) }

        onNodeWithContentDescription(text("action.delete")).performClick()

        verify(planService, timeout(30_000).times(1)).deleteExecution("a")
    }

    @Test
    fun `a run from the history can be pinned and unpinned`() = runComposeUiTest {
        whenever(planService.getExecutions("p")).thenReturn(listOf(execution("old", output = "older output")))
        show(shown = execution("new", output = "newer output"))
        awaitShown("topic: topic-old")
        val item = onNode(hasClickAction() and hasText("topic: topic-old"))

        item.performMouseInput { moveTo(center) }
        onNodeWithContentDescription(text("plans.result.pin")).performClick()
        waitUntil(timeoutMillis = 30_000) { viewModel.pinnedResult?.executionId == "old" }

        item.performMouseInput { moveTo(center) }
        // The history panel is the rightmost of the two places that offer to remove the pin.
        val unpins = onAllNodesWithContentDescription(text("plans.result.unpin"))
        assertEquals(2, unpins.fetchSemanticsNodes().size)
        val rightmost = unpins.fetchSemanticsNodes().withIndex().maxByOrNull { it.value.boundsInRoot.left }!!.index
        unpins[rightmost].performClick()
        waitUntil(timeoutMillis = 30_000) { viewModel.pinnedResult == null }
    }

    // ── scrolling ────────────────────────────────────────────────────────────

    @Test
    fun `the view follows a result that grows to the bottom`() = runComposeUiTest {
        val longOutput = (1..300).joinToString("\n\n") { "paragraph $it" }
        show(shown = execution("a", output = longOutput))

        waitUntil(timeoutMillis = 30_000) { exists("paragraph 300", substring = true) }
    }
}
