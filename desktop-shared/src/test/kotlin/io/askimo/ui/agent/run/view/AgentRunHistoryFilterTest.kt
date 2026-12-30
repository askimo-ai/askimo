/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import io.askimo.core.agent.domain.AgentRunRecord
import kotlin.test.Test
import kotlin.test.assertEquals

class AgentRunHistoryFilterTest {
    private fun record(title: String, userInput: String) = AgentRunRecord(
        workspaceId = "ws",
        conversationId = title,
        title = title,
        userInput = userInput,
        response = "",
        error = null,
        activityLog = emptyList(),
    )

    private val history = listOf(
        record("Fix login bug", "the auth form crashes"),
        record("Refactor parser", "split the Lexer into files"),
    )

    @Test
    fun `blank query keeps every session`() {
        assertEquals(history, filterRunHistory(history, "  "))
    }

    @Test
    fun `query matches title or prompt ignoring case and surrounding spaces`() {
        assertEquals(listOf(history[0]), filterRunHistory(history, " LOGIN "))
        assertEquals(listOf(history[1]), filterRunHistory(history, "lexer"))
        assertEquals(emptyList(), filterRunHistory(history, "deploy"))
    }
}
