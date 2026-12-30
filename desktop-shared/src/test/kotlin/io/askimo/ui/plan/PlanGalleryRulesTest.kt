/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanScope
import io.askimo.core.plan.domain.PlanStep
import io.askimo.core.plan.domain.WorkflowNode
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlanGalleryRulesTest {
    private fun plan(
        id: String,
        icon: String = "",
        isBuiltIn: Boolean = false,
        scope: PlanScope = PlanScope.PERSONAL,
    ) = PlanDef(
        id = id,
        name = id,
        icon = icon,
        steps = mapOf("s" to PlanStep(id = "s", message = "hi")),
        workflow = WorkflowNode.Step("s"),
        isBuiltIn = isBuiltIn,
        scope = scope,
    )

    private val builtIn = plan("built-in", isBuiltIn = true)
    private val personal = plan("personal")
    private val team = plan("team", scope = PlanScope.TEAM)

    // ── visibleGalleryPlans ──────────────────────────────────────────────────

    @Test
    fun `the built-in tab lists only the built-in plans in order`() {
        val second = plan("second", isBuiltIn = true)

        assertEquals(listOf(builtIn, second), visibleGalleryPlans(listOf(builtIn, personal, second, team), showingBuiltIn = true))
    }

    @Test
    fun `the my plans tab lists the personal and team plans in order`() {
        assertEquals(listOf(personal, team), visibleGalleryPlans(listOf(builtIn, personal, team), showingBuiltIn = false))
    }

    @Test
    fun `a tab can come out empty`() {
        assertTrue(visibleGalleryPlans(listOf(builtIn), showingBuiltIn = false).isEmpty())
        assertTrue(visibleGalleryPlans(listOf(personal, team), showingBuiltIn = true).isEmpty())
        assertTrue(visibleGalleryPlans(emptyList(), showingBuiltIn = true).isEmpty())
    }

    // ── isPlanEditable ───────────────────────────────────────────────────────

    @Test
    fun `only a personal plan is editable`() {
        assertTrue(isPlanEditable(personal))
        assertFalse(isPlanEditable(builtIn))
        assertFalse(isPlanEditable(team))
    }

    @Test
    fun `a built-in plan stays read-only whatever its scope`() {
        assertFalse(isPlanEditable(plan("a", isBuiltIn = true, scope = PlanScope.PERSONAL)))
        assertFalse(isPlanEditable(plan("b", isBuiltIn = true, scope = PlanScope.TEAM)))
    }

    // ── planStepsLabel ───────────────────────────────────────────────────────

    @Test
    fun `one step is singular and every other count is plural`() {
        assertEquals("1 step", planStepsLabel(1))
        assertEquals("0 steps", planStepsLabel(0))
        assertEquals("2 steps", planStepsLabel(2))
        assertEquals("12 steps", planStepsLabel(12))
    }

    // ── planIcon ─────────────────────────────────────────────────────────────

    @Test
    fun `the plan's own icon wins`() {
        assertEquals("🚀", planIcon(plan("a", icon = "🚀")))
    }

    @Test
    fun `a blank icon falls back to the default`() {
        assertEquals(DEFAULT_PLAN_ICON, planIcon(plan("a", icon = "")))
        assertEquals(DEFAULT_PLAN_ICON, planIcon(plan("b", icon = "   ")))
    }
}
