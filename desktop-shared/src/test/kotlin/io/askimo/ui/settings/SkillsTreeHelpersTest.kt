/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.SkillTreeNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class SkillsTreeHelpersTest {

    private val skillsDir: Path = Path.of("/skills")

    private val alpha = SkillDefinition(
        relativePath = "coding/alpha.md",
        name = "Alpha",
        description = "Reviews pull requests",
        content = "body",
        absolutePath = skillsDir.resolve("coding/alpha/skill.md"),
    )

    private fun leaf(path: String, skill: SkillDefinition? = null, isSkillEntry: Boolean = false) = SkillTreeNode.Leaf(
        name = path.substringAfterLast('/'),
        path = path,
        absolutePath = skillsDir.resolve(path),
        skill = skill,
        isSkillEntry = isSkillEntry,
    )

    private val tree: List<SkillTreeNode> = listOf(
        SkillTreeNode.Category(
            name = "coding",
            path = "coding",
            children = listOf(
                SkillTreeNode.Category(
                    name = "alpha",
                    path = "coding/alpha",
                    children = listOf(
                        leaf("coding/alpha/skill.md", alpha, isSkillEntry = true),
                        leaf("coding/alpha/notes.md"),
                    ),
                    isSkillFolder = true,
                    skill = alpha,
                ),
            ),
        ),
        SkillTreeNode.Category(
            name = "writing",
            path = "writing",
            children = listOf(leaf("writing/draft.md")),
        ),
    )

    private fun paths(nodes: List<SkillTreeNode>): List<String> = nodes.flatMap { node ->
        when (node) {
            is SkillTreeNode.Leaf -> listOf(node.path)
            is SkillTreeNode.Category -> listOf(node.path) + paths(node.children)
        }
    }

    @Test
    fun `front matter is stripped from the skill body`() {
        val raw = "---\nname: alpha\ndescription: about\n---\nline one\nline two\n"

        assertEquals("line one\nline two\n", stripFrontMatter(raw))
    }

    @Test
    fun `text without front matter is returned unchanged`() {
        assertEquals("just text\n---\nmore", stripFrontMatter("just text\n---\nmore"))
        assertEquals("", stripFrontMatter(""))
    }

    @Test
    fun `front matter that is never closed leaves the text unchanged`() {
        val raw = "---\nname: alpha\nbody without a closing fence"

        assertEquals(raw, stripFrontMatter(raw))
    }

    @Test
    fun `a leaf is selected by its own path or by its skill's path`() {
        val entry = leaf("coding/alpha/skill.md", alpha, isSkillEntry = true)
        val plain = leaf("coding/alpha/notes.md")

        assertTrue(isLeafSelected(entry, "coding/alpha/skill.md"))
        assertTrue(isLeafSelected(entry, alpha.relativePath))
        assertTrue(isLeafSelected(plain, "coding/alpha/notes.md"))
        assertFalse(isLeafSelected(plain, alpha.relativePath))
        assertFalse(isLeafSelected(plain, null))
        assertFalse(isLeafSelected(entry, null))
    }

    @Test
    fun `file emoji follows the extension`() {
        assertEquals("📄", fileTypeEmoji("notes.md"))
        assertEquals("☕", fileTypeEmoji("Helper.java"))
        assertEquals("☕", fileTypeEmoji("Helper.kt"))
        assertEquals("🔧", fileTypeEmoji("config.json"))
        assertEquals("📃", fileTypeEmoji("readme.txt"))
        assertEquals("📎", fileTypeEmoji("data.bin"))
    }

    @Test
    fun `a blank query returns the tree as is`() {
        assertSame(tree, filterSkillTree(tree, ""))
        assertSame(tree, filterSkillTree(tree, "   "))
    }

    @Test
    fun `a query keeps matching files under their ancestors only`() {
        val result = filterSkillTree(tree, "notes")

        assertEquals(listOf("coding", "coding/alpha", "coding/alpha/notes.md"), paths(result))
    }

    @Test
    fun `a query on a folder matches case-insensitively and ignores surrounding spaces`() {
        val result = filterSkillTree(tree, "  CODING ")

        assertEquals(
            listOf("coding", "coding/alpha", "coding/alpha/skill.md", "coding/alpha/notes.md"),
            paths(result),
        )
    }

    @Test
    fun `a query matches a skill's description`() {
        val result = filterSkillTree(tree, "pull requests")

        assertEquals(listOf("coding", "coding/alpha", "coding/alpha/skill.md"), paths(result))
    }

    @Test
    fun `a query that matches nothing returns an empty tree`() {
        assertTrue(filterSkillTree(tree, "zzz").isEmpty())
    }
}
