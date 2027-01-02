/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.SkillTreeNode
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

@AskimoTestHome
class SkillsScreenStateTest {

    private fun newState(): Pair<SkillsScreenState, SkillRepository> {
        val repository = SkillRepository()
        return SkillsScreenState(repository) to repository
    }

    private fun SkillRepository.saveSkill(path: String, name: String): SkillDefinition = save(path, "---\nname: $name\ndescription: About $name\n---\nBody of $name\n")

    private fun allLeaves(nodes: List<SkillTreeNode>): List<SkillTreeNode.Leaf> = nodes.flatMap { node ->
        when (node) {
            is SkillTreeNode.Leaf -> listOf(node)
            is SkillTreeNode.Category -> allLeaves(node.children)
        }
    }

    @Test
    fun `selecting a plain file selects the leaf and clears the skill`() {
        val (state, repository) = newState()
        val alpha = repository.saveSkill("alpha/skill.md", "alpha")
        Files.writeString(AskimoHome.skillsDir().resolve("alpha/notes.txt"), "notes")
        val leaves = allLeaves(state.loadTree())
        val notes = leaves.single { it.name == "notes.txt" }
        state.selectSkill(alpha)

        state.selectFile(notes)

        assertEquals(notes, state.selectedLeaf)
        assertNull(state.selectedSkill)
    }

    @Test
    fun `selecting a skill entry file selects the skill and clears the leaf`() {
        val (state, repository) = newState()
        repository.saveSkill("alpha/skill.md", "alpha")
        Files.writeString(AskimoHome.skillsDir().resolve("alpha/notes.txt"), "notes")
        val leaves = allLeaves(state.loadTree())
        state.selectFile(leaves.single { it.name == "notes.txt" })
        val entry = leaves.single { it.isSkillEntry }

        state.selectFile(entry)

        assertEquals(entry.skill, state.selectedSkill)
        assertNotNull(state.selectedSkill)
        assertNull(state.selectedLeaf)
    }

    @Test
    fun `an entry file without a parsed skill is selected as a plain file`() {
        val (state, _) = newState()
        val unparsedEntry = SkillTreeNode.Leaf(
            name = "skill.md",
            path = "broken/skill.md",
            absolutePath = AskimoHome.skillsDir().resolve("broken/skill.md"),
            skill = null,
            isSkillEntry = true,
        )

        state.selectFile(unparsedEntry)

        assertEquals(unparsedEntry, state.selectedLeaf)
        assertNull(state.selectedSkill)
    }

    @Test
    fun `saving a skill refreshes the tree and selects the saved skill`() {
        val (state, repository) = newState()
        repository.saveSkill("alpha/skill.md", "alpha")
        val keyBefore = state.refreshKey

        state.saveSkill("alpha/skill.md", "---\nname: alpha\ndescription: Changed\n---\nNew body\n")

        assertEquals(keyBefore + 1, state.refreshKey)
        assertEquals("Changed", state.selectedSkill?.description)
        assertEquals("Changed", allLeaves(state.loadTree()).single { it.isSkillEntry }.skill?.description)
    }

    @Test
    fun `saving a file writes it, refreshes the tree and keeps the selection`() {
        val (state, repository) = newState()
        val alpha = repository.saveSkill("alpha/skill.md", "alpha")
        state.selectSkill(alpha)
        val file = AskimoHome.skillsDir().resolve("alpha/notes.txt")
        val keyBefore = state.refreshKey

        state.saveFile(file, "saved text")

        assertEquals("saved text", Files.readString(file))
        assertEquals(keyBefore + 1, state.refreshKey)
        assertEquals(alpha, state.selectedSkill)
    }

    @Test
    fun `a blank skill is created in a new folder and selected`() {
        val (state, _) = newState()

        state.createBlankSkill()

        val selected = checkNotNull(state.selectedSkill)
        assertEquals("New Skill", selected.name)
        assertTrue(Files.exists(selected.absolutePath))
        assertNull(state.selectedLeaf)
        assertTrue(allLeaves(state.loadTree()).any { it.isSkillEntry && it.skill?.name == "New Skill" })
    }

    @Test
    fun `deleting the selected skill clears the selection but deleting another keeps it`() {
        var catalogChanges = 0
        val repository = SkillRepository()
        val state = SkillsScreenState(repository) { catalogChanges++ }
        val alpha = repository.saveSkill("alpha/skill.md", "alpha")
        val beta = repository.saveSkill("beta/skill.md", "beta")
        state.selectSkill(alpha)

        state.deleteSkill(beta)
        assertEquals(1, catalogChanges)
        assertEquals(alpha, state.selectedSkill)
        assertFalse(Files.exists(beta.absolutePath))

        state.deleteSkill(alpha)
        assertEquals(2, catalogChanges)
        assertNull(state.selectedSkill)
        assertNull(state.selectedLeaf)
        assertFalse(Files.exists(alpha.absolutePath))
    }

