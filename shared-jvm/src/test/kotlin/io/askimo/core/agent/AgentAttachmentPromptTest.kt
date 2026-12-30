/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentAttachment
import kotlinx.serialization.json.Json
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

    @Test
    fun `inlines a selected range as a fenced block after the path list`() {
        val prompt = AgentAttachmentPrompt.compose(
            "fix this",
            listOf(
                AgentAttachment("a.kt"),
                AgentAttachment("src/Main.kt", startLine = 3, endLine = 4, selectedText = "val x = 1\nval y = 2\n"),
            ),
        )

        assertEquals(
            "fix this\n\n${AgentAttachmentPrompt.HEADER}\n- `a.kt`\n- `src/Main.kt` (lines 3-4)" +
                "\n\n${AgentAttachmentPrompt.SELECTIONS_HEADER}\n\n`src/Main.kt` lines 3-4:\n```kt\nval x = 1\nval y = 2\n```",
            prompt,
        )
    }

    @Test
    fun `uses a fence longer than any backtick run in the selection`() {
        val prompt = AgentAttachmentPrompt.compose(
            "explain",
            listOf(AgentAttachment("README.md", startLine = 7, endLine = 7, selectedText = "````\ncode\n````")),
        )

        assertTrue(prompt.contains("`README.md` lines 7:\n`````md\n````\ncode\n````\n`````"))
    }

    @Test
    fun `clips long selections and notes the truncation`() {
        val text = (1..AgentAttachmentPrompt.MAX_SELECTION_LINES + 5).joinToString("\n") { "line $it" }

        val (clipped, isTruncated) = AgentAttachmentPrompt.clipSelection(text)
        val prompt = AgentAttachmentPrompt.compose(
            "x",
            listOf(AgentAttachment("a.txt", startLine = 1, endLine = 205, selectedText = clipped, isTruncated = isTruncated)),
        )

        assertTrue(isTruncated)
        assertEquals(AgentAttachmentPrompt.MAX_SELECTION_LINES, clipped.lines().size)
        assertTrue(prompt.endsWith(AgentAttachmentPrompt.TRUNCATED_NOTE))
        assertEquals("abc" to false, AgentAttachmentPrompt.clipSelection("abc"))
    }

    @Test
    fun `labels ranges on the display name and key`() {
        assertEquals("Main.kt:12-30", AgentAttachment("src/Main.kt", startLine = 12, endLine = 30).displayName)
        assertEquals("src/Main.kt:5", AgentAttachment("src/Main.kt", startLine = 5, endLine = 5).key)
        assertEquals("src/Main.kt", AgentAttachment("src/Main.kt").key)
    }

    @Test
    fun `inlines a patch separately from workspace file attachments`() {
        val patch = AgentAttachment.patch("src/Main.kt", "--- a/src/Main.kt\n+++ b/src/Main.kt\n@@ -1 +1 @@\n-old\n+new\n")
        val prompt = AgentAttachmentPrompt.compose("review this", listOf(AgentAttachment("README.md"), patch))

        assertTrue(prompt.contains("${AgentAttachmentPrompt.HEADER}\n- `README.md`"))
        assertTrue(prompt.contains(AgentAttachmentPrompt.PATCHES_HEADER))
        assertTrue(prompt.contains("`src/Main.kt` diff:\n```diff\n--- a/src/Main.kt"))
        assertTrue(prompt.contains("-old\n+new\n```"))
    }

    @Test
    fun `clips oversized patches and notes truncation`() {
        val prompt = AgentAttachmentPrompt.compose(
            "review",
            listOf(AgentAttachment.patch("a.kt", "x".repeat(AgentAttachmentPrompt.MAX_PATCH_CHARS + 1))),
        )

        assertTrue(prompt.contains("x".repeat(AgentAttachmentPrompt.MAX_PATCH_CHARS)))
        assertTrue(prompt.endsWith(AgentAttachmentPrompt.PATCH_TRUNCATED_NOTE))
    }

    @Test
    fun `old serialized file attachments default to no patch`() {
        val attachment = Json.decodeFromString<AgentAttachment>("""{"relativePath":"src/Main.kt"}""")

        assertEquals(false, attachment.isPatch)
        assertEquals(null, attachment.patchContent)
    }

    @Test
    fun `gives a labelled patch its own heading and key`() {
        val label = "branch feature compared with origin/main, merge base abc1234"
        val branch = AgentAttachment.patch(".", "Full diff: git diff a b\n\ndiff --git a/x b/x\n", label)
        val prompt = AgentAttachmentPrompt.compose("review", listOf(branch))

        assertTrue(prompt.contains("${AgentAttachmentPrompt.labelledPatchHeader(label)}\n```diff\nFull diff: git diff a b\n"), prompt)
        assertTrue(!prompt.contains(AgentAttachmentPrompt.PATCHES_HEADER) && !prompt.contains("`.` diff:"), prompt)
        assertEquals("patch:$label:.", branch.key)
    }

    @Test
    fun `keeps unlabelled patches under the worktree heading next to a labelled one`() {
        val branch = AgentAttachment.patch(".", "+branch\n", "branch feature compared with main, merge base abc1234")
        val worktree = AgentAttachment.patch("src/Main.kt", "+worktree\n")
        val prompt = AgentAttachmentPrompt.compose("review", listOf(branch, worktree))

        assertTrue(prompt.contains("${AgentAttachmentPrompt.PATCHES_HEADER}\n\n`src/Main.kt` diff:\n```diff\n+worktree\n```"), prompt)
        assertTrue(prompt.contains("Git changes (branch feature compared with main, merge base abc1234):\n```diff\n+branch\n```"), prompt)
        assertEquals("patch:src/Main.kt", worktree.key)
    }

    @Test
    fun `old serialized patch attachments load without a label`() {
        val attachment = Json.decodeFromString<AgentAttachment>("""{"relativePath":"src/Main.kt","patchContent":"+new\n"}""")

        assertEquals(null, attachment.patchLabel)
        assertEquals("patch:src/Main.kt", attachment.key)
        assertTrue(AgentAttachmentPrompt.compose("review", listOf(attachment)).contains("${AgentAttachmentPrompt.PATCHES_HEADER}\n\n`src/Main.kt` diff:"))
    }
}
