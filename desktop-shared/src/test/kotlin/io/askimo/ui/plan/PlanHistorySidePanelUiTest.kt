/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.PlanExecutionStatus
import io.askimo.core.util.TimeUtil
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Instant

/**
 * Pins the behavior of [planHistorySidePanel] through its UI: the collapsed rail, the resizable
 * expanded panel, and the items with their hover actions and tooltip.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class PlanHistorySidePanelUiTest {
    // The panel starts this far from the left edge, so its resize handle can be dragged both ways.
    private val panelStart = 300f

    private fun text(key: String) = LocalizationManager.getString(key)

    private val title get() = text("plans.history.title")

    private val created = Instant.fromEpochMilliseconds(1_700_000_000_000)

    private fun execution(
        id: String,
        inputs: Map<String, String> = mapOf("topic" to "topic-$id"),
        status: PlanExecutionStatus = PlanExecutionStatus.COMPLETED,
        runCount: Int = 1,
        output: String? = null,
        totalTokens: Int? = null,
        totalInputTokens: Int? = null,
        totalOutputTokens: Int? = null,
        totalDurationMs: Long? = null,
    ) = PlanExecution(
        id = id,
        planId = "plan",
        planName = "Plan",
        inputs = inputs,
        status = status,
        runCount = runCount,
        output = output,
        totalTokens = totalTokens,
        totalInputTokens = totalInputTokens,
        totalOutputTokens = totalOutputTokens,
        totalDurationMs = totalDurationMs,
        createdAt = created,
        updatedAt = created,
    )

    private class Panel(
        val expanded: MutableState<Boolean>,
        val expansions: MutableList<Boolean>,
        val deleted: MutableList<String>,
        val restored: MutableList<PlanExecution>,
        val pinned: MutableList<PlanExecution>,
    )

    private fun ComposeUiTest.show(
        executions: List<PlanExecution>,
        isExpanded: Boolean = true,
        canPin: Boolean = false,
        pinnedExecutionId: String? = null,
    ): Panel {
        val panel = Panel(mutableStateOf(isExpanded), mutableListOf(), mutableListOf(), mutableListOf(), mutableListOf())
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Box(Modifier.fillMaxSize()) {
                    planHistorySidePanel(
                        executions = executions,
                        onDeleteExecution = { panel.deleted += it },
                        onRestoreInputs = { panel.restored += it },
                        onPinExecution = if (canPin) {
                            { panel.pinned += it }
                        } else {
                            null
                        },
                        pinnedExecutionId = pinnedExecutionId,
                        isExpanded = panel.expanded.value,
                        onExpandedChange = {
                            panel.expansions += it
                            panel.expanded.value = it
                        },
                        modifier = Modifier.padding(start = panelStart.dp),
                    )
                }
            }
        }
        return panel
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.item(text: String) = onNode(hasClickAction() and hasText(text))

    private fun ComposeUiTest.hover(text: String) {
        item(text).performMouseInput { moveTo(center) }
    }

    /** The panel is as wide as its rail button's center plus half the rail, measured from where the panel starts. */
    private fun ComposeUiTest.panelWidth(): Float {
        waitForIdle()
        val bounds = onNodeWithContentDescription(title).getBoundsInRoot()
        return (bounds.left.value + bounds.right.value) / 2 + 28f - panelStart
    }

    private fun ComposeUiTest.dragHandle(deltaX: Float) {
        onRoot().performMouseInput {
            moveTo(Offset(panelStart + 2f, 100f))
            press()
            moveBy(Offset(deltaX / 2, 0f))
            moveBy(Offset(deltaX / 2, 0f))
            release()
        }
        waitForIdle()
    }

    // ── collapsed and expanded ───────────────────────────────────────────────

    @Test
    fun `an expanded panel shows the title, the collapse button and the rail`() = runComposeUiTest {
        show(emptyList())

        assertTrue(exists(title))
        onNodeWithContentDescription(text("panel.collapse")).assertExists()
        onNodeWithContentDescription(title).assertExists()
    }

    @Test
    fun `a collapsed panel shows only the rail`() = runComposeUiTest {
        show(listOf(execution("a")), isExpanded = false)

        assertTrue(!exists(title))
        assertTrue(onAllNodesWithContentDescription(text("panel.collapse")).fetchSemanticsNodes().isEmpty())
        assertTrue(!exists("topic: topic-a"))
        onNodeWithContentDescription(title).assertExists()
        assertEquals(56f, panelWidth(), 1f)
    }

    @Test
    fun `the rail button expands a collapsed panel`() = runComposeUiTest {
        val panel = show(listOf(execution("a")), isExpanded = false)

        onNodeWithContentDescription(title).performClick()

        assertEquals(listOf(true), panel.expansions)
        waitUntil(timeoutMillis = 30_000) { exists("topic: topic-a") }
    }

    @Test
    fun `the rail button collapses an expanded panel`() = runComposeUiTest {
        val panel = show(listOf(execution("a")))

        onNodeWithContentDescription(title).performClick()

        assertEquals(listOf(false), panel.expansions)
        waitUntil(timeoutMillis = 30_000) { !exists("topic: topic-a") }
        assertEquals(56f, panelWidth(), 1f)
    }

    @Test
    fun `the collapse button collapses the panel`() = runComposeUiTest {
        val panel = show(listOf(execution("a")))

        onNodeWithContentDescription(text("panel.collapse")).performClick()

        assertEquals(listOf(false), panel.expansions)
        waitUntil(timeoutMillis = 30_000) { !exists(title) }
    }

    // ── header and list ──────────────────────────────────────────────────────

    @Test
    fun `without runs the panel says so and shows no count`() = runComposeUiTest {
        show(emptyList())

        assertTrue(exists(text("plans.history.empty")))
        assertTrue(!exists("0"))
    }

    @Test
    fun `with runs the panel counts them and lists them in order`() = runComposeUiTest {
        show(listOf(execution("a"), execution("b"), execution("c")))

        assertTrue(exists("3"))
        assertTrue(!exists(text("plans.history.empty")))
        val tops = listOf("a", "b", "c").map { item("topic: topic-$it").getBoundsInRoot().top.value }
        assertEquals(tops.sorted(), tops)
        assertEquals(3, tops.toSet().size)
    }

    // ── items ────────────────────────────────────────────────────────────────

    @Test
    fun `an item shows its status and its date`() = runComposeUiTest {
        show(listOf(execution("a", status = PlanExecutionStatus.FAILED)))

        assertTrue(exists("Failed"))
        assertTrue(exists(TimeUtil.formatDisplay(created)))
    }

    @Test
    fun `every status is shown by its capitalized name`() = runComposeUiTest {
        show(PlanExecutionStatus.entries.map { execution(it.name, status = it) })

        assertTrue(exists("Idle"))
        assertTrue(exists("Running"))
        assertTrue(exists("Completed"))
        assertTrue(exists("Cancelled"))
        assertTrue(exists("Failed"))
    }

    @Test
    fun `an item shows its run count only after more than one run`() = runComposeUiTest {
        show(listOf(execution("a", runCount = 1), execution("b", runCount = 2), execution("c", runCount = 5)))

        assertTrue(exists("×2 runs"))
        assertTrue(exists("×5 runs"))
        assertTrue(!exists("×1 runs"))
    }

    @Test
    fun `an item previews its first three inputs`() = runComposeUiTest {
        show(listOf(execution("a", inputs = linkedMapOf("one" to "1", "two" to "2", "three" to "3", "four" to "4"))))

        assertTrue(exists("one: 1"))
        assertTrue(exists("two: 2"))
        assertTrue(exists("three: 3"))
        assertTrue(!exists("four: 4"))
    }

    @Test
    fun `an input preview is trimmed and cut at forty characters`() = runComposeUiTest {
        val long = "x".repeat(60)
        show(listOf(execution("a", inputs = linkedMapOf("padded" to "  hello  ", "long" to long, "exact" to "y".repeat(40)))))

        assertTrue(exists("padded: hello"))
        assertTrue(exists("long: ${"x".repeat(40)}…"))
        assertTrue(exists("exact: ${"y".repeat(40)}"))
    }

    @Test
    fun `an input with a blank value is not previewed but still takes one of the three places`() = runComposeUiTest {
        show(listOf(execution("a", inputs = linkedMapOf("empty" to "   ", "one" to "1", "two" to "2", "three" to "3"))))

        assertTrue(!exists("empty:"))
        assertTrue(exists("one: 1"))
        assertTrue(exists("two: 2"))
        assertTrue(!exists("three: 3"))
    }

    @Test
    fun `clicking an item restores its inputs`() = runComposeUiTest {
        val second = execution("b")
        val panel = show(listOf(execution("a"), second))

        item("topic: topic-b").performClick()

        assertEquals(listOf(second), panel.restored)
    }

    @Test
    fun `an item without inputs leaves no gap under its details`() = runComposeUiTest {
        show(
            listOf(
                execution("none", inputs = emptyMap(), runCount = 2),
                execution("blank", inputs = mapOf("k" to "  "), runCount = 2),
            ),
        )

        val heights = onAllNodes(hasClickAction() and hasText("Completed")).fetchSemanticsNodes().map { it.size.height }
        assertEquals(2, heights.size)
        assertTrue(heights[0] < heights[1], "heights were $heights")
    }

    private fun ComposeUiTest.hasPixel(text: String, color: Color): Boolean {
        val pixels = item(text).captureToImage().toPixelMap()
        return (0 until pixels.width).any { x -> (0 until pixels.height).any { y -> pixels[x, y] == color } }
    }

    @Test
    fun `the status dot is green for a completed run`() = runComposeUiTest {
        show(listOf(execution("a", status = PlanExecutionStatus.COMPLETED)))

        assertTrue(hasPixel("topic: topic-a", Color(0xFF4CAF50)))
    }

    @Test
    fun `the status dot uses the error color for a failed run`() = runComposeUiTest {
        show(listOf(execution("a", status = PlanExecutionStatus.FAILED)))

        assertTrue(hasPixel("topic: topic-a", lightColorScheme().error))
        assertTrue(!hasPixel("topic: topic-a", Color(0xFF4CAF50)))
    }

    @Test
    fun `the status dot uses the outline color for a running run`() = runComposeUiTest {
        show(listOf(execution("a", status = PlanExecutionStatus.RUNNING)))

        assertTrue(hasPixel("topic: topic-a", lightColorScheme().outline))
        assertTrue(!hasPixel("topic: topic-a", lightColorScheme().error))
    }

    // ── hover actions ────────────────────────────────────────────────────────

    @Test
    fun `an item shows no actions until it is hovered`() = runComposeUiTest {
        show(listOf(execution("a")), canPin = true)

        assertTrue(onAllNodesWithContentDescription(text("action.delete")).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithContentDescription(text("plans.result.pin")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `hovering an item shows its delete button and deleting does not restore`() = runComposeUiTest {
        val panel = show(listOf(execution("a"), execution("b")))

        hover("topic: topic-b")
        onNodeWithContentDescription(text("action.delete")).performClick()

        assertEquals(listOf("b"), panel.deleted)
        assertTrue(panel.restored.isEmpty())
    }

    @Test
    fun `a finished run can be pinned from the hover actions without restoring`() = runComposeUiTest {
        val finished = execution("a", output = "result")
        val panel = show(listOf(finished), canPin = true)

        hover("topic: topic-a")
        onNodeWithContentDescription(text("plans.result.pin")).performClick()

        assertEquals(listOf(finished), panel.pinned)
        assertTrue(panel.restored.isEmpty())
    }

    @Test
    fun `a run without output cannot be pinned`() = runComposeUiTest {
        show(listOf(execution("a", output = null)), canPin = true)

        hover("topic: topic-a")

        onNodeWithContentDescription(text("action.delete")).assertExists()
        assertTrue(onAllNodesWithContentDescription(text("plans.result.pin")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `nothing can be pinned when the panel has no pin action`() = runComposeUiTest {
        show(listOf(execution("a", output = "result")), canPin = false)

        hover("topic: topic-a")

        onNodeWithContentDescription(text("action.delete")).assertExists()
        assertTrue(onAllNodesWithContentDescription(text("plans.result.pin")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `the pinned run offers to remove its pin`() = runComposeUiTest {
        show(
            listOf(execution("a", output = "x"), execution("b", output = "y")),
            canPin = true,
            pinnedExecutionId = "b",
        )

        hover("topic: topic-b")
        onNodeWithContentDescription(text("plans.result.unpin")).assertExists()
        assertTrue(onAllNodesWithContentDescription(text("plans.result.pin")).fetchSemanticsNodes().isEmpty())

        hover("topic: topic-a")
        onNodeWithContentDescription(text("plans.result.pin")).assertExists()
        assertTrue(onAllNodesWithContentDescription(text("plans.result.unpin")).fetchSemanticsNodes().isEmpty())
    }

    // ── tooltip ──────────────────────────────────────────────────────────────

    private fun ComposeUiTest.awaitTooltip(expected: String) {
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(expected, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `hovering an item tells how to restore it`() = runComposeUiTest {
        show(listOf(execution("a")))

        hover("topic: topic-a")

        awaitTooltip(text("plans.history.restore"))
    }

    @Test
    fun `the tooltip lists the token counts and the duration of the run`() = runComposeUiTest {
        show(listOf(execution("a", totalTokens = 1_500, totalInputTokens = 1_000, totalOutputTokens = 500, totalDurationMs = 2_500)))

        hover("topic: topic-a")

        val tokens = LocalizationManager.formatNumber(1_500)
        val input = LocalizationManager.formatNumber(1_000)
        val output = LocalizationManager.formatNumber(500)
        val time = "%.1f".format(LocalizationManager.getCurrentLocale(), 2.5)
        awaitTooltip("${text("plans.history.restore")}\nTokens: $tokens · In: $input · Out: $output · Time: ${time}s")
    }

    @Test
    fun `the tooltip shows a short duration in milliseconds and leaves out what is unknown`() = runComposeUiTest {
        show(listOf(execution("a", totalOutputTokens = 7, totalDurationMs = 999)))

        hover("topic: topic-a")

        awaitTooltip("${text("plans.history.restore")}\nOut: 7 · Time: 999ms")
    }

    // ── resizing ─────────────────────────────────────────────────────────────

    @Test
    fun `the panel starts at the width that was saved`() = runComposeUiTest {
        PanelLayoutPreferences.setPlanHistorySidePanelWidth(400)
        show(emptyList())

        assertEquals(400f, panelWidth(), 1f)
    }

    @Test
    fun `without a saved width the panel is 320 wide`() = runComposeUiTest {
        show(emptyList())

        assertEquals(320f, panelWidth(), 1f)
    }

    @Test
    fun `dragging the handle left widens the panel but never past 600`() = runComposeUiTest {
        PanelLayoutPreferences.setPlanHistorySidePanelWidth(400)
        show(emptyList())

        dragHandle(-1_000f)

        assertEquals(600f, panelWidth(), 1f)
        assertEquals(600, PanelLayoutPreferences.getPlanHistorySidePanelWidth())
    }

    @Test
    fun `dragging the handle right narrows the panel but never below 240`() = runComposeUiTest {
        PanelLayoutPreferences.setPlanHistorySidePanelWidth(400)
        show(emptyList())

        dragHandle(1_000f)

        assertEquals(240f, panelWidth(), 1f)
        assertEquals(240, PanelLayoutPreferences.getPlanHistorySidePanelWidth())
    }

    @Test
    fun `a short drag moves the width by about that much and saves it`() = runComposeUiTest {
        PanelLayoutPreferences.setPlanHistorySidePanelWidth(400)
        show(emptyList())

        dragHandle(-100f)

        val width = panelWidth()
        assertTrue(width > 400f && width <= 500f, "width was $width")
        assertEquals(width, PanelLayoutPreferences.getPlanHistorySidePanelWidth().toFloat(), 1f, "saved width")
    }

    @Test
    fun `the width is saved only when the drag ends`() = runComposeUiTest {
        PanelLayoutPreferences.setPlanHistorySidePanelWidth(400)
        show(emptyList())

        onRoot().performMouseInput {
            moveTo(Offset(panelStart + 2f, 100f))
            press()
            moveBy(Offset(-50f, 0f))
            moveBy(Offset(-50f, 0f))
        }
        waitForIdle()
        assertTrue(panelWidth() > 400f)
        assertEquals(400, PanelLayoutPreferences.getPlanHistorySidePanelWidth())

        onRoot().performMouseInput { release() }
        waitForIdle()
        assertEquals(panelWidth(), PanelLayoutPreferences.getPlanHistorySidePanelWidth().toFloat(), 1f)
    }

    @Test
    fun `the width is kept while the panel is collapsed and expanded again`() = runComposeUiTest {
        PanelLayoutPreferences.setPlanHistorySidePanelWidth(400)
        val panel = show(emptyList())
        dragHandle(-1_000f)

        panel.expanded.value = false
        waitForIdle()
        assertEquals(56f, panelWidth(), 1f)
        panel.expanded.value = true

        assertEquals(600f, panelWidth(), 1f)
    }
}
