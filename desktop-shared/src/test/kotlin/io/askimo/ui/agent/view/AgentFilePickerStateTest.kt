/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentFilePickerStateTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `the picker shows loading until the files are scanned and ranked`() = runBlocking {
        val state = AgentFilePickerState(tempDir) { emptyList() }
        assertEquals(AgentFilePickerContent.LOADING, state.content)

        state.scan(EmptyCoroutineContext)
        assertFalse(state.isLoading)
        state.rank(emptyList(), EmptyCoroutineContext)

        assertFalse(state.isRanking)
        assertEquals(AgentFilePickerContent.EMPTY, state.content)
    }

    @Test
    fun `a failed scan is reported and a later successful scan clears it`() = runBlocking {
        var shouldFail = true
        val state = AgentFilePickerState(tempDir) { if (shouldFail) throw IOException("boom") else listOf(file("a.txt")) }

        state.scan(EmptyCoroutineContext)
        state.rank(emptyList(), EmptyCoroutineContext)
        assertTrue(state.hasScanFailed)
        assertFalse(state.isLoading)
        assertEquals(AgentFilePickerContent.FAILED, state.content)

        shouldFail = false
        state.scan(EmptyCoroutineContext)
        state.rank(emptyList(), EmptyCoroutineContext)
        assertFalse(state.hasScanFailed)
        assertEquals(AgentFilePickerContent.RESULTS, state.content)
    }

    @Test
    fun `ranking follows the query, prefers recent files and caps the results`() = runBlocking {
        val many = (0 until MAX_QUICK_OPEN_RESULTS + 20).map { file("gen/File$it.kt") }
        val main = file("src/Main.kt")
        val mapper = file("src/Mapper.kt")
        val state = AgentFilePickerState(tempDir) { many + main + mapper }
        state.scan(EmptyCoroutineContext)

        state.rank(emptyList(), EmptyCoroutineContext)
        assertEquals(MAX_QUICK_OPEN_RESULTS, state.results.size)

        state.rank(listOf(mapper.path), EmptyCoroutineContext)
        assertEquals("src/Mapper.kt", state.results.first().relativePath)

        state.updateQuery(TextFieldValue("mapp"))
        state.rank(emptyList(), EmptyCoroutineContext)
        assertEquals(listOf("src/Mapper.kt"), state.results.map { it.relativePath })
        assertEquals(AgentFilePickerContent.RESULTS, state.content)
    }

    @Test
    fun `the selection moves within the results and resets on demand`() = runBlocking {
        val state = AgentFilePickerState(tempDir) { listOf(file("a.txt"), file("b.txt"), file("c.txt")) }
        state.selectNext()
        state.selectPrevious()
        assertEquals(0, state.selectedIndex, "an empty list keeps the selection")
        assertNull(state.scrollTarget)
        assertNull(state.selectedFile)

        state.scan(EmptyCoroutineContext)
        state.rank(emptyList(), EmptyCoroutineContext)
        state.selectPrevious()
        assertEquals(0, state.selectedIndex)
        repeat(5) { state.selectNext() }
        assertEquals(2, state.selectedIndex)
        assertEquals(2, state.scrollTarget)
        assertEquals(file("c.txt").absoluteFile.normalize(), state.selectedFile)

        state.resetSelection()
        assertEquals(0, state.selectedIndex)
    }

    @Test
    fun `the search field keys move, pick and dismiss`() = runBlocking {
        val state = AgentFilePickerState(tempDir) { listOf(file("a.txt"), file("b.txt")) }
        val picked = mutableListOf<File>()
        var dismissed = 0

        assertTrue(state.onKeyDown(Key.Enter, picked::add) { dismissed++ }, "Enter is consumed even with nothing to pick")
        assertTrue(picked.isEmpty())

        state.scan(EmptyCoroutineContext)
        state.rank(emptyList(), EmptyCoroutineContext)
        assertTrue(state.onKeyDown(Key.DirectionDown, picked::add) { dismissed++ })
        assertTrue(state.onKeyDown(Key.Enter, picked::add) { dismissed++ })
        assertTrue(state.onKeyDown(Key.DirectionUp, picked::add) { dismissed++ })
        assertTrue(state.onKeyDown(Key.Enter, picked::add) { dismissed++ })
        assertTrue(state.onKeyDown(Key.Escape, picked::add) { dismissed++ })
        assertFalse(state.onKeyDown(Key.A, picked::add) { dismissed++ })

        assertEquals(listOf("b.txt", "a.txt"), picked.map { it.name })
        assertEquals(1, dismissed)
    }

    @Test
    fun `row helpers split the folder, mark checked files and find fuzzy matches`() {
        assertEquals("src/main", filePickerFolder("src/main/App.kt"))
        assertEquals("", filePickerFolder("App.kt"))

        val app = File("/work/App.kt")
        assertFalse(isFilePickerChecked(null, app))
        assertFalse(isFilePickerChecked(setOf("/work/Other.kt"), app))
        assertTrue(isFilePickerChecked(setOf(app.path), app))

        assertEquals(listOf(0, 5), fuzzyMatchIndices("AgentView.kt", "A v"))
        assertEquals(listOf(0, 2), fuzzyMatchIndices("abc", "axc"), "an unmatched character is skipped")
        assertEquals(emptyList<Int>(), fuzzyMatchIndices("abc", ""))
    }

    @Test
    fun `the dialog narrows the list as you type and Enter picks the selected file`() {
        write("src/Main.kt")
        write("src/Mapper.kt")
        write("docs/Guide.md")
        val picked = mutableListOf<File>()
        var dismissed = 0

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentFilePickerDialog(
                        workDir = tempDir,
                        recentPaths = emptyList(),
                        title = "Open file",
                        onDismiss = { dismissed++ },
                        onPickFile = { picked += it },
                    )
                }
            }
            waitUntilShown("Guide.md")
            onNodeWithText("Main.kt").assertExists()
            onNodeWithText("Mapper.kt").assertExists()

            val search = onNode(hasSetTextAction())
            search.performTextInput("mapp")
            waitUntil(timeoutMillis = 5_000) { !exists("Main.kt") }
            onNodeWithText("Mapper.kt").assertExists()

            search.performKeyInput { pressKey(Key.Enter) }
            assertEquals(listOf("Mapper.kt"), picked.map { it.name })

            search.performKeyInput { pressKey(Key.Escape) }
            assertEquals(1, dismissed)
        }
    }

    @Test
    fun `Down then Enter in the search field picks the second file`() {
        write("a/One.kt")
        write("b/Two.kt")
        val picked = mutableListOf<File>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentFilePickerDialog(
                        workDir = tempDir,
                        recentPaths = emptyList(),
                        title = "Open file",
                        onDismiss = {},
                        onPickFile = { picked += it },
                    )
                }
            }
            waitUntilShown("Two.kt")
            val search = onNode(hasSetTextAction())

            search.performKeyInput { pressKey(Key.DirectionDown) }
            search.performKeyInput { pressKey(Key.Enter) }

            assertEquals(listOf("Two.kt"), picked.map { it.name })
        }
    }

    @Test
    fun `clicking a row picks its file`() {
        write("src/Main.kt")
        write("docs/Guide.md")
        val picked = mutableListOf<File>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentFilePickerDialog(
                        workDir = tempDir,
                        recentPaths = emptyList(),
                        title = "Attach files",
                        onDismiss = {},
                        onPickFile = { picked += it },
                        checkedPaths = emptySet(),
                    )
                }
            }
            waitUntilShown("Guide.md")

            onNodeWithText("Guide.md").performClick()

            assertEquals(listOf(File(tempDir, "docs/Guide.md").absoluteFile.normalize()), picked)
            onNodeWithText("Attach files").assertExists()
        }
    }

    private fun ComposeUiTest.exists(text: String): Boolean = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.waitUntilShown(text: String) = waitUntil(timeoutMillis = 5_000) { exists(text) }

    private fun file(relativePath: String) = File(tempDir, relativePath)

    private fun write(relativePath: String) {
        file(relativePath).apply {
            parentFile.mkdirs()
            writeText(relativePath)
        }
    }
}
