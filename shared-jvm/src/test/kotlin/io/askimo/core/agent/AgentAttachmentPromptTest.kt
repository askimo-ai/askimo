/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentAttachment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentAttachmentPromptTest {

    @Test
    fun `returns the text unchanged when nothing is attached`() {
        assertEquals("explain this", AgentAttachmentPrompt.compose("explain this", emptyList()))
    }

    @Test
    fun `appends a path block after the user text in attachment order`() {
        val prompt = AgentAttachmentPrompt.compose(
            "review these",
            listOf(AgentAttachment("src/Main.kt", 10), AgentAttachment("docs/README.md", 5)),
        )

        assertEquals(
            "review these\n\n${AgentAttachmentPrompt.HEADER}\n- `src/Main.kt`\n- `docs/README.md`",
            prompt,
        )
    }

    @Test
    fun `keeps a leading slash command first`() {
        val prompt = AgentAttachmentPrompt.compose("/review the diff", listOf(AgentAttachment("a.kt")))

        assertTrue(prompt.startsWith("/review the diff"))
    }

    @Test
    fun `does not leave trailing blank lines between text and block`() {
        val prompt = AgentAttachmentPrompt.compose("hello\n\n", listOf(AgentAttachment("a.kt")))

        assertTrue(prompt.startsWith("hello\n\n${AgentAttachmentPrompt.HEADER}"))
    }

    @Test
    fun `derives the file name from the relative path`() {
        assertEquals("Main.kt", AgentAttachment("src/main/Main.kt").fileName)
        assertEquals("README.md", AgentAttachment("README.md").fileName)
    }
}
