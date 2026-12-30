/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.plan.PlanService
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanScope
import io.askimo.core.plan.domain.PlanStep
import io.askimo.core.plan.domain.WorkflowNode
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pins the behavior of [plansGalleryView] through its UI: the tabs, the empty and error states, how the
 * cards are laid out and what each card offers.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class PlansGalleryViewUiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val planService: PlanService = mock()
    private val viewModel = PlansViewModel(scope = scope, planService = planService)

    @AfterEach
    fun stopScope() {
        scope.cancel()
    }

    private fun text(key: String) = LocalizationManager.getString(key)

    private fun plan(
        id: String,
        name: String = "Plan $id",
        icon: String = "",
        description: String = "",
        steps: Int = 1,
        isBuiltIn: Boolean = false,
        planScope: PlanScope = PlanScope.PERSONAL,
    ) = PlanDef(
        id = id,
        name = name,
        icon = icon,
        description = description,
        steps = (1..steps).associate { "s$it" to PlanStep(id = "s$it", message = "hi") },
        workflow = WorkflowNode.Step("s1"),
        isBuiltIn = isBuiltIn,
        scope = planScope,
    )

    private fun builtIn(id: String, name: String = "Plan $id") = plan(id, name, isBuiltIn = true)

    private fun mine(id: String, name: String = "Plan $id") = plan(id, name)

    private fun team(id: String, name: String = "Plan $id") = plan(id, name, planScope = PlanScope.TEAM)

    private fun ComposeUiTest.show(
        plans: List<PlanDef>,
        onSelectPlan: (PlanDef) -> Unit = {},
        onNewPlan: () -> Unit = {},
        onEditPlan: (String) -> Unit = {},
        onDuplicatePlan: (String) -> Unit = {},
    ) {
        whenever(planService.getPlans()).thenReturn(plans)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                plansGalleryView(
                    viewModel = viewModel,
                    onSelectPlan = onSelectPlan,
                    onNewPlan = onNewPlan,
                    onEditPlan = onEditPlan,
                    onDuplicatePlan = onDuplicatePlan,
                )
            }
        }
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.awaitShown(text: String) {
        waitUntil(timeoutMillis = 30_000) { exists(text) }
    }

    private fun ComposeUiTest.openMyPlans() {
        onNode(hasClickAction() and hasText(text("plans.tab.my.plans"))).performClick()
    }

    private fun ComposeUiTest.cardBounds(name: String): Rect = onNode(hasClickAction() and hasText(name)).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.openCardMenu() {
        onNodeWithContentDescription("More options").performClick()
        waitUntil(timeoutMillis = 30_000) { exists(text("plans.duplicate")) }
    }

    // ── loading and error ────────────────────────────────────────────────────

    @Test
    fun `plans are loaded when the gallery opens`() = runComposeUiTest {
        show(listOf(builtIn("a")))

        awaitShown("Plan a")

        verify(planService, timeout(30_000).times(1)).getPlans()
    }

    @Test
    fun `plans stay hidden while loading and appear once loaded`() = runComposeUiTest {
        val release = CountDownLatch(1)
        whenever(planService.getPlans()).thenAnswer {
            release.await(30, TimeUnit.SECONDS)
            listOf(builtIn("a"))
        }
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                plansGalleryView(viewModel = viewModel, onSelectPlan = {})
            }
        }
        waitUntil(timeoutMillis = 30_000) { viewModel.isLoadingPlans }

        assertTrue(!exists("Plan a"))
        assertTrue(!exists(text("plans.empty")))

        release.countDown()
        awaitShown("Plan a")
    }

    @Test
    fun `a failed load shows the error and the empty state`() = runComposeUiTest {
        whenever(planService.getPlans()).thenThrow(RuntimeException("boom"))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                plansGalleryView(viewModel = viewModel, onSelectPlan = {})
            }
        }

        awaitShown("boom")

        assertTrue(exists(text("plans.empty")))
    }

    @Test
    fun `no error is shown when loading works`() = runComposeUiTest {
        show(listOf(builtIn("a")))

        awaitShown("Plan a")

        assertTrue(!exists("boom"))
    }

    // ── header ───────────────────────────────────────────────────────────────

    @Test
    fun `the header shows the title and the description`() = runComposeUiTest {
        show(emptyList())

        awaitShown(text("plans.title"))

        assertTrue(exists(text("plans.description")))
    }

    @Test
    fun `the new plan button asks for a new plan`() = runComposeUiTest {
        var newPlans = 0
        show(listOf(builtIn("a")), onNewPlan = { newPlans++ })
        awaitShown("Plan a")

        onNodeWithContentDescription(text("plans.editor.title.new")).performClick()

        assertEquals(1, newPlans)
    }

    @Test
    fun `the refresh button loads the plans again`() = runComposeUiTest {
        show(listOf(builtIn("a")))
        awaitShown("Plan a")

        onNodeWithContentDescription(text("action.refresh")).performClick()

        verify(planService, timeout(30_000).times(2)).getPlans()
    }

    // ── tabs ─────────────────────────────────────────────────────────────────

    @Test
    fun `the built-in tab lists only built-in plans`() = runComposeUiTest {
        show(listOf(builtIn("a"), mine("b"), team("c")))

        awaitShown("Plan a")

        assertTrue(!exists("Plan b"))
        assertTrue(!exists("Plan c"))
    }

    @Test
    fun `the my plans tab lists personal and team plans but no built-in ones`() = runComposeUiTest {
        show(listOf(builtIn("a"), mine("b"), team("c")))
        awaitShown("Plan a")

        openMyPlans()

        awaitShown("Plan b")
        assertTrue(exists("Plan c"))
        assertTrue(!exists("Plan a"))
    }

    @Test
    fun `going back to the built-in tab lists the built-in plans again`() = runComposeUiTest {
        show(listOf(builtIn("a"), mine("b")))
        awaitShown("Plan a")
        openMyPlans()
        awaitShown("Plan b")

        onNode(hasClickAction() and hasText(text("plans.tab.builtin"))).performClick()

        awaitShown("Plan a")
        assertTrue(!exists("Plan b"))
    }

    @Test
    fun `each tab shows how many plans it holds`() = runComposeUiTest {
        show(listOf(builtIn("a"), mine("b"), mine("c"), team("d")))

        awaitShown("Plan a")

        assertTrue(exists("1"))
        assertTrue(exists("3"))
    }

    @Test
    fun `a tab without plans shows no count`() = runComposeUiTest {
        show(listOf(builtIn("a")))

        awaitShown("Plan a")

        assertTrue(exists("1"))
        assertTrue(!exists("0"))
    }

    // ── empty states ─────────────────────────────────────────────────────────

    @Test
    fun `the empty built-in tab says there are no plans`() = runComposeUiTest {
        show(listOf(mine("b")))

        awaitShown(text("plans.empty"))

        assertTrue(exists("📋"))
        assertTrue(!exists("🤖"))
        assertTrue(!exists(text("plans.tab.my.plans.empty.hint")))
    }

    @Test
    fun `the empty my plans tab explains how to get plans`() = runComposeUiTest {
        show(listOf(builtIn("a")))
        awaitShown("Plan a")

        openMyPlans()

        awaitShown(text("plans.tab.my.plans.empty"))
        assertTrue(exists(text("plans.tab.my.plans.empty.hint")))
        assertTrue(exists("🤖"))
        assertTrue(!exists(text("plans.empty")))
    }

    // ── layout ───────────────────────────────────────────────────────────────

    @Test
    fun `cards sit two to a row and a lone card keeps the width of one`() = runComposeUiTest {
        show(listOf(builtIn("a"), builtIn("b"), builtIn("c")))
        awaitShown("Plan c")

        val first = cardBounds("Plan a")
        val second = cardBounds("Plan b")
        val third = cardBounds("Plan c")

        assertEquals(first.top, second.top)
        assertTrue(second.left > first.left)
        assertTrue(third.top > first.top)
        assertEquals(first.left, third.left)
        assertEquals(first.width, second.width, 1f)
        assertEquals(first.width, third.width, 1f)
    }

    @Test
    fun `cards in a row are as tall as the tallest one`() = runComposeUiTest {
        show(
            listOf(
                plan("a", description = "x ".repeat(300), isBuiltIn = true),
                builtIn("b"),
            ),
        )
        awaitShown("Plan b")

        assertEquals(cardBounds("Plan a").height, cardBounds("Plan b").height, 1f)
    }

    // ── cards ────────────────────────────────────────────────────────────────

    @Test
    fun `a card shows the icon the plan has`() = runComposeUiTest {
        show(listOf(plan("a", icon = "🚀", isBuiltIn = true)))

        awaitShown("Plan a")

        assertTrue(exists("🚀"))
        assertTrue(!exists("📋"))
    }

    @Test
    fun `a card without an icon shows the default one`() = runComposeUiTest {
        show(listOf(plan("a", icon = "  ", isBuiltIn = true)))

        awaitShown("Plan a")

        assertTrue(exists("📋"))
    }

    @Test
    fun `a card shows the description of the plan`() = runComposeUiTest {
        show(listOf(plan("a", description = "Summarizes the news", isBuiltIn = true)))

        awaitShown("Summarizes the news")
    }

    @Test
    fun `a card counts its steps and uses the singular for one`() = runComposeUiTest {
        show(listOf(plan("a", steps = 1, isBuiltIn = true), plan("b", steps = 3, isBuiltIn = true)))

        awaitShown("1 step")

        assertTrue(exists("3 steps"))
        assertTrue(!exists("1 steps"))
    }

    @Test
    fun `a card without steps counts zero steps`() = runComposeUiTest {
        show(listOf(plan("a", steps = 0, isBuiltIn = true)))

        awaitShown("0 steps")
    }

    @Test
    fun `every card has a run icon`() = runComposeUiTest {
        show(listOf(builtIn("a"), builtIn("b"), builtIn("c")))
        awaitShown("Plan c")

        assertEquals(3, onAllNodesWithContentDescription(text("plans.run")).fetchSemanticsNodes().size)
    }

    @Test
    fun `a team plan carries the shared chip`() = runComposeUiTest {
        show(listOf(team("a")))
        openMyPlans()

        awaitShown(text("directive.scope.team"))
    }

    @Test
    fun `a personal plan carries no shared chip`() = runComposeUiTest {
        show(listOf(mine("a")))
        openMyPlans()
        awaitShown("Plan a")

        assertTrue(!exists(text("directive.scope.team")))
    }

    @Test
    fun `clicking a card selects its plan`() = runComposeUiTest {
        val selected = mutableListOf<PlanDef>()
        val target = builtIn("b")
        show(listOf(builtIn("a"), target), onSelectPlan = { selected += it })
        awaitShown("Plan b")

        onNodeWithText("Plan b").performClick()

        assertEquals(listOf(target), selected)
    }

    // ── card menu ────────────────────────────────────────────────────────────

    @Test
    fun `every card has a menu`() = runComposeUiTest {
        show(listOf(builtIn("a"), builtIn("b")))
        awaitShown("Plan b")

        assertEquals(2, onAllNodesWithContentDescription("More options").fetchSemanticsNodes().size)
    }

    @Test
    fun `the menu of a personal plan duplicates, edits and deletes`() = runComposeUiTest {
        show(listOf(mine("a")))
        openMyPlans()
        awaitShown("Plan a")

        openCardMenu()

        assertTrue(exists(text("plans.duplicate")))
        assertTrue(exists(text("plans.editor.menu.edit")))
        assertTrue(exists(text("action.delete")))
    }

    @Test
    fun `the menu of a built-in plan only duplicates`() = runComposeUiTest {
        show(listOf(builtIn("a")))
        awaitShown("Plan a")

        openCardMenu()

        assertTrue(!exists(text("plans.editor.menu.edit")))
        assertTrue(!exists(text("action.delete")))
    }

    @Test
    fun `the menu of a team plan only duplicates`() = runComposeUiTest {
        show(listOf(team("a")))
        openMyPlans()
        awaitShown("Plan a")

        openCardMenu()

        assertTrue(!exists(text("plans.editor.menu.edit")))
        assertTrue(!exists(text("action.delete")))
    }

    @Test
    fun `opening the menu does not select the plan`() = runComposeUiTest {
        var selections = 0
        show(listOf(builtIn("a")), onSelectPlan = { selections++ })
        awaitShown("Plan a")

        openCardMenu()

        assertEquals(0, selections)
    }

    @Test
    fun `duplicate hands over the plan id and closes the menu`() = runComposeUiTest {
        val duplicated = mutableListOf<String>()
        var selections = 0
        show(listOf(builtIn("a")), onSelectPlan = { selections++ }, onDuplicatePlan = { duplicated += it })
        awaitShown("Plan a")
        openCardMenu()

        onNodeWithText(text("plans.duplicate")).performClick()

        assertEquals(listOf("a"), duplicated)
        waitUntil(timeoutMillis = 30_000) { !exists(text("plans.duplicate")) }
        assertEquals(0, selections)
    }

    @Test
    fun `edit hands over the plan id and closes the menu`() = runComposeUiTest {
        val edited = mutableListOf<String>()
        show(listOf(mine("a")), onEditPlan = { edited += it })
        openMyPlans()
        awaitShown("Plan a")
        openCardMenu()

        onNodeWithText(text("plans.editor.menu.edit")).performClick()

        assertEquals(listOf("a"), edited)
        waitUntil(timeoutMillis = 30_000) { !exists(text("plans.editor.menu.edit")) }
    }

    @Test
    fun `delete removes the plan, reloads the list and closes the menu`() = runComposeUiTest {
        show(listOf(mine("a")))
        openMyPlans()
        awaitShown("Plan a")
        openCardMenu()

        onNodeWithText(text("action.delete")).performClick()

        verify(planService, timeout(30_000)).deletePlan("a")
        verify(planService, timeout(30_000).times(2)).getPlans()
        waitUntil(timeoutMillis = 30_000) { !exists(text("action.delete")) }
    }
}