    @Test
    fun `deleting a file clears only a matching leaf selection`() {
        val (state, repository) = newState()
        repository.saveSkill("alpha/skill.md", "alpha")
        val skillsDir = AskimoHome.skillsDir()
        Files.writeString(skillsDir.resolve("alpha/one.txt"), "1")
        Files.writeString(skillsDir.resolve("alpha/two.txt"), "2")
        val leaves = allLeaves(state.loadTree())
        val one = leaves.single { it.name == "one.txt" }
        state.selectFile(one)

        state.deleteFile("alpha/two.txt")
        assertEquals(one, state.selectedLeaf)
        assertFalse(Files.exists(skillsDir.resolve("alpha/two.txt")))

        state.deleteFile("alpha/one.txt")
        assertNull(state.selectedLeaf)
        assertFalse(Files.exists(skillsDir.resolve("alpha/one.txt")))
    }

    @Test
    fun `deleting a folder clears a selection inside it and keeps one outside`() {
        val (state, repository) = newState()
        val inside = repository.saveSkill("coding/alpha/skill.md", "alpha")
        val outside = repository.saveSkill("writing/beta/skill.md", "beta")

        state.selectSkill(outside)
        state.deleteFolder("coding")
        assertEquals(outside, state.selectedSkill)
        assertFalse(Files.exists(inside.absolutePath))

        val remaining = repository.saveSkill("coding/alpha/skill.md", "alpha")
        state.selectSkill(remaining)
        state.deleteFolder("coding")
        assertNull(state.selectedSkill)
    }

    @Test
    fun `deleting a folder clears a selected file inside it`() {
        val (state, repository) = newState()
        repository.saveSkill("alpha/skill.md", "alpha")
        Files.writeString(AskimoHome.skillsDir().resolve("alpha/notes.txt"), "notes")
        state.selectFile(allLeaves(state.loadTree()).single { it.name == "notes.txt" })

        state.deleteFolder("alpha")

        assertNull(state.selectedLeaf)
        assertTrue(state.loadTree().isEmpty())
    }

    @Test
    fun `deleting all skills clears the selection and the tree`() {
        var catalogChanges = 0
        val repository = SkillRepository()
        val state = SkillsScreenState(repository) { catalogChanges++ }
        state.selectSkill(repository.saveSkill("alpha/skill.md", "alpha"))
        repository.saveSkill("beta/skill.md", "beta")

        state.deleteAll()

        assertEquals(1, catalogChanges)
        assertNull(state.selectedSkill)
        assertNull(state.selectedLeaf)
        assertTrue(state.loadTree().isEmpty())
    }

    @Test
    fun `going home clears both selections`() {
        val (state, repository) = newState()
        state.selectSkill(repository.saveSkill("alpha/skill.md", "alpha"))

        state.goHome()

        assertNull(state.selectedSkill)
        assertNull(state.selectedLeaf)
    }

    @Test
    fun `creating a file selects it as a leaf and never overwrites an existing file`() {
        val (state, repository) = newState()
        state.selectSkill(repository.saveSkill("alpha/skill.md", "alpha"))

        state.createFile("alpha", "notes.md")

        val file = AskimoHome.skillsDir().resolve("alpha/notes.md")
        assertTrue(Files.exists(file))
        val leaf = checkNotNull(state.selectedLeaf)
        assertEquals("notes.md", leaf.name)
        assertEquals("alpha/notes.md", leaf.path)
        assertEquals(file, leaf.absolutePath)
        assertFalse(leaf.isSkillEntry)
        assertNull(state.selectedSkill)

        Files.writeString(file, "keep me")
        state.createFile("alpha", "notes.md")
        assertEquals("keep me", Files.readString(file))
    }

    @Test
    fun `creating a folder adds a directory under the parent and refreshes`() {
        val (state, repository) = newState()
        repository.saveSkill("alpha/skill.md", "alpha")
        val keyBefore = state.refreshKey

        state.createFolder("alpha", "examples")

        assertTrue(Files.isDirectory(AskimoHome.skillsDir().resolve("alpha/examples")))
        assertEquals(keyBefore + 1, state.refreshKey)
    }
}
