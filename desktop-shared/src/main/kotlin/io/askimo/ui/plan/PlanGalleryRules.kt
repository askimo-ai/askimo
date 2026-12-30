/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanScope

/** The plans a gallery tab lists: the built-in ones on the first tab, all others (personal and team) on the second. */
internal fun visibleGalleryPlans(plans: List<PlanDef>, showingBuiltIn: Boolean): List<PlanDef> = plans.filter { it.isBuiltIn == showingBuiltIn }

/**
 * Whether the user may edit or delete [plan]. Team plans are admin-managed and read-only on the client, so
 * only the user's own plans qualify; built-in plans can be duplicated but not changed.
 */
internal fun isPlanEditable(plan: PlanDef): Boolean = !plan.isBuiltIn && plan.scope != PlanScope.TEAM

internal fun planStepsLabel(stepCount: Int): String = "$stepCount ${if (stepCount == 1) "step" else "steps"}"

internal const val DEFAULT_PLAN_ICON = "📋"

internal fun planIcon(plan: PlanDef): String = plan.icon.ifBlank { DEFAULT_PLAN_ICON }
