/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.db.PaginationDirection
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.core.memory.TokenAwareSummarizingMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

/** Tests for the smaller [ChatViewModel] collaborators: search, history, settings and memory status. */
class ChatViewModelCollaboratorsTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val service = mock<ChatSessionService>()
    private val state = ChatUiState(initialDirective = null).apply { currentSessionId.value = "s1" }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    // --- ChatSearchController ---

    private val jumps = Collections.synchronizedList(mutableListOf<String>())
    private val search = ChatSearchController(state, scope, service) { id, _ -> jumps += id }

    private fun searchWithResults(vararg ids: String) {
        whenever(service.searchMessages("s1", "q", 100)).thenReturn(ids.map { aiMessage(it) })
        search.search("q")
        eventually { !search.isSearching && search.searchResults.size == ids.size }
    }

    @Test
    fun `search shows results and jumps to the first one`() {
        searchWithResults("a", "b", "c")

        assertTrue(search.isSearchMode)
        assertEquals(0, search.currentSearchResultIndex)
        assertEquals(listOf("a"), jumps)
    }

    @Test
    fun `next and previous wrap around the results`() {
        searchWithResults("a", "b", "c")

        search.next()
        search.next()
        search.next()
        assertEquals(0, search.currentSearchResultIndex)

        search.previous()
        assertEquals(2, search.currentSearchResultIndex)
        assertEquals(listOf("a", "b", "c", "a", "c"), jumps)
    }

    @Test
    fun `blank query clears results without querying`() {
        searchWithResults("a")

        search.search("  ")

        assertTrue(search.searchResults.isEmpty())
        verify(service, never()).searchMessages(eq("s1"), eq("  "), any())
    }

    // --- ChatHistoryNavigator ---

    private val history = ChatHistoryNavigator(state, scope, service)

    @Test
    fun `jumpToMessage shows half a page around the target and requests a scroll`() {
        val target = Instant.fromEpochSeconds(100)
        whenever(service.loadPreviousMessages("s1", target, MESSAGE_PAGE_SIZE / 2)).thenReturn(listOf(userMessage("before")) to null)
        whenever(service.getMessagesPaginated("s1", MESSAGE_PAGE_SIZE / 2, target, PaginationDirection.FORWARD))
            .thenReturn(listOf(aiMessage("after")) to null)
        whenever(service.getMessages("s1")).thenReturn(listOf(userMessage("before"), aiMessage("target"), aiMessage("after")))

        history.jumpToMessage("target", target)
        eventually { state.pendingScrollToMessageId == "target" }

        assertEquals(listOf("before", "target", "after"), state.messages.map { it.id })
        assertEquals(userMessage("before").timestamp, state.currentCursor)
        assertTrue(state.hasMoreMessages)
        assertFalse(state.isLoading)
    }

    @Test
    fun `loadPrevious prepends the older page and signals a prepend`() {
        val cursor = Instant.fromEpochSeconds(50)
        state.messages = listOf(userMessage("newer"))
        state.currentCursor = cursor
        state.hasMoreMessages = true
        whenever(service.loadPreviousMessages("s1", cursor, MESSAGE_PAGE_SIZE)).thenReturn(listOf(userMessage("older")) to null)

        history.loadPrevious()
        eventually { state.prependGeneration == 1 && !state.isLoadingPrevious }

        assertEquals(listOf("older", "newer"), state.messages.map { it.id })
        assertFalse(state.hasMoreMessages)
        assertNull(state.currentCursor)
    }

    @Test
    fun `loadPrevious does nothing when there are no older messages`() {
        state.currentCursor = Instant.fromEpochSeconds(50)
        state.hasMoreMessages = false

        history.loadPrevious()

        verifyNoInteractions(service)
    }

    // --- SessionSettingsPersister ---

    @Test
    fun `a later MCP server selection is saved after an earlier slow one`() {
        val persister = SessionSettingsPersister(scope, service)
        val calls = Collections.synchronizedList(mutableListOf<String>())
        val releaseFirst = CountDownLatch(1)
        whenever(service.updateSessionEnabledMcpServers(eq("s1"), any())).thenAnswer { invocation ->
            val ids = invocation.getArgument<List<String>>(1)
            calls += "start $ids"
            if (ids == listOf("first")) releaseFirst.await(2, TimeUnit.SECONDS)
            calls += "end $ids"
            true
        }

        persister.saveEnabledMcpServers("s1", setOf("first"))
        persister.saveEnabledMcpServers("s1", setOf("second"))
        eventually { calls.size == 1 }
        releaseFirst.countDown()
        eventually { calls.size == 4 }

        assertEquals(listOf("start [first]", "end [first]", "start [second]", "end [second]"), calls)
    }

    @Test
    fun `a failed resource collection save does not block the next one`() {
        val persister = SessionSettingsPersister(scope, service)
        whenever(service.updateSessionActiveResourceCollections("s1", listOf("bad"))).thenThrow(IllegalStateException("db down"))
        whenever(service.updateSessionActiveResourceCollections("s1", listOf("good"))).thenReturn(true)

        persister.saveActiveResourceCollections("s1", listOf("bad"))
        persister.saveActiveResourceCollections("s1", listOf("good"))

        eventually { runCatching { verify(service).updateSessionActiveResourceCollections("s1", listOf("good")) }.isSuccess }
    }

    // --- ChatMemoryStatus ---

    private val pressure = MutableStateFlow(MemoryPressureLevel.NORMAL)
    private val utilization = MutableStateFlow(0f)
    private val summarizing = MutableStateFlow(false)
    private val memory = mock<TokenAwareSummarizingMemory>().also {
        whenever(it.pressureLevel).thenReturn(pressure)
        whenever(it.utilization).thenReturn(utilization)
        whenever(it.isSummarizing).thenReturn(summarizing)
        whenever(it.usedTokens).thenReturn(MutableStateFlow(1_200))
        whenever(it.budgetTokens).thenReturn(MutableStateFlow(4_000))
        whenever(it.isContextSizeLearned).thenReturn(MutableStateFlow(true))
    }

    @Test
    fun `memory status follows the session memory and clamps utilization`() {
        whenever(service.getOrCreateMemoryForSession("s1")).thenReturn(memory)
        val status = ChatMemoryStatus(scope, service)

        status.subscribe("s1")
        pressure.value = MemoryPressureLevel.CRITICAL
        utilization.value = 1.4f

        eventually { status.pressureLevel == MemoryPressureLevel.CRITICAL && status.utilization == 1f }
        assertEquals(1_200, status.usedTokens)
        assertEquals(4_000, status.budgetTokens)
        assertTrue(status.isContextSizeLearned)
    }

    @Test
    fun `reset returns to defaults and stops following the old memory`() {
        whenever(service.getOrCreateMemoryForSession("s1")).thenReturn(memory)
        val status = ChatMemoryStatus(scope, service)
        status.subscribe("s1")
        pressure.value = MemoryPressureLevel.CRITICAL
        eventually { status.pressureLevel == MemoryPressureLevel.CRITICAL }

        status.reset()
        pressure.value = MemoryPressureLevel.WARNING
        Thread.sleep(50)

        assertEquals(MemoryPressureLevel.NORMAL, status.pressureLevel)
        assertEquals(0, status.usedTokens)
    }

    @Test
    fun `compress is ignored while a compression is already running`() {
        whenever(service.getOrCreateMemoryForSession("s1")).thenReturn(memory)
        val status = ChatMemoryStatus(scope, service)
        status.subscribe("s1")
        summarizing.value = true
        eventually { status.isCompressing }

        status.compress("s1")

        verify(service, never()).getMemoryForSession(anyOrNull())
    }

    @Test
    fun `compress forces compaction of the cached memory`() {
        whenever(service.getMemoryForSession("s1")).thenReturn(memory)
        val status = ChatMemoryStatus(scope, service)

        status.compress("s1")

        eventually { runCatching { verify(memory).forceCompact() }.isSuccess }
    }
}
