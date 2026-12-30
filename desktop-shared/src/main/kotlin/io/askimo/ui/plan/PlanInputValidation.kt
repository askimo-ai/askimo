/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.domain.PlanInput

/** Why [value] can't be used for [input], or null when it can. */
internal fun planInputError(input: PlanInput, value: String): String? = when {
    input.isRequired && value.isBlank() -> "${input.label} is required"
    input.type == "number" && value.isNotBlank() && value.toDoubleOrNull() == null -> "${input.label} must be a number"
    else -> null
}

/** Error message per input key for every input in [inputs] whose current entry in [values] is unusable. */
internal fun validatePlanInputs(inputs: List<PlanInput>, values: Map<String, String>): Map<String, String> = inputs
    .mapNotNull { input -> planInputError(input, values[input.key].orEmpty())?.let { input.key to it } }
    .toMap()
