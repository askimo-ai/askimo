/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class SkillsDialogsUiTest {

    private val handleTag = "handle"

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings()) { content() }
    }

    private fun createSkill() = SkillRepository().save(
        "alpha/skill.md",
        "---\nname: alpha\ndescription: About alpha\n---\nBody of alpha\n",
    )

    // ── skillsPanelResizeHandle ──────────────────────────────────────────────

    @Test
    fun `dragging the handle reports the horizontal movement and then the end`() = runComposeUiTest {
        val deltas = mutableListOf<Float>()
        var ended = 0
        setContent {
            themed {
                Box(Modifier.testTag(handleTag).height(100.dp)) {
                    skillsPanelResizeHandle(onResize = { deltas += it.value }, onResizeEnd = { ended++ })
                }
            }
        }

        onNodeWithTag(handleTag).performTouchInput {
            down(center)
            moveBy(Offset(60f, 0f))
            up()
        }

        assertTrue(deltas.isNotEmpty())
        assertTrue(deltas.sum() > 0f, "dragging right gives a positive total, was ${deltas.sum()}")
        assertEquals(1, ended)

        deltas.clear()
        onNodeWithTag(handleTag).performTouchInput {
            down(center)
            moveBy(Offset(-60f, 0f))
            up()
        }

        assertTrue(deltas.sum() < 0f, "dragging left gives a negative total, was ${deltas.sum()}")
        assertEquals(2, ended)
    }

    @Test
    fun `a drag in progress uses the latest callbacks`() = runComposeUiTest {
        val first = mutableListOf<Float>()
        val second = mutableListOf<Float>()
        val sink = mutableStateOf(first)
        setContent {
            themed {
                val target = sink.value
                Box(Modifier.testTag(handleTag).height(100.dp)) {
                    skillsPanelResizeHandle(onResize = { target += it.value }, onResizeEnd = {})
                }
            }
        }

        onNodeWithTag(handleTag).performTouchInput {
            down(center)
            moveBy(Offset(40f, 0f))
        }
        runOnIdle { sink.value = second }
        onNodeWithTag(handleTag).performTouchInput {
            moveBy(Offset(40f, 0f))
            up()
        }

        assertTrue(first.isNotEmpty())
        assertTrue(second.isNotEmpty(), "movement after the callback changed must reach the new callback")
    }

    // ── skillsCollapsedStrip ─────────────────────────────────────────────────

    @Test
    fun `the collapsed strip expands the panel`() = runComposeUiTest {
        var expanded = 0
        setContent { themed { skillsCollapsedStrip(onExpand = { expanded++ }) } }

        onNodeWithContentDescription("Expand skills panel").performClick()

        assertEquals(1, expanded)
    }

    // ── skillsDialogHost ─────────────────────────────────────────────────────

    @Test
    fun `no dialog shows nothing`() = runComposeUiTest {
        setContent { themed { skillsDialogHost(dialog = null, state = SkillsScreenState(SkillRepository()), onClose = {}) } }

        onNodeWithText(stringResource("action.create")).assertDoesNotExist()
        onNodeWithText(stringResource("action.cancel")).assertDoesNotExist()
    }

    @Test
    fun `the add file dialog creates the file, selects it and closes`() = runComposeUiTest {
        createSkill()
        val state = SkillsScreenState(SkillRepository())
        var closed = 0
        setContent { themed { skillsDialogHost(SkillsDialog.AddFile("alpha"), state, onClose = { closed++ }) } }
        onNodeWithText(stringResource("action.create")).assertIsNotEnabled()

        onNode(hasSetTextAction()).performTextInput("notes.md")
        onNodeWithText(stringResource("action.create")).assertIsEnabled().performClick()

        assertTrue(Files.exists(AskimoHome.skillsDir().resolve("alpha/notes.md")))
        assertEquals("notes.md", state.selectedLeaf?.name)
        assertEquals(1, closed)
    }

    @Test
    fun `cancelling the add file dialog creates nothing`() = runComposeUiTest {
        createSkill()
        val state = SkillsScreenState(SkillRepository())
        var closed = 0
        setContent { themed { skillsDialogHost(SkillsDialog.AddFile("alpha"), state, onClose = { closed++ }) } }

        onNode(hasSetTextAction()).performTextInput("notes.md")
        onNodeWithText(stringResource("action.cancel")).performClick()

        assertFalse(Files.exists(AskimoHome.skillsDir().resolve("alpha/notes.md")))
        assertNull(state.selectedLeaf)
        assertEquals(1, closed)
    }

    @Test
    fun `the add folder dialog lowercases the name, creates the folder and closes`() = runComposeUiTest {
        createSkill()
        val state = SkillsScreenState(SkillRepository())
        var closed = 0
        setContent { themed { skillsDialogHost(SkillsDialog.AddFolder("alpha"), state, onClose = { closed++ }) } }
        onNodeWithText(stringResource("action.create")).assertIsNotEnabled()

        onNode(hasSetTextAction()).performTextInput("My Examples")
        onNode(hasSetTextAction() and hasText("my-examples")).assertExists()
        onNodeWithText(stringResource("action.create")).performClick()

        assertTrue(Files.isDirectory(AskimoHome.skillsDir().resolve("alpha/my-examples")))
        assertEquals(1, closed)
    }

    @Test
    fun `the github import dialog starts with the prefilled repository`() = runComposeUiTest {
        val url = "https://github.com/anthropics/skills"
        setContent { themed { skillsDialogHost(SkillsDialog.ImportGitHub(url), SkillsScreenState(SkillRepository()), onClose = {}) } }

        onNode(hasSetTextAction() and hasText(url)).assertExists()
        onNodeWithText(stringResource("settings.agents.import.github.button")).assertIsEnabled()
    }

    @Test
    fun `the github import dialog needs a url and reports an invalid one`() = runComposeUiTest {
        setContent { themed { skillsDialogHost(SkillsDialog.ImportGitHub(), SkillsScreenState(SkillRepository()), onClose = {}) } }
        onNodeWithText(stringResource("settings.agents.import.github.button")).assertIsNotEnabled()

        onNode(hasSetTextAction()).performTextInput("not a url")
        onNodeWithText(stringResource("settings.agents.import.github.button")).performClick()

        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasText("Invalid GitHub URL", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText(stringResource("settings.agents.import.github.button")).assertIsEnabled()
    }

    @Test
    fun `the zip import dialog cannot import before a file is chosen`() = runComposeUiTest {
        setContent { themed { skillsDialogHost(SkillsDialog.ImportZip, SkillsScreenState(SkillRepository()), onClose = {}) } }

        onNodeWithText(stringResource("settings.agents.import.zip.pick.button")).assertExists()
        onNodeWithText(stringResource("settings.agents.import.zip.button")).assertIsNotEnabled()
    }

    // ── importWithSuccessDialog ──────────────────────────────────────────────

    @Test
    fun `a finished import refreshes and swaps the dialog for the success message`() = runComposeUiTest {
        var imported = 0
        var closed = 0
        setContent {
            themed {
                importWithSuccessDialog(onClose = { closed++ }, onImported = { imported++ }) { onDone ->
                    Button(onClick = { onDone("Imported 3 skills") }) { Text("run import") }
                }
            }
        }
        onNodeWithText("run import").assertExists()
        assertEquals(0, imported)

        onNodeWithText("run import").performClick()

        assertEquals(1, imported)
        onNodeWithText("run import").assertDoesNotExist()
        onNodeWithText(stringResource("settings.agents.import.success.title")).assertExists()
        onNodeWithText("Imported 3 skills").assertExists()
        assertEquals(0, closed)

        onNodeWithText(stringResource("action.ok")).performClick()

        assertEquals(1, closed)
    }

    // ── importSkillsZip ──────────────────────────────────────────────────────

    private fun writeZip(zip: Path, vararg entries: Pair<String, String>) {
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            entries.forEach { (name, text) ->
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
    }

    @Test
    fun `importing a zip copies its skills and reports the count and target folder`(@TempDir tempDir: Path) {
        val zip = tempDir.resolve("pack.zip")
        writeZip(
            zip,
            "alpha/skill.md" to "---\nname: alpha\n---\nBody",
            "beta/skill.md" to "---\nname: beta\n---\nBody",
        )
        val imported = mutableListOf<String>()
        val failed = mutableListOf<String>()

        runBlocking {
            importSkillsZip(zip.toString(), "Imported {0} into {1}", { imported += it }, { failed += it })
        }

        assertEquals(listOf("Imported 2 into pack"), imported)
        assertTrue(failed.isEmpty())
        assertTrue(Files.exists(AskimoHome.skillsDir().resolve("pack/alpha/skill.md")))
        assertTrue(Files.exists(AskimoHome.skillsDir().resolve("pack/beta/skill.md")))
    }

    @Test
    fun `importing a zip that is missing or has no skills reports a failure`(@TempDir tempDir: Path) {
        val empty = tempDir.resolve("empty.zip")
        writeZip(empty, "readme.txt" to "nothing to see")
        val imported = mutableListOf<String>()
        val failed = mutableListOf<String>()

        runBlocking {
            importSkillsZip(tempDir.resolve("missing.zip").toString(), "{0}/{1}", { imported += it }, { failed += it })
            importSkillsZip(empty.toString(), "{0}/{1}", { imported += it }, { failed += it })
        }

        assertTrue(imported.isEmpty())
        assertEquals(2, failed.size)
        assertTrue(failed[0].startsWith("ZIP file not found"), failed[0])
        assertTrue(failed[1].startsWith("No skills found in ZIP archive"), failed[1])
    }

    // ── agentsSettingsSection (the pieces wired together) ────────────────────

    @Test
    fun `the page lists skills and shows the selected skill under a breadcrumb`() = runComposeUiTest {
        createSkill()
        setContent { themed { agentsSettingsSection() } }
        onNodeWithText(stringResource("settings.agents.select.prompt")).assertExists()

        onNodeWithText("alpha").performClick()

        onNodeWithText(stringResource("settings.agents.editor.system.prompt")).assertExists()
        onNodeWithText(stringResource("settings.agents.select.prompt")).assertDoesNotExist()

        onNodeWithText(stringResource("settings.agents.breadcrumb.home")).performClick()

        onNodeWithText(stringResource("settings.agents.select.prompt")).assertExists()
    }

    @Test
    fun `an empty page shows the empty state in the main area and in the panel`() = runComposeUiTest {
        setContent { themed { agentsSettingsSection() } }

        onAllNodes(hasText(stringResource("settings.agents.empty"))).assertCountEquals(2)
    }

    @Test
    fun `the panel collapses to a strip and expands again, remembering the choice`() = runComposeUiTest {
        createSkill()
        setContent { themed { agentsSettingsSection() } }

        onAllNodesWithContentDescription("Collapse").onFirst().performClick()
        onNodeWithContentDescription("Expand skills panel").assertExists()
        onNodeWithText(stringResource("agents.view.search.placeholder")).assertDoesNotExist()
        waitForIdle()
        assertFalse(PanelLayoutPreferences.getSkillsSidePanelExpanded())

        onNodeWithContentDescription("Expand skills panel").performClick()
        onNodeWithText(stringResource("agents.view.search.placeholder")).assertExists()
        waitForIdle()
        assertTrue(PanelLayoutPreferences.getSkillsSidePanelExpanded())
    }

    @Test
    fun `adding a file to a folder from the tree creates and selects it`() = runComposeUiTest {
        createSkill()
        setContent { themed { agentsSettingsSection() } }

        onNodeWithText("alpha").performMouseInput { moveTo(center) }
        onAllNodesWithContentDescription("Add").onLast().performClick()
        onNodeWithText(stringResource("settings.agents.add.file")).performClick()
        onAllNodes(hasSetTextAction()).onLast().performTextInput("notes.md")
        onNodeWithText(stringResource("action.create")).performClick()

        assertTrue(Files.exists(AskimoHome.skillsDir().resolve("alpha/notes.md")))
        onNodeWithText(stringResource("settings.agents.breadcrumb.home")).assertExists()
        onNodeWithText(stringResource("settings.agents.editor.mode.read")).assertExists()
    }

    @Test
    fun `deleting a skill folder from the tree removes it from disk and the list`() = runComposeUiTest {
        createSkill()
        setContent { themed { agentsSettingsSection() } }

        onNodeWithText("alpha").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Delete").performClick()
        onNodeWithText(stringResource("action.delete")).performClick()

        assertFalse(Files.exists(AskimoHome.skillsDir().resolve("alpha")))
        waitForIdle()
        onNodeWithText("alpha").assertDoesNotExist()
    }

    @Test
    fun `deleting all skills clears the disk and the selection`() = runComposeUiTest {
        createSkill()
        setContent { themed { agentsSettingsSection() } }
        onNodeWithText("alpha").performClick()

        onNodeWithContentDescription("Delete all skills").performClick()
        onNodeWithText(stringResource("action.delete")).performClick()

        assertTrue(Files.list(AskimoHome.skillsDir()).use { it.count() } == 0L)
        onNodeWithText(stringResource("settings.agents.editor.system.prompt")).assertDoesNotExist()
        onNodeWithText(stringResource("settings.agents.breadcrumb.home")).assertDoesNotExist()
    }
}
