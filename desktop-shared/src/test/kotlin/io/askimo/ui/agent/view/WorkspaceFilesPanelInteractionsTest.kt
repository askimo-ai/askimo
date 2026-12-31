/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pins the behavior of the workspace tree that the context-menu tests in [WorkspaceFilesPanelTest] don't reach:
 * multi-selection, inline rename, delete, creating items, reveal and selection reconciliation.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class WorkspaceFilesPanelInteractionsTest {

    @Test
    fun `ctrl-click builds a multi-selection that the action bar counts and clears`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val b = file(tempDir, "b.txt")
        val c = file(tempDir, "c.txt")

        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { exists(a) && exists(b) && exists(c) }
            assertNoSelectionBar()

            ctrlClick(a)
            assertNoSelectionBar()
            onNodeWithTag(tag(a)).assertIsSelected()

            ctrlClick(c)
            assertSelectionBar(2)
            onNodeWithTag(tag(a)).assertIsSelected()
            onNodeWithTag(tag(b)).assertIsNotSelected()
            onNodeWithTag(tag(c)).assertIsSelected()

            ctrlClick(a)
            assertNoSelectionBar()
            onNodeWithTag(tag(a)).assertIsNotSelected()
            onNodeWithTag(tag(c)).assertIsSelected()

            ctrlClick(b)
            assertSelectionBar(2)
            onNodeWithContentDescription("Clear selection").performClick()
            assertNoSelectionBar()
            listOf(a, b, c).forEach { onNodeWithTag(tag(it)).assertIsNotSelected() }
        }
    }

    @Test
    fun `a plain click replaces the multi-selection, and ctrl-click on a folder selects it without expanding`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val child = file(folder.toPath(), "App.kt")
        val a = file(tempDir, "a.txt")
        val b = file(tempDir, "b.txt")

        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { exists(folder) && exists(a) && exists(b) }

            ctrlClick(folder)
            ctrlClick(a)
            assertSelectionBar(2)
            assertFalse(exists(child))

            onNodeWithTag(tag(b)).performMouseInput { click() }
            assertNoSelectionBar()
            onNodeWithTag(tag(b)).assertIsSelected()
            onNodeWithTag(tag(a)).assertIsNotSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()
        }
    }

    @Test
    fun `shift-click selects the rows between the anchor and the target, and the root never joins a selection`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val b = file(tempDir, "b.txt")
        val c = file(tempDir, "c.txt")
        val d = file(tempDir, "d.txt")
        val root = tempDir.toFile()

        runComposeUiTest {
            setContent { panel(root) }
            waitUntil(timeoutMillis = 5_000) { exists(a) && exists(b) && exists(c) && exists(d) }

            // Without an anchor the shift-clicked row is the whole selection.
            shiftClick(b)
            assertNoSelectionBar()
            onNodeWithTag(tag(b)).assertIsSelected()

            onNodeWithTag(tag(a)).performMouseInput { click() }
            shiftClick(c)
            assertSelectionBar(3)
            listOf(a, b, c).forEach { onNodeWithTag(tag(it)).assertIsSelected() }
            onNodeWithTag(tag(d)).assertIsNotSelected()

            // The anchor moved to the shift-clicked row, so the next range runs from c.
            shiftClick(d)
            assertSelectionBar(4)

            onNodeWithContentDescription("Clear selection").performClick()
            ctrlClick(root)
            assertNoSelectionBar()
            ctrlClick(a)
            assertNoSelectionBar()
            onNodeWithTag(tag(root)).assertIsNotSelected()
        }
    }

    @Test
    fun `the action bar deletes the whole selection after a confirmation`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val b = file(tempDir, "b.txt")
        val c = file(tempDir, "c.txt")
        val deleted = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onFileDeleted = { deleted += it }) }
            waitUntil(timeoutMillis = 5_000) { exists(a) && exists(b) && exists(c) }
            ctrlClick(a)
            ctrlClick(c)

            onNodeWithContentDescription("Delete").performClick()
            onNodeWithText("Delete 2 items?").assertExists()
            onNodeWithText("This action cannot be undone.").assertExists()
            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Delete 2 items?").fetchSemanticsNodes().isEmpty() }
            assertTrue(a.exists() && c.exists())
            assertSelectionBar(2)

            onNodeWithContentDescription("Delete").performClick()
            confirmDelete()
            waitUntil(timeoutMillis = 5_000) { !a.exists() && !c.exists() && !exists(a) && !exists(c) }
            assertTrue(b.exists() && exists(b))
            assertEquals(setOf(a, c), deleted.toSet())
            assertEquals(2, deleted.size)
            assertNoSelectionBar()
        }
    }

    @Test
    fun `the context menu of a selected row deletes the selection, any other row only itself`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val b = file(tempDir, "b.txt")
        val c = file(tempDir, "c.txt")

        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { exists(a) && exists(b) && exists(c) }
            ctrlClick(a)
            ctrlClick(b)

            onNodeWithTag(tag(c)).performMouseInput { rightClick() }
            onNodeWithText("Rename").assertExists()
            onNodeWithText("Delete 2 selected items").assertDoesNotExist()
            onNodeWithText("Delete").performClick()
            onNodeWithText("Delete \"c.txt\"?").assertExists()
            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Delete \"c.txt\"?").fetchSemanticsNodes().isEmpty() }

            onNodeWithTag(tag(b)).performMouseInput { rightClick() }
            onNodeWithText("Rename").assertDoesNotExist()
            onNodeWithText("Delete 2 selected items").performClick()
            onNodeWithText("Delete 2 items?").assertExists()
            confirmDelete()
            waitUntil(timeoutMillis = 5_000) { !a.exists() && !b.exists() && !exists(a) && !exists(b) }
            assertTrue(c.exists() && exists(c))
        }
    }

    @Test
    fun `Enter renames the row inline and reports the rename`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val renamed = CopyOnWriteArrayList<Pair<File, File>>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onFileRenamed = { from, to -> renamed += from to to }) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }

            startRename(a)
            onNode(hasSetTextAction()).assertTextEquals("a.txt")
            onNode(hasSetTextAction()).performTextReplacement("z.txt")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }

            val z = File(tempDir.toFile(), "z.txt")
            waitUntil(timeoutMillis = 5_000) { exists(z) && !exists(a) }
            assertTrue(z.exists() && !a.exists())
            assertEquals(listOf(a to z), renamed.toList())
            assertTrue(onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `Escape, blank text and an unchanged name leave the file alone and end the rename`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val renamed = CopyOnWriteArrayList<Pair<File, File>>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onFileRenamed = { from, to -> renamed += from to to }) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }

            startRename(a)
            onNode(hasSetTextAction()).performTextReplacement("other.txt")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

            startRename(a)
            onNode(hasSetTextAction()).performTextReplacement("   ")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

            startRename(a)
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

            assertTrue(a.exists() && exists(a))
            assertTrue(renamed.isEmpty())
        }
    }

    @Test
    fun `the rename confirm button renames the folder with its text trimmed`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val renamed = CopyOnWriteArrayList<Pair<File, File>>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onFileRenamed = { from, to -> renamed += from to to }) }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }

            startRename(folder)
            onNode(hasSetTextAction()).performTextReplacement(" lib ")
            // Its right half overlaps the Cancel button's touch target, so click on its left edge.
            onNodeWithContentDescription("Rename").performMouseInput { click(centerLeft + Offset(3f, 0f)) }
            val lib = File(tempDir.toFile(), "lib")
            waitUntil(timeoutMillis = 5_000) { exists(lib) && !exists(folder) }
            assertTrue(lib.isDirectory)
            assertEquals(listOf(folder to lib), renamed.toList())
        }
    }

    @Test
    fun `the rename cancel button drops the edit`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")

        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }

            startRename(a)
            onNode(hasSetTextAction()).performTextReplacement("b.txt")
            onNodeWithContentDescription("Cancel").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
            assertTrue(a.exists() && exists(a))
        }
    }

    @Test
    fun `renaming the selected file keeps it selected and its preview open`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onOpenFile = null) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }
            onNodeWithTag(tag(a)).performMouseInput { click() }
            onNodeWithContentDescription("Close viewer").assertExists()

            startRename(a)
            onNode(hasSetTextAction()).performTextReplacement("z.txt")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }

            val z = File(tempDir.toFile(), "z.txt")
            waitUntil(timeoutMillis = 5_000) { exists(z) && !exists(a) }
            onNodeWithTag(tag(z)).assertIsSelected()
            onNodeWithContentDescription("Close viewer").assertExists()
        }
    }

    @Test
    fun `the workspace root can't be renamed or deleted, but it takes new items`(@TempDir tempDir: Path) {
        val root = tempDir.toFile()
        file(tempDir, "a.txt")

        runComposeUiTest {
            setContent { panel(root) }
            waitUntil(timeoutMillis = 5_000) { exists(root) }

            onNodeWithTag(tag(root)).performMouseInput { rightClick() }
            onNodeWithText("New File Here").assertExists()
            onNodeWithText("New Subfolder").assertExists()
            onNodeWithText("Copy Path").assertExists()
            onNodeWithText("Rename").assertDoesNotExist()
            onNodeWithText("Delete").assertDoesNotExist()
        }
    }

    @Test
    fun `deleting from the menu clears the preview of the file, or of one inside the deleted folder`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val child = file(folder.toPath(), "App.kt")
        val deleted = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onOpenFile = null, onFileDeleted = { deleted += it }) }
            waitUntil(timeoutMillis = 5_000) { exists(a) && exists(folder) }

            onNodeWithTag(tag(a)).performMouseInput { click() }
            onNodeWithContentDescription("Close viewer").assertExists()
            onNodeWithTag(tag(a)).performMouseInput { rightClick() }
            onNodeWithText("Delete").performClick()
            confirmDelete()
            waitUntil(timeoutMillis = 5_000) { !a.exists() && !exists(a) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Close viewer").fetchSemanticsNodes().isEmpty() }

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }
            onNodeWithTag(tag(child)).performMouseInput { click() }
            onNodeWithContentDescription("Close viewer").assertExists()
            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            onNodeWithText("Delete").performClick()
            confirmDelete()
            waitUntil(timeoutMillis = 5_000) { !folder.exists() && !exists(folder) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Close viewer").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(a, folder), deleted.toList())
        }
    }

    @Test
    fun `the New menu creates files and folders in the workspace root`(@TempDir tempDir: Path) {
        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag(tempDir.toFile()))).fetchSemanticsNodes().isNotEmpty() }

            openNewMenu()
            onNodeWithText("New File").performClick()
            onNode(hasSetTextAction()).assertExists()
            onNodeWithText("Create").assertIsNotEnabled()
            onNode(hasSetTextAction()).performTextInput("   ")
            onNodeWithText("Create").assertIsNotEnabled()
            onNode(hasSetTextAction()).performTextReplacement(" notes.txt ")
            onNodeWithText("Create").assertIsEnabled()
            onNodeWithText("Create").performClick()
            val notes = File(tempDir.toFile(), "notes.txt")
            waitUntil(timeoutMillis = 5_000) { exists(notes) }
            assertTrue(notes.isFile)

            openNewMenu()
            onNodeWithText("New Folder").performClick()
            onNode(hasSetTextAction()).performTextInput("docs")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            val docs = File(tempDir.toFile(), "docs")
            waitUntil(timeoutMillis = 5_000) { exists(docs) }
            assertTrue(docs.isDirectory)
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun `Escape and Cancel close the new item dialog without creating anything, and Enter on a blank name does nothing`(@TempDir tempDir: Path) {
        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag(tempDir.toFile()))).fetchSemanticsNodes().isNotEmpty() }

            openNewMenu()
            onNodeWithText("New File").performClick()
            onNode(hasSetTextAction()).performTextInput("   ")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            onNode(hasSetTextAction()).assertExists()

            onNode(hasSetTextAction()).performTextReplacement("ghost.txt")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

            // The abandoned name is not remembered.
            openNewMenu()
            onNodeWithText("New Folder").performClick()
            assertEquals("", onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            onNode(hasSetTextAction()).performTextInput("ghost")
            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

            assertTrue(tempDir.toFile().listFiles().isNullOrEmpty())
        }
    }

    @Test
    fun `a folder's menu creates files and subfolders inside that folder`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()

        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }

            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            onNodeWithText("New File Here").performClick()
            onNodeWithText("New File").assertExists()
            onNode(hasSetTextAction()).performTextInput("Main.kt")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 5_000) { File(folder, "Main.kt").exists() }

            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            onNodeWithText("New Subfolder").performClick()
            onNodeWithText("New Folder").assertExists()
            onNode(hasSetTextAction()).performTextInput("util")
            onNodeWithText("Create").performClick()
            waitUntil(timeoutMillis = 5_000) { File(folder, "util").isDirectory }

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(File(folder, "Main.kt")) && exists(File(folder, "util")) }
        }
    }

    @Test
    fun `Duplicate copies a file next to itself`(@TempDir tempDir: Path) {
        val a = Files.writeString(tempDir.resolve("a.txt"), "hello").toFile()

        runComposeUiTest {
            setContent { panel(tempDir.toFile()) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }

            onNodeWithTag(tag(a)).performMouseInput { rightClick() }
            onNodeWithText("Duplicate").performClick()

            val copy = File(tempDir.toFile(), "a copy.txt")
            waitUntil(timeoutMillis = 5_000) { exists(copy) }
            assertEquals("hello", copy.readText())
            assertTrue(exists(a))
        }
    }

    @Test
    fun `Copy Path and Find in Folder close the menu, and the latter reports the folder`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val a = file(tempDir, "a.txt")
        val searched = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onFindInFolder = { searched += it }) }
            waitUntil(timeoutMillis = 5_000) { exists(folder) && exists(a) }

            onNodeWithTag(tag(a)).performMouseInput { rightClick() }
            onNodeWithText("Find in Folder…").assertDoesNotExist()
            onNodeWithText("Copy Path").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Copy Path").fetchSemanticsNodes().isEmpty() }

            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            onNodeWithText("Find in Folder…").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Find in Folder…").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(folder), searched.toList())
        }
    }

    @Test
    fun `a file click opens it in the editor, a folder click doesn't`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val a = file(tempDir, "a.txt")
        val opened = CopyOnWriteArrayList<File>()

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onOpenFile = { opened += it }) }
            waitUntil(timeoutMillis = 5_000) { exists(folder) && exists(a) }

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            assertTrue(opened.isEmpty())
            onNodeWithTag(tag(a)).performMouseInput { click() }
            assertEquals(listOf(a), opened.toList())
            assertTrue(onAllNodesWithContentDescription("Close viewer").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `without an editor, a file click shows a preview pane that closes`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), onOpenFile = null) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }
            assertTrue(onAllNodesWithContentDescription("Close viewer").fetchSemanticsNodes().isEmpty())

            onNodeWithTag(tag(a)).performMouseInput { click() }
            onNodeWithContentDescription("Close viewer").assertExists()
            onNodeWithTag(tag(a)).assertIsSelected()

            onNodeWithContentDescription("Close viewer").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Close viewer").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun `the root row collapses and expands the whole tree`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val root = tempDir.toFile()

        runComposeUiTest {
            setContent { panel(root) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }

            onNodeWithTag(tag(root)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { !exists(a) }
            onNodeWithTag(tag(root)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(a) }
        }
    }

    @Test
    fun `an empty workspace says so while it is expanded`(@TempDir tempDir: Path) {
        val root = tempDir.toFile()

        runComposeUiTest {
            setContent { panel(root) }
            onNodeWithText("No files in workspace").assertExists()

            onNodeWithTag(tag(root)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("No files in workspace").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun `Reveal expands the folders down to the open file, and only for a file inside the workspace`(@TempDir tempDir: Path) {
        val deep = Files.createDirectories(tempDir.resolve("pkg/inner")).resolve("Deep.kt")
        Files.writeString(deep, "")
        val deepFile = deep.toFile()
        val pkg = tempDir.resolve("pkg").toFile()
        val outside = Files.writeString(Files.createTempFile("outside", ".kt"), "")
        val openPath = mutableStateOf<String?>(deepFile.absolutePath)
        val revealKey = mutableIntStateOf(0)

        try {
            runComposeUiTest {
                setContent { panel(tempDir.toFile(), openFilePath = openPath.value, revealKey = revealKey.intValue) }
                waitUntil(timeoutMillis = 5_000) { exists(pkg) }
                assertFalse(exists(deepFile))

                revealKey.intValue = 1
                waitUntil(timeoutMillis = 5_000) { exists(deepFile) }
                onNodeWithTag(tag(deepFile)).assertIsSelected()
                assertTrue(exists(File(pkg, "inner")))

                openPath.value = outside.toString()
                revealKey.intValue = 2
                waitForIdle()
                assertTrue(exists(deepFile))
            }
        } finally {
            Files.deleteIfExists(outside)
        }
    }

    @Test
    fun `the Reveal button is enabled only for a file inside the workspace and calls back`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val outside = Files.writeString(Files.createTempFile("outside", ".kt"), "")
        val openPath = mutableStateOf<String?>(null)
        val reveals = CopyOnWriteArrayList<Unit>()

        try {
            runComposeUiTest {
                setContent { panel(tempDir.toFile(), openFilePath = openPath.value, onRevealOpenFile = { reveals += Unit }) }
                waitUntil(timeoutMillis = 5_000) { exists(a) }

                onNodeWithContentDescription("Select Opened File").assertIsNotEnabled()
                openPath.value = outside.toString()
                waitForIdle()
                onNodeWithContentDescription("Select Opened File").assertIsNotEnabled()
                openPath.value = tempDir.toString()
                waitForIdle()
                onNodeWithContentDescription("Select Opened File").assertIsNotEnabled()
                openPath.value = File(tempDir.toFile(), "missing.txt").absolutePath
                waitForIdle()
                onNodeWithContentDescription("Select Opened File").assertIsNotEnabled()

                openPath.value = a.absolutePath
                waitForIdle()
                onNodeWithContentDescription("Select Opened File").assertIsEnabled().performClick()
                assertEquals(1, reveals.size)
            }
        } finally {
            Files.deleteIfExists(outside)
        }
    }

    @Test
    fun `the header offers Quick Open only when asked to, and Refresh picks up outside changes`(@TempDir tempDir: Path) {
        val quickOpens = CopyOnWriteArrayList<Unit>()
        val withQuickOpen = mutableStateOf(false)
        val recordQuickOpen: () -> Unit = { quickOpens += Unit }

        runComposeUiTest {
            setContent {
                panel(tempDir.toFile(), onQuickOpenFile = if (withQuickOpen.value) recordQuickOpen else null)
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag(tempDir.toFile()))).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(onAllNodesWithContentDescription("Quick Open File").fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodesWithContentDescription("Select Opened File").fetchSemanticsNodes().isEmpty())

            withQuickOpen.value = true
            waitForIdle()
            onNodeWithContentDescription("Quick Open File").performClick()
            assertEquals(1, quickOpens.size)

            val late = file(tempDir, "late.txt")
            onNodeWithContentDescription("Refresh").performClick()
            waitUntil(timeoutMillis = 5_000) { exists(late) }
        }
    }

    @Test
    fun `a reload forgets selected rows that no longer exist`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val b = file(tempDir, "b.txt")
        val c = file(tempDir, "c.txt")
        val refreshKey = mutableIntStateOf(0)

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), refreshKey = refreshKey.intValue) }
            waitUntil(timeoutMillis = 5_000) { exists(a) && exists(b) && exists(c) }
            ctrlClick(a)
            ctrlClick(b)
            ctrlClick(c)
            assertSelectionBar(3)

            assertTrue(c.delete())
            refreshKey.intValue++
            waitUntil(timeoutMillis = 5_000) { !exists(c) }
            assertSelectionBar(2)

            assertTrue(b.delete())
            refreshKey.intValue++
            waitUntil(timeoutMillis = 5_000) { !exists(b) }
            assertNoSelectionBar()
            onNodeWithTag(tag(a)).assertIsSelected()
        }
    }

    // Windows reports a folder as modified when it is merely listed, so reloads land while menus are open.
    // A reload that spans a frame used to swap the rows for a spinner, so repeat it to catch that reliably.
    @Test
    fun `a reload keeps the rows on screen, so an open context menu stays open`(@TempDir tempDir: Path) {
        val a = file(tempDir, "a.txt")
        val refreshKey = mutableIntStateOf(0)

        runComposeUiTest {
            setContent { panel(tempDir.toFile(), refreshKey = refreshKey.intValue) }
            waitUntil(timeoutMillis = 5_000) { exists(a) }
            onNodeWithTag(tag(a)).performMouseInput { rightClick() }
            onNodeWithText("Rename").assertExists()

            repeat(3) { i ->
                val late = file(tempDir, "late$i.txt")
                refreshKey.intValue++
                waitUntil(timeoutMillis = 5_000) { exists(late) }
                onNodeWithText("Rename").assertExists()
            }
            onNodeWithText("Rename").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Composable
    private fun panel(
        workDir: File,
        onOpenFile: ((File) -> Unit)? = {},
        openFilePath: String? = null,
        revealKey: Int = 0,
        refreshKey: Int = 0,
        onQuickOpenFile: (() -> Unit)? = null,
        onRevealOpenFile: (() -> Unit)? = null,
        onFileRenamed: ((File, File) -> Unit)? = null,
        onFileDeleted: ((File) -> Unit)? = null,
        onFindInFolder: ((File) -> Unit)? = null,
    ) {
        askimoTheme(lightColorScheme(), FontSettings()) {
            workspaceFilesPanel(
                workDir = workDir,
                vcs = NoOpWorkspaceVcsStatusProvider,
                refreshKey = refreshKey,
                onOpenFile = onOpenFile,
                onQuickOpenFile = onQuickOpenFile,
                openFilePath = openFilePath,
                revealOpenFileRequestKey = revealKey,
                onRevealOpenFile = onRevealOpenFile,
                onFileRenamed = onFileRenamed,
                onFileDeleted = onFileDeleted,
                onFindInFolder = onFindInFolder,
            )
        }
    }

    private fun file(dir: Path, name: String): File = Files.writeString(dir.resolve(name), "").toFile()

    private fun tag(file: File) = "workspace-node:${file.absolutePath}"

    private fun ComposeUiTest.exists(file: File) = onAllNodes(hasTestTag(tag(file))).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.ctrlClick(file: File) = clickWith(file, Key.CtrlLeft)

    private fun ComposeUiTest.shiftClick(file: File) = clickWith(file, Key.ShiftLeft)

    private fun ComposeUiTest.clickWith(file: File, modifier: Key) {
        onNodeWithTag(tag(file)).performKeyInput { keyDown(modifier) }
        onNodeWithTag(tag(file)).performMouseInput { click() }
        onNodeWithTag(tag(file)).performKeyInput { keyUp(modifier) }
    }

    private fun ComposeUiTest.assertSelectionBar(count: Int) {
        onNodeWithText("$count selected").assertExists()
    }

    private fun ComposeUiTest.assertNoSelectionBar() {
        assertTrue(onAllNodes(hasText(" selected", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    private fun ComposeUiTest.startRename(file: File) {
        onNodeWithTag(tag(file)).performMouseInput { rightClick() }
        onNodeWithText("Rename").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    // The header's `+` has no label, so find it as the first button of the header.
    private fun ComposeUiTest.openNewMenu() {
        onAllNodes(isButton)[0].performClick()
        onNodeWithText("New Folder").assertExists()
    }

    private fun ComposeUiTest.confirmDelete() {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Delete").fetchSemanticsNodes().size == 1 }
        onNodeWithText("Delete").performClick()
    }

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
}
