/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import io.askimo.core.plan.domain.PlanInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlanInputValidationTest {
    private val required = PlanInput(key = "topic", label = "Topic", isRequired = true)
    private val number = PlanInput(key = "count", label = "Count", type = "number")

    @Test
    fun `a required input needs a non blank value`() {
        assertEquals("Topic is required", planInputError(required, ""))
        assertEquals("Topic is required", planInputError(required, " \t"))
        assertNull(planInputError(required, "kotlin"))
    }

    @Test
    fun `an optional input accepts a blank value`() {
        assertNull(planInputError(PlanInput(key = "k", label = "K"), ""))
    }

    @Test
    fun `a number input needs a parsable value when one is given`() {
        assertNull(planInputError(number, ""))
        assertNull(planInputError(number, "42"))
        assertNull(planInputError(number, "-3.5"))
        assertEquals("Count must be a number", planInputError(number, "4x"))
        assertEquals("Count must be a number", planInputError(number, "1,5"))
    }

    @Test
    fun `required wins over number format for a blank required number`() {
        assertEquals("Count is required", planInputError(number.copy(isRequired = true), ""))
    }

    @Test
    fun `only text typed inputs skip number parsing`() {
        assertNull(planInputError(PlanInput(key = "k", label = "K", type = "text"), "not a number"))
    }

    @Test
    fun `validation collects one error per bad input in declaration order`() {
        val errors = validatePlanInputs(
            listOf(number, PlanInput(key = "note", label = "Note"), required),
            mapOf("count" to "oops"),
        )

        assertEquals(listOf("count", "topic"), errors.keys.toList())
        assertEquals("Count must be a number", errors["count"])
        assertEquals("Topic is required", errors["topic"])
    }

    @Test
    fun `validation of acceptable values yields no errors`() {
        assertEquals(
            emptyMap<String, String>(),
            validatePlanInputs(listOf(number, required), mapOf("count" to "7", "topic" to "x")),
        )
    }
}
