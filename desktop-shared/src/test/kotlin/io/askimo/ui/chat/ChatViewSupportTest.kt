/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingInProgressEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ChatViewSupportTest {

    private class Recorder {
        val calls = mutableListOf<String>()

        fun actions(
            isSearchMode: Boolean = false,
            hasSearchResults: Boolean = false,
            isLoading: Boolean = false,
            isVoiceEnabled: Boolean = true,
            hasAnswerToPlay: Boolean = true,
        ) = ChatShortcutActions(
            isSearchMode = isSearchMode,
            hasSearchResults = hasSearchResults,
            isLoading = isLoading,
            isVoiceEnabled = isVoiceEnabled,
            openSearch = { calls += "openSearch" },
            closeSearch = { calls += "closeSearch" },
            nextSearchResult = { calls += "next" },
            previousSearchResult = { calls += "previous" },
            toggleLastResponsePlayback = { hasAnswerToPlay.also { if (it) calls += "play" } },
            focusMessageList = { calls += "focus" },
            attachFile = { calls += "attach" },
            toggleVoice = { calls += "voice" },
        )
    }

    @Test
    fun `search opens only outside search mode and closes only inside it`() {
        val recorder = Recorder()

        assertTrue(handleChatShortcut(AppShortcut.SEARCH_IN_CHAT, recorder.actions(isSearchMode = false)))
        assertFalse(handleChatShortcut(AppShortcut.SEARCH_IN_CHAT, recorder.actions(isSearchMode = true)))
        assertTrue(handleChatShortcut(AppShortcut.CLOSE_SEARCH, recorder.actions(isSearchMode = true)))
        assertFalse(handleChatShortcut(AppShortcut.CLOSE_SEARCH, recorder.actions(isSearchMode = false)))

        assertEquals(listOf("openSearch", "closeSearch"), recorder.calls)
    }

    @Test
    fun `result navigation needs search mode and results`() {
        val recorder = Recorder()

        assertFalse(handleChatShortcut(AppShortcut.NEXT_SEARCH_RESULT, recorder.actions(isSearchMode = true)))
        assertFalse(handleChatShortcut(AppShortcut.PREVIOUS_SEARCH_RESULT, recorder.actions(hasSearchResults = true)))
        val searching = recorder.actions(isSearchMode = true, hasSearchResults = true)
        assertTrue(handleChatShortcut(AppShortcut.NEXT_SEARCH_RESULT, searching))
        assertTrue(handleChatShortcut(AppShortcut.PREVIOUS_SEARCH_RESULT, searching))

        assertEquals(listOf("next", "previous"), recorder.calls)
    }

    @Test
    fun `attaching and voice are blocked while loading and voice needs the mic`() {
        val recorder = Recorder()

        assertFalse(handleChatShortcut(AppShortcut.ATTACH_FILE, recorder.actions(isLoading = true)))
        assertFalse(handleChatShortcut(AppShortcut.TOGGLE_VOICE_RECORDING, recorder.actions(isLoading = true)))
        assertFalse(handleChatShortcut(AppShortcut.TOGGLE_VOICE_RECORDING, recorder.actions(isVoiceEnabled = false)))
        assertTrue(handleChatShortcut(AppShortcut.ATTACH_FILE, recorder.actions()))
        assertTrue(handleChatShortcut(AppShortcut.TOGGLE_VOICE_RECORDING, recorder.actions()))

        assertEquals(listOf("attach", "voice"), recorder.calls)
    }

    @Test
    fun `playback is consumed only when there is an answer and other keys pass through`() {
        val recorder = Recorder()

        assertTrue(handleChatShortcut(AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK, recorder.actions()))
        assertFalse(handleChatShortcut(AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK, recorder.actions(hasAnswerToPlay = false)))
        assertTrue(handleChatShortcut(AppShortcut.FOCUS_MESSAGE_LIST, recorder.actions()))
        assertFalse(handleChatShortcut(null, recorder.actions()))

        assertEquals(listOf("play", "focus"), recorder.calls)
    }

    @Test
    fun `indexing events update only the open project`() {
        val queued = IndexingQueuedEvent("p1", "Project", IndexingContainerType.PROJECT, blockedByContainerName = "Other")
        val otherProject = queued.copy(containerId = "p2")
        val collection = queued.copy(containerType = IndexingContainerType.RESOURCE_COLLECTION)

        assertEquals(RagIndexingState("queued"), ragIndexingUpdate(queued, "p1"))
        assertNull(ragIndexingUpdate(otherProject, "p1"))
        assertNull(ragIndexingUpdate(collection, "p1"))
        assertEquals(
            RagIndexingState.COMPLETED,
            ragIndexingUpdate(IndexingCompletedEvent("p1", "Project", IndexingContainerType.PROJECT, filesIndexed = 3), "p1"),
        )
    }

    @Test
    fun `progress is a percentage and zero when the total is unknown`() {
        fun progress(indexed: Int, total: Int) = IndexingInProgressEvent(
            containerId = "p1",
            containerName = "Project",
            containerType = IndexingContainerType.PROJECT,
            filesIndexed = indexed,
            totalFiles = total,
            resourceId = "r",
        )

        assertEquals(RagIndexingState("inprogress", 25), ragIndexingUpdate(progress(1, 4), "p1"))
        assertEquals(RagIndexingState("inprogress", 0), ragIndexingUpdate(progress(1, 0), "p1"))
    }

    @Test
    fun `the RAG indicator is hidden for unknown and queued states`() {
        assertNull(ragStatusText(RagIndexingState.UNKNOWN))
        assertNull(ragStatusText(RagIndexingState("queued")))
        assertEquals("RAG (In Progress - 40%)", ragStatusText(RagIndexingState("inprogress", 40)))
        assertEquals("RAG (In Progress)", ragStatusText(RagIndexingState("inprogress")))
        assertEquals("RAG", ragStatusText(RagIndexingState.COMPLETED))
    }

    @Test
    fun `a file over the limit is reported by name`(@TempDir dir: File) {
        val small = File(dir, "small.txt").apply { writeText("a") }
        val large = File(dir, "large.txt").apply { writeText("a".repeat(10)) }

        assertNull(oversizedFileError(listOf(small), maxFileSizeBytes = 5))
        val error = oversizedFileError(listOf(small, large), maxFileSizeBytes = 5)
        assertNotNull(error)
        assertTrue("'large.txt'" in error!!.message)
    }

    @Test
    fun `side panel files that are already attached are not added twice`(@TempDir dir: File) {
        val first = File(dir, "a.md").apply { writeText("a") }
        val second = File(dir, "b.md").apply { writeText("b") }
        val attached = listOf(first.toAttachment())

        val result = withNewFileAttachments(attached, listOf(first.absolutePath, second.absolutePath))

        assertEquals(listOf(first.absolutePath, second.absolutePath), result.map { it.filePath })
        assertEquals("md", result.last().mimeType)
        assertTrue(withNewFileAttachments(attached, listOf(first.absolutePath)) === attached)
    }

    @Test
    fun `bookmarks keep conversation order and long previews are cut`() {
        val messages = listOf("1", null, "3").map { ChatMessageDTO(id = it, content = "m$it", isUser = true, timestamp = null) }

        assertEquals(listOf("1", "3"), pinnedMessages(messages, setOf("3", "1")).map { it.id })
        assertEquals("abc", bookmarkPreview("abc"))
        assertEquals("a".repeat(200) + "…", bookmarkPreview("a".repeat(201)))
    }

    @Test
    fun `scroll positions are proportional and stay in range`() {
        assertEquals(500, searchResultScrollPosition(resultIndex = 5, messageCount = 10, maxScroll = 1000))
        assertEquals(250, messageScrollPosition(messageIndex = 1, messageCount = 4, maxScroll = 1000))
        assertEquals(1000, messageScrollPosition(messageIndex = 9, messageCount = 4, maxScroll = 1000))
    }
}
