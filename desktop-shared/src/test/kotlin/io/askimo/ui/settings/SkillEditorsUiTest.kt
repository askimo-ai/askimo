/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.PopularSkillRepos
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.SkillTreeNode
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

private const val FOCUS_TARGET = "focusTarget"

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class SkillEditorsUiTest {

    private fun createSkill(): SkillDefinition = SkillRepository().save(
        "alpha/skill.md",
        "---\nname: alpha\ndescription: About alpha\n---\nBody of alpha\n",
    )

    private fun createFileLeaf(name: String, content: String, isSkillEntry: Boolean = false): SkillTreeNode.Leaf {
        val file = AskimoHome.skillsDir().resolve("alpha/$name")
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
        return SkillTreeNode.Leaf(
            name = name,
            path = "alpha/$name",
            absolutePath = file,
            skill = null,
            isSkillEntry = isSkillEntry,
        )
    }

    /** Puts a second text field above [content] that a test can focus to make the editor's own field lose focus. */
    @Composable
    private fun withFocusTarget(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings()) {
            Column {
                BasicTextField(value = "", onValueChange = {}, modifier = Modifier.testTag(FOCUS_TARGET))
                content()
            }
        }
    }

    private fun ComposeUiTest.editorField(): SemanticsNodeInteraction = onNode(hasSetTextAction() and !hasTestTag(FOCUS_TARGET))

    private fun ComposeUiTest.loseFocus() = onNodeWithTag(FOCUS_TARGET).requestFocus()

    /** The file editor's text field saves once when it is first composed (it reports an unfocused state); forget that save. */
    private fun ComposeUiTest.discardInitialSaves(saves: MutableList<*>) {
        waitForIdle()
        saves.clear()
    }

    // ── skillEditorContent ───────────────────────────────────────────────────

    @Test
    fun `the skill editor shows the name and description`() = runComposeUiTest {
        val skill = createSkill()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { _, _ -> }) } }

        onNodeWithText("alpha").assertExists()
        onNodeWithText("About alpha").assertExists()
    }

    @Test
    fun `renaming a skill saves the entry file with the new name and the unchanged body`() = runComposeUiTest {
        val skill = createSkill()
        val saves = mutableListOf<Pair<String, String>>()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { path, content -> saves += path to content }) } }

        onNodeWithContentDescription("Edit name").performClick()
        editorField().performTextReplacement("  beta  ")
        onNodeWithContentDescription("Confirm").performClick()

        assertEquals(
            listOf("alpha/skill.md" to "---\nname: beta\ndescription: About alpha\n---\nBody of alpha\n"),
            saves,
        )
        onNodeWithText("beta").assertExists()
    }

    @Test
    fun `cancelling a name edit restores the name and saves nothing`() = runComposeUiTest {
        val skill = createSkill()
        val saves = mutableListOf<Pair<String, String>>()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { path, content -> saves += path to content }) } }

        onNodeWithContentDescription("Edit name").performClick()
        editorField().performTextReplacement("typo")
        onNodeWithContentDescription("Cancel").performClick()

        onNodeWithText("alpha").assertExists()
        assertTrue(saves.isEmpty())
        onNodeWithContentDescription("Edit name").performClick()
        editorField().assertTextEquals("alpha")
    }

    @Test
    fun `a blank name reverts to the previous name`() = runComposeUiTest {
        val skill = createSkill()
        val saves = mutableListOf<Pair<String, String>>()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { path, content -> saves += path to content }) } }

        onNodeWithContentDescription("Edit name").performClick()
        editorField().performTextReplacement("   ")
        onNodeWithContentDescription("Confirm").performClick()

        onNodeWithText("alpha").assertExists()
        assertEquals(1, saves.size)
        assertTrue(saves.single().second.startsWith("---\nname: alpha\n"))
    }

    @Test
    fun `editing the description saves it trimmed`() = runComposeUiTest {
        val skill = createSkill()
        val saves = mutableListOf<Pair<String, String>>()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { path, content -> saves += path to content }) } }

        onNodeWithContentDescription("Edit description").performClick()
        editorField().performTextReplacement("  New summary ")
        onNodeWithContentDescription("Confirm").performClick()

        assertEquals("---\nname: alpha\ndescription: New summary\n---\nBody of alpha\n", saves.single().second)
        onNodeWithText("New summary").assertExists()
    }

    @Test
    fun `a blank description is left out of the saved front matter`() = runComposeUiTest {
        val skill = createSkill()
        val saves = mutableListOf<Pair<String, String>>()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { path, content -> saves += path to content }) } }

        onNodeWithContentDescription("Edit description").performClick()
        editorField().performTextReplacement("")
        onNodeWithContentDescription("Confirm").performClick()

        assertEquals("---\nname: alpha\n---\nBody of alpha\n", saves.single().second)
        onNodeWithText(stringResource("settings.agents.editor.description")).assertExists()
    }

    @Test
    fun `the edit mode shows the body and saves it when the field loses focus`() = runComposeUiTest {
        val skill = createSkill()
        val saves = mutableListOf<Pair<String, String>>()
        setContent { withFocusTarget { skillEditorContent(skill, onSave = { path, content -> saves += path to content }) } }

        onNodeWithText(stringResource("settings.agents.editor.mode.edit")).performClick()
        editorField().assertTextEquals("Body of alpha\n")
        saves.clear()

        editorField().performTextInput("More. ")
        loseFocus()
        waitForIdle()

        val (path, content) = saves.last()
        assertEquals("alpha/skill.md", path)
        assertTrue(content.startsWith("---\nname: alpha\ndescription: About alpha\n---\n"))
        assertTrue(content.contains("More. "))
        assertTrue(content.contains("Body of alpha"))
    }

    // ── fileEditorContent ────────────────────────────────────────────────────

    @Test
    fun `the file editor shows the file content and a line count`() = runComposeUiTest {
        val leaf = createFileLeaf("notes.txt", "one\ntwo\nthree")
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { _, _ -> }) } }

        editorField().assertTextEquals("one\ntwo\nthree")
        onNodeWithText(stringResource("settings.agents.editor.line.count.plural").replace("{0}", "3")).assertExists()
    }

    @Test
    fun `a single line is counted in the singular`() = runComposeUiTest {
        val leaf = createFileLeaf("one.txt", "only")
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { _, _ -> }) } }

        onNodeWithText(stringResource("settings.agents.editor.line.count").replace("{0}", "1")).assertExists()
    }

    @Test
    fun `only markdown files get the read and edit toggle`() = runComposeUiTest {
        val txt = createFileLeaf("notes.txt", "text")
        val md = createFileLeaf("notes.md", "# Title")
        val shown = mutableStateOf(txt)
        setContent { withFocusTarget { fileEditorContent(shown.value, onSave = { _, _ -> }) } }
        onNodeWithText(stringResource("settings.agents.editor.mode.read")).assertDoesNotExist()

        runOnIdle { shown.value = md }

        onNodeWithText(stringResource("settings.agents.editor.mode.read")).assertExists()
        onNodeWithText(stringResource("settings.agents.editor.mode.edit")).assertExists()
    }

    @Test
    fun `renaming a file moves it on disk and reports the new path`() = runComposeUiTest {
        val leaf = createFileLeaf("notes.txt", "keep me")
        val saves = mutableListOf<Pair<Path, String>>()
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { path, content -> saves += path to content }) } }
        discardInitialSaves(saves)

        onNodeWithContentDescription("Rename file").performClick()
        onNode(hasSetTextAction() and hasText("notes.txt")).performTextReplacement("renamed.txt")
        onNodeWithContentDescription("Confirm rename").performClick()

        val renamed = leaf.absolutePath.resolveSibling("renamed.txt")
        assertFalse(Files.exists(leaf.absolutePath))
        assertEquals("keep me", Files.readString(renamed))
        assertEquals(listOf(renamed to "keep me"), saves)
        onNodeWithText("renamed.txt").assertExists()
    }

    @Test
    fun `cancelling a rename leaves the file alone`() = runComposeUiTest {
        val leaf = createFileLeaf("notes.txt", "keep me")
        val saves = mutableListOf<Pair<Path, String>>()
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { path, content -> saves += path to content }) } }
        discardInitialSaves(saves)

        onNodeWithContentDescription("Rename file").performClick()
        onNode(hasSetTextAction() and hasText("notes.txt")).performTextReplacement("other.txt")
        onNodeWithContentDescription("Cancel rename").performClick()

        assertTrue(Files.exists(leaf.absolutePath))
        assertFalse(Files.exists(leaf.absolutePath.resolveSibling("other.txt")))
        assertTrue(saves.isEmpty())
        onNodeWithText("notes.txt").assertExists()
    }

    @Test
    fun `renaming a file to its own name does nothing`() = runComposeUiTest {
        val leaf = createFileLeaf("notes.txt", "keep me")
        val saves = mutableListOf<Pair<Path, String>>()
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { path, content -> saves += path to content }) } }
        discardInitialSaves(saves)

        onNodeWithContentDescription("Rename file").performClick()
        onNodeWithContentDescription("Confirm rename").performClick()

        assertTrue(Files.exists(leaf.absolutePath))
        assertTrue(saves.isEmpty())
    }

    @Test
    fun `a skill entry file cannot be renamed`() = runComposeUiTest {
        val leaf = createFileLeaf("skill.md", "# entry", isSkillEntry = true)
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { _, _ -> }) } }

        onNodeWithContentDescription("Rename file").assertDoesNotExist()
    }

    @Test
    fun `typing in a file writes it when the field loses focus`() = runComposeUiTest {
        val leaf = createFileLeaf("notes.txt", "start")
        val saves = mutableListOf<Pair<Path, String>>()
        setContent { withFocusTarget { fileEditorContent(leaf, onSave = { path, content -> saves += path to content }) } }
        discardInitialSaves(saves)

        editorField().performTextReplacement("start more")
        assertEquals("start", Files.readString(leaf.absolutePath))
        loseFocus()
        waitForIdle()

        assertEquals(listOf(leaf.absolutePath to "start more"), saves)
        assertEquals("start more", Files.readString(leaf.absolutePath))
    }

    // ── skillsMainContent ────────────────────────────────────────────────────

    @Test
    fun `without skills the main content shows the directory and the empty state`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsMainContent(
                    selectedSkill = null,
                    selectedLeaf = null,
                    onSaveSkill = { _, _ -> },
                    onSaveFile = { _, _ -> },
                    hasSkills = false,
                )
            }
        }

        onNodeWithText(stringResource("settings.agents.directory")).assertExists()
        onNodeWithText(AskimoHome.skillsDir().toString()).assertExists()
        onNodeWithText(stringResource("settings.agents.empty")).assertExists()
        onNodeWithText(stringResource("settings.agents.select.prompt")).assertDoesNotExist()
        onNodeWithText(stringResource("settings.agents.breadcrumb.home")).assertDoesNotExist()
    }

    @Test
    fun `with skills but no selection the main content asks to pick one`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsMainContent(
                    selectedSkill = null,
                    selectedLeaf = null,
                    onSaveSkill = { _, _ -> },
                    onSaveFile = { _, _ -> },
                    hasSkills = true,
                )
            }
        }

        onNodeWithText(stringResource("settings.agents.select.prompt")).assertExists()
        onNodeWithText(stringResource("settings.agents.empty")).assertDoesNotExist()
        onNodeWithText(stringResource("settings.agents.directory")).assertDoesNotExist()
    }

    @Test
    fun `the popular repository buttons report the repository url`() = runComposeUiTest {
        val imported = mutableListOf<String>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsMainContent(
                    selectedSkill = null,
                    selectedLeaf = null,
                    onSaveSkill = { _, _ -> },
                    onSaveFile = { _, _ -> },
                    hasSkills = true,
                    onImportPopularRepo = { imported += it },
                )
            }
        }

        onNodeWithText(PopularSkillRepos.all.first().name).assertExists()
        onAllNodesWithText(stringResource("settings.agents.import.github.button")).onFirst().performClick()

        assertEquals(listOf(PopularSkillRepos.all.first().url), imported)
    }

    @Test
    fun `a selected skill shows its editor and a breadcrumb back home`() = runComposeUiTest {
        val skill = createSkill()
        var wentHome = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsMainContent(
                    selectedSkill = skill,
                    selectedLeaf = null,
                    onSaveSkill = { _, _ -> },
                    onSaveFile = { _, _ -> },
                    hasSkills = true,
                    onNavigateHome = { wentHome++ },
                )
            }
        }

        onNodeWithText(stringResource("settings.agents.editor.system.prompt")).assertExists()
        onNodeWithText(stringResource("settings.agents.select.prompt")).assertDoesNotExist()

        onNodeWithText(stringResource("settings.agents.breadcrumb.home")).performClick()

        assertEquals(1, wentHome)
    }

    @Test
    fun `a selected file shows the file editor under its name`() = runComposeUiTest {
        val leaf = createFileLeaf("notes.txt", "hello")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsMainContent(
                    selectedSkill = null,
                    selectedLeaf = leaf,
                    onSaveSkill = { _, _ -> },
                    onSaveFile = { _, _ -> },
                    hasSkills = true,
                )
            }
        }

        onNodeWithText(stringResource("settings.agents.breadcrumb.home")).assertExists()
        onNodeWithText(stringResource("settings.agents.editor.line.count").replace("{0}", "1")).assertExists()
        onNodeWithText(stringResource("settings.agents.editor.system.prompt")).assertDoesNotExist()
    }

    @Test
    fun `a selected skill wins over a selected file`() = runComposeUiTest {
        val skill = createSkill()
        val leaf = createFileLeaf("notes.txt", "hello")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                skillsMainContent(
                    selectedSkill = skill,
                    selectedLeaf = leaf,
                    onSaveSkill = { _, _ -> },
                    onSaveFile = { _, _ -> },
                    hasSkills = true,
                )
            }
        }

        onNodeWithText(stringResource("settings.agents.editor.system.prompt")).assertExists()
        onNodeWithText(stringResource("settings.agents.editor.line.count").replace("{0}", "1")).assertDoesNotExist()
    }
}
