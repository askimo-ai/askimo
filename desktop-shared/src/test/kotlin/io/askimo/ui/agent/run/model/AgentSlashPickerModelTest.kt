/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.SkillVisibility
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class AgentSlashPickerModelTest {

    @Test
    fun `detects slash token at cursor but not a slash in an earlier word`() {
        val active = findAgentSlashToken(TextFieldValue("/review", selection = TextRange(7)))
        assertEquals(AgentSlashToken(start = 0, end = 7, query = "review"), active)

        assertNull(findAgentSlashToken(TextFieldValue("review /agentic", selection = TextRange(5))))
        assertNull(findAgentSlashToken(TextFieldValue("review text", selection = TextRange(7))))
    }

    @Test
    fun `filters by entry name and description without changing source ordering`() {
        val entries = listOf(
            entry("project-review", "Reviews the workspace", AgentSlashSource.AGENT_PROJECT),
            entry("askimo-write", "Reviews and drafts text", AgentSlashSource.ASKIMO),
        )

        assertEquals(
            listOf("askimo-write", "project-review"),
            filterAgentSlashEntries(entries, "review").map { it.name },
        )
        assertEquals(listOf("askimo-write"), filterAgentSlashEntries(entries, "draft").map { it.name })
    }

    @Test
    fun `replaces the full slash token and preserves surrounding input`() {
        val current = TextFieldValue("goal /review then", selection = TextRange(12))
        val token = checkNotNull(findAgentSlashToken(current))
        val updated = replaceAgentSlashToken(current, token, entry("Code-Reviewer", "", AgentSlashSource.ASKIMO))

        assertEquals("goal /Code-Reviewer then", updated.text)
        assertEquals(19, updated.selection.start)
        assertTrue(updated.selection.collapsed)
    }

    @Test
    fun `tags a native skill matching an Askimo name or slug`() {
        val skill = SkillDefinition(
            relativePath = "reviews/code-reviewer.md",
            name = "Code Reviewer",
            description = "Askimo skill",
            visibility = SkillVisibility.PRIVATE,
            content = "Review",
            absolutePath = Path.of("/skills/reviews/code-reviewer/SKILL.md"),
        )
        val entries = mergeAskimoSlashEntries(
            entries = listOf(
                entry("Code-Reviewer", "CLI description", AgentSlashSource.AGENT_PROJECT),
                entry("other-project-skill", "External skill", AgentSlashSource.AGENT_PROJECT),
            ),
            skills = listOf(skill),
            nativeDiscovery = true,
        )

        assertEquals(AgentSlashSource.ASKIMO, entries.first().source)
        assertEquals("Askimo skill", entries.first().description)
        assertEquals(Path.of("/skills/reviews/code-reviewer").toString(), entries.first().location)
        assertEquals(AgentSlashSource.AGENT_PROJECT, entries.last().source)
    }

    @Test
    fun `selects only skills explicitly invoked for a Copilot turn`() {
        val selected = SkillDefinition(
            relativePath = "reviews/code-reviewer.md",
            name = "Code Reviewer",
            content = "Review",
            absolutePath = Path.of("/skills/reviews/code-reviewer/SKILL.md"),
        )
        val unused = selected.copy(relativePath = "docs/doc-writer.md", name = "Doc Writer")

        assertEquals(
            listOf(selected),
            skillsExplicitlyInvoked("/code-reviewer review this", listOf(selected, unused)),
        )
        assertTrue(skillsExplicitlyInvoked("Please review this", listOf(selected, unused)).isEmpty())
        assertTrue(skillsExplicitlyInvoked("/unknown do this", listOf(selected, unused)).isEmpty())
    }

    private fun entry(name: String, description: String, source: AgentSlashSource) = AgentSlashEntry(
        name = name,
        description = description,
        source = source,
        isInvocable = source != AgentSlashSource.AGENT_BUILTIN,
    )
}
