/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import io.askimo.ui.agent.run.model.MAX_AGENT_ATTACHMENTS
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentAttachMenuStateTest {

    @TempDir
    lateinit var workDir: File

    private var focusRequests = 0

    @Test
    fun `the search row, back arrow and closing each start from an empty query`() {
        val state = AgentAttachMenuState(workDir, initialSearchRequestKey = 0)

        state.openMenu()
        assertTrue(state.isExpanded)
        assertFalse(state.isSearchMode)

        state.openSearch()
        assertTrue(state.isSearchMode)
        assertTrue(state.isSearchFocusRequested)
        state.updateQuery(TextFieldValue("ab"))

        state.showOpenFiles()
        assertFalse(state.isSearchMode)
        assertEquals("", state.query.text)

        state.openSearch()
        state.updateQuery(TextFieldValue("x"))
        state.close()
        assertFalse(state.isExpanded)
        assertFalse(state.isSearchMode)
        assertEquals("", state.query.text)
    }

    @Test
    fun `a failed scan is shown instead of results`() = runTest {
        val state = AgentAttachMenuState(workDir, initialSearchRequestKey = 0) { throw IOException("boom") }

        state.scan(EmptyCoroutineContext)

        assertEquals(AgentAttachSearchContent.FAILED, state.content)
    }

    @Test
    fun `ranking keeps the best fifty files with open files first`() = runTest {
        val files = (10..69).map { write("src/File$it.kt") }
        val state = AgentAttachMenuState(workDir, initialSearchRequestKey = 0) { files }

        state.scan(EmptyCoroutineContext)
        state.rank(openFilePaths = listOf(files.last().path), context = EmptyCoroutineContext)

        assertEquals(AgentAttachSearchContent.RESULTS, state.content)
        assertEquals(50, state.results.size)
        assertEquals("File69.kt", state.results.first().file.name)
    }

    @Test
    fun `arrow keys move one row per press and stop at the ends`() = runTest {
        val state = rankedState("a.kt", "b.kt", "c.kt")
        val context = context()

        repeat(4) { assertTrue(state.onSearchKey(AgentPickerKey.NEXT, context)) }
        assertEquals(2, state.selectedIndex)

        repeat(3) { assertTrue(state.onSearchKey(AgentPickerKey.PREVIOUS, context)) }
        assertEquals(0, state.selectedIndex)
    }

    @Test
    fun `Enter attaches the selected file, closes the menu and returns focus to the input`() = runTest {
        val state = rankedState("a.kt", "b.kt")
        var attachments = AgentAttachmentSet(workDir)
        val context = context(onAttachmentsChange = { attachments = it })
        state.openSearch()

        state.onSearchKey(AgentPickerKey.NEXT, context)
        assertTrue(state.onSearchKey(AgentPickerKey.ACCEPT, context))

        assertEquals(listOf("b.kt"), attachments.items.map { it.relativePath })
        assertFalse(state.isExpanded)
        assertEquals(1, focusRequests)
    }

    @Test
    fun `Enter does not attach a new file at the limit`() = runTest {
        val pinned = (1..MAX_AGENT_ATTACHMENTS).map { write("pinned/File$it.kt") }
        val state = rankedState("new.kt")
        var changes = 0
        val context = context(attachments = AgentAttachmentSet(workDir).addAll(pinned), onAttachmentsChange = { changes++ })
        state.openSearch()

        assertTrue(state.onSearchKey(AgentPickerKey.ACCEPT, context))

        assertEquals(0, changes)
        assertTrue(state.isExpanded)
    }

    @Test
    fun `Escape clears the query first, then closes and returns focus to the input`() {
        val state = AgentAttachMenuState(workDir, initialSearchRequestKey = 0)
        val context = context()
        state.openMenu()
        state.openSearch()
        state.updateQuery(TextFieldValue("x"))

        assertTrue(state.onSearchKey(AgentPickerKey.DISMISS, context))
        assertEquals("", state.query.text)
        assertTrue(state.isExpanded)
        assertEquals(0, focusRequests)

        assertTrue(state.onSearchKey(AgentPickerKey.DISMISS, context))
        assertFalse(state.isExpanded)
        assertEquals(1, focusRequests)
    }

    @Test
    fun `only a search request made after the menu appears opens a focused search`() {
        val state = AgentAttachMenuState(workDir, initialSearchRequestKey = 3)

        state.onSearchRequest(3)
        assertFalse(state.isExpanded)

        state.onSearchRequest(4)
        assertTrue(state.isExpanded)
        assertTrue(state.isSearchMode)
        assertTrue(state.isSearchFocusRequested)

        state.onSearchFocusRequested()
        assertFalse(state.isSearchFocusRequested)
    }

    private suspend fun rankedState(vararg names: String): AgentAttachMenuState {
        val files = names.map { write(it) }
        return AgentAttachMenuState(workDir, initialSearchRequestKey = 0) { files }.apply {
            openMenu()
            scan(EmptyCoroutineContext)
            rank(openFilePaths = emptyList(), context = EmptyCoroutineContext)
        }
    }

    private fun context(
        attachments: AgentAttachmentSet = AgentAttachmentSet(workDir),
        onAttachmentsChange: (AgentAttachmentSet) -> Unit = {},
    ) = AgentAttachmentContext(
        attachments = attachments,
        onAttachmentsChange = onAttachmentsChange,
        onRequestInputFocus = { focusRequests++ },
    )

    private fun write(relativePath: String): File = File(workDir, relativePath).apply {
        parentFile.mkdirs()
        writeText(relativePath)
    }.absoluteFile.normalize()
}
