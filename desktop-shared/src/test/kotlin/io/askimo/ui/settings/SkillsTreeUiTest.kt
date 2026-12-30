/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.SkillTreeNode
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class SkillsTreeUiTest {

    private val skillsDir: Path = Path.of("/skills")

    private val alpha = SkillDefinition(
        relativePath = "coding/alpha/skill.md",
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

    private val notes = leaf("writing/notes.md")
    private val skillEntry = leaf("coding/alpha/skill.md", alpha, isSkillEntry = true)

    private val plainFolder = SkillTreeNode.Category(
        name = "writing",
        path = "writing",
        children = listOf(notes),
    )

    private val skillFolder = SkillTreeNode.Category(
        name = "alpha",
        path = "coding/alpha",
        children = listOf(skillEntry),
        isSkillFolder = true,
        skill = alpha,
    )

    private class Recorder {
        val selectedSkills = mutableListOf<SkillDefinition>()
        val selectedFiles = mutableListOf<SkillTreeNode.Leaf>()
        val deletedSkills = mutableListOf<SkillDefinition>()
        val deletedFiles = mutableListOf<String>()
        val deletedFolders = mutableListOf<String>()
        val addFileIn = mutableListOf<String>()
        val addFolderIn = mutableListOf<String>()

        val actions = SkillTreeActions(
            onSelectSkill = { selectedSkills += it },
            onSelectFile = { selectedFiles += it },
            onDeleteSkill = { deletedSkills += it },
            onDeleteFile = { deletedFiles += it },
            onDeleteFolder = { deletedFolders += it },
            onAddFileInFolder = { addFileIn += it },
            onAddFolderInFolder = { addFolderIn += it },
        )
    }

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings()) { content() }
    }

    @Test
    fun `clicking a file selects it`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("notes.md").performClick()

        assertEquals(listOf(notes), recorder.selectedFiles)
    }

    @Test
    fun `clicking a plain folder toggles its children`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }
        onNodeWithText("notes.md").assertExists()

        onNodeWithText("writing").performClick()
        onNodeWithText("notes.md").assertDoesNotExist()

        onNodeWithText("writing").performClick()
        onNodeWithText("notes.md").assertExists()
        assertTrue(recorder.selectedSkills.isEmpty())
    }

    @Test
    fun `a forced expansion ignores folder toggling, also once it ends`() = runComposeUiTest {
        val recorder = Recorder()
        val forced = mutableStateOf(true)
        setContent {
            themed {
                skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions, forceExpanded = forced.value)
            }
        }

        onNodeWithText("writing").performClick()
        onNodeWithText("notes.md").assertExists()

        runOnIdle { forced.value = false }

        onNodeWithText("notes.md").assertExists()
    }

    @Test
    fun `the arrow collapses and expands a folder`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithContentDescription("Collapse").performClick()
        onNodeWithText("notes.md").assertDoesNotExist()

        onNodeWithContentDescription("Expand").performClick()
        onNodeWithText("notes.md").assertExists()
    }

    @Test
    fun `clicking a skill folder selects its skill instead of toggling`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(skillFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("alpha").performClick()

        assertEquals(listOf(alpha), recorder.selectedSkills)
        onNodeWithText("skill.md").assertExists()
    }

    @Test
    fun `the delete button of a file asks for confirmation before deleting`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("notes.md").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText(stringResource("settings.agents.delete.file.title")).assertExists()
        assertTrue(recorder.deletedFiles.isEmpty())

        onNodeWithText(stringResource("action.delete")).performClick()

        assertEquals(listOf("writing/notes.md"), recorder.deletedFiles)
        onNodeWithText(stringResource("settings.agents.delete.file.title")).assertDoesNotExist()
    }

    @Test
    fun `cancelling the file delete confirmation deletes nothing`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("notes.md").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText(stringResource("action.cancel")).performClick()

        assertTrue(recorder.deletedFiles.isEmpty())
        onNodeWithText(stringResource("settings.agents.delete.file.title")).assertDoesNotExist()
    }

    @Test
    fun `a file that carries a skill is deleted through the skill callback`() = runComposeUiTest {
        val recorder = Recorder()
        val supplement = leaf("coding/alpha/extra.md", alpha)
        val folder = SkillTreeNode.Category("alpha", "coding/alpha", listOf(supplement))
        setContent { themed { skillTreeNodeItem(folder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("extra.md").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText(stringResource("action.delete")).performClick()

        assertEquals(listOf(alpha), recorder.deletedSkills)
        assertTrue(recorder.deletedFiles.isEmpty())
    }

    @Test
    fun `a skill entry file has no delete button`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(skillFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("skill.md").performMouseInput { moveTo(center) }

        onNodeWithContentDescription("Delete").assertDoesNotExist()
    }

    @Test
    fun `a skill entry file shows its description`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(skillFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("Reviews pull requests", substring = true).assertExists()
    }

    @Test
    fun `folder actions only show while the folder is hovered`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }
        onNodeWithContentDescription("Delete").assertDoesNotExist()

        onNodeWithText("writing").performMouseInput { moveTo(center) }

        onNodeWithContentDescription("Add").assertExists()
        onNodeWithContentDescription("Open folder").assertExists()
        onNodeWithContentDescription("Delete").assertExists()
    }

    @Test
    fun `the folder add menu reports the folder for a new file or a new folder`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("writing").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Add").performClick()
        onNodeWithText(stringResource("settings.agents.add.file")).performClick()
        assertEquals(listOf("writing"), recorder.addFileIn)

        onNodeWithText("writing").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Add").performClick()
        onNodeWithText(stringResource("settings.agents.add.folder")).performClick()
        assertEquals(listOf("writing"), recorder.addFolderIn)
    }

    @Test
    fun `deleting a folder asks for confirmation first`() = runComposeUiTest {
        val recorder = Recorder()
        setContent { themed { skillTreeNodeItem(plainFolder, selectedSkillPath = null, actions = recorder.actions) } }

        onNodeWithText("writing").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText(stringResource("settings.agents.delete.folder.title")).assertExists()
        assertTrue(recorder.deletedFolders.isEmpty())

        onNodeWithText(stringResource("action.delete")).performClick()

        assertEquals(listOf("writing"), recorder.deletedFolders)
    }

    @Test
    fun `the panel lists the tree, and an empty tree shows the empty message`() = runComposeUiTest {
        val tree = mutableStateOf<List<SkillTreeNode>>(listOf(plainFolder))
        setContent {
            themed {
                skillsTreePanel(
                    tree = tree.value,
                    selectedSkill = null,
                    onSelectSkill = {},
                    onSelectFile = {},
                    onDeleteSkill = {},
                    onCollapse = {},
                    onNewSkill = {},
                )
            }
        }
        onNodeWithText("notes.md").assertExists()

        runOnIdle { tree.value = emptyList() }

        onNodeWithText(stringResource("settings.agents.empty")).assertExists()
    }

    @Test
    fun `searching filters the tree and shows a message when nothing matches`() = runComposeUiTest {
        val tree = listOf(plainFolder, skillFolder)
        setContent {
            themed {
                skillsTreePanel(
                    tree = tree,
                    selectedSkill = null,
                    onSelectSkill = {},
                    onSelectFile = {},
                    onDeleteSkill = {},
                    onCollapse = {},
                    onNewSkill = {},
                )
            }
        }
        onNodeWithText("notes.md").assertExists()
        onNodeWithText("skill.md").assertExists()

        onNode(hasSetTextAction()).performTextInput("notes")
        onNodeWithText("notes.md").assertExists()
        onNodeWithText("skill.md").assertDoesNotExist()

        onNodeWithContentDescription(stringResource("agents.view.search.clear")).performClick()
        onNodeWithText("skill.md").assertExists()

        onNode(hasSetTextAction()).performTextInput("zzz")
        onNodeWithText(stringResource("agents.view.empty.search")).assertExists()
    }

    @Test
    fun `the add menu offers a new skill and both imports`() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent {
            themed {
                skillsTreePanel(
                    tree = emptyList(),
                    selectedSkill = null,
                    onSelectSkill = {},
                    onSelectFile = {},
                    onDeleteSkill = {},
                    onCollapse = {},
                    onNewSkill = { calls += "new" },
                    onImportFromGitHub = { calls += "github" },
                    onImportFromZip = { calls += "zip" },
                )
            }
        }

        onNodeWithContentDescription("Add").performClick()
        onNodeWithText(stringResource("settings.agents.new.skill")).performClick()
        onNodeWithContentDescription("Add").performClick()
        onNodeWithText(stringResource("settings.agents.import.github")).performClick()
        onNodeWithContentDescription("Add").performClick()
        onNodeWithText(stringResource("settings.agents.import.zip")).performClick()

        assertEquals(listOf("new", "github", "zip"), calls)
    }

    @Test
    fun `the header buttons export and collapse`() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent {
            themed {
                skillsTreePanel(
                    tree = emptyList(),
                    selectedSkill = null,
                    onSelectSkill = {},
                    onSelectFile = {},
                    onDeleteSkill = {},
                    onCollapse = { calls += "collapse" },
                    onNewSkill = {},
                    onExportAll = { calls += "export" },
                )
            }
        }

        onNodeWithContentDescription(stringResource("settings.agents.export.all")).performClick()
        onNodeWithContentDescription("Collapse").performClick()

        assertEquals(listOf("export", "collapse"), calls)
    }

    @Test
    fun `deleting all skills needs a confirmation`() = runComposeUiTest {
        var deletedAll = 0
        setContent {
            themed {
                skillsTreePanel(
                    tree = listOf(plainFolder),
                    selectedSkill = null,
                    onSelectSkill = {},
                    onSelectFile = {},
                    onDeleteSkill = {},
                    onCollapse = {},
                    onNewSkill = {},
                    onDeleteAll = { deletedAll++ },
                )
            }
        }

        onNodeWithContentDescription("Delete all skills").performClick()
        onNodeWithText(stringResource("action.cancel")).performClick()
        assertEquals(0, deletedAll)

        onNodeWithContentDescription("Delete all skills").performClick()
        onNodeWithText(stringResource("settings.agents.delete.all.title")).assertExists()
        onNodeWithText(stringResource("action.delete")).performClick()

        assertEquals(1, deletedAll)
    }

    @Test
    fun `selecting through the panel reports the clicked file and folder skill`() = runComposeUiTest {
        val recorder = Recorder()
        setContent {
            themed {
                skillsTreePanel(
                    tree = listOf(plainFolder, skillFolder),
                    selectedSkill = null,
                    onSelectSkill = { recorder.selectedSkills += it },
                    onSelectFile = { recorder.selectedFiles += it },
                    onDeleteSkill = {},
                    onCollapse = {},
                    onNewSkill = {},
                )
            }
        }

        onNodeWithText("notes.md").performClick()
        onNodeWithText("alpha").performClick()

        assertEquals(listOf(notes), recorder.selectedFiles)
        assertEquals(listOf(alpha), recorder.selectedSkills)
    }
}
