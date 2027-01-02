/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.datetime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

class DateTimeToolsTest {

    @Test
    fun `date difference preserves direction and approximate duration formatting`() {
        val from = LocalDate.of(2024, 1, 1)
        val cases = listOf(
            Triple(0L, "same day", "same day"),
            Triple(1L, "after", "1 day after"),
            Triple(-1L, "before", "1 day before"),
            Triple(30L, "after", "1 month after"),
            Triple(365L, "after", "1 year after"),
            Triple(396L, "after", "1 year, 1 month, 1 day after"),
            Triple(-791L, "before", "2 years, 2 months, 1 day before"),
        )
        cases.forEach { (days, direction, humanReadable) ->
            val to = from.plusDays(days)
            val response = Json.parseToJsonElement(DateTimeTools.calculateDateDiff(from.toString(), to.toString())).jsonObject
            val metadata = response.getValue("metadata").jsonObject

            assertEquals("true", response.getValue("success").jsonPrimitive.content)
            assertEquals(
                "Date difference: $from → $to\nDifference: $days day${if (kotlin.math.abs(days) != 1L) "s" else ""} ($humanReadable)",
                response.getValue("output").jsonPrimitive.content,
            )
            assertEquals(from.toString(), metadata.getValue("from_date").jsonPrimitive.content)
            assertEquals(to.toString(), metadata.getValue("to_date").jsonPrimitive.content)
            assertEquals(days.toString(), metadata.getValue("days").jsonPrimitive.content)
            assertEquals(kotlin.math.abs(days).toString(), metadata.getValue("absolute_days").jsonPrimitive.content)
            assertEquals(direction, metadata.getValue("direction").jsonPrimitive.content)
            assertEquals(humanReadable, metadata.getValue("human_readable").jsonPrimitive.content)
        }
    }

    @Test
    fun `invalid date returns the existing failure response`() {
        val response = Json.parseToJsonElement(DateTimeTools.calculateDateDiff("invalid", "2024-01-01")).jsonObject
        val metadata = response.getValue("metadata").jsonObject

        assertEquals("false", response.getValue("success").jsonPrimitive.content)
        assertEquals("Invalid date format. Use ISO format 'yyyy-MM-dd', e.g. '2026-04-07'.", response.getValue("error").jsonPrimitive.content)
        assertEquals("invalid", metadata.getValue("fromDate").jsonPrimitive.content)
        assertEquals("2024-01-01", metadata.getValue("toDate").jsonPrimitive.content)
    }
}
