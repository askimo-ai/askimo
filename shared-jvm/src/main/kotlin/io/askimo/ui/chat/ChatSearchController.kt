/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.logging.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Instant

/**
 * In-session message search: query, results, and wrap-around navigation between results.
 * Each selected result is shown through [jumpToMessage].
 */
internal class ChatSearchController(
    private val state: ChatUiState,
    private val scope: CoroutineScope,
    private val chatSessionService: ChatSessionService,
    private val jumpToMessage: (messageId: String, timestamp: Instant) -> Unit,
) {
    private val log = logger<ChatSearchController>()

    var isSearching by mutableStateOf(false)
        private set

    var searchQuery by mutableStateOf("")
        private set

    var currentSearchResultIndex by mutableStateOf(0)
        private set

    var searchResults by mutableStateOf<List<ChatMessageDTO>>(emptyList())
        private set

    var isSearchMode by mutableStateOf(false)
        private set

    fun search(query: String) {
        val sessionId = state.currentSessionId.value ?: return

        searchQuery = query

        if (query.isBlank()) {
            searchResults = emptyList()
            currentSearchResultIndex = 0
            return
        }

        scope.launch {
            try {
                isSearching = true
                isSearchMode = true

                searchResults = withContext(Dispatchers.IO) {
                    chatSessionService.searchMessages(sessionId, query, SEARCH_LIMIT)
                }
                currentSearchResultIndex = 0
                showCurrentResult()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to search messages", e)
                state.errorMessage = ExceptionHandler.handle(e, "searching messages", "Search failed. Please try again.")
            } finally {
                isSearching = false
            }
        }
    }

    fun enableSearchMode() {
        isSearchMode = true
    }

    fun clear() {
        searchQuery = ""
        searchResults = emptyList()
        currentSearchResultIndex = 0
        isSearchMode = false
    }

    fun next() {
        if (searchResults.isEmpty()) return
        currentSearchResultIndex = (currentSearchResultIndex + 1) % searchResults.size
        showCurrentResult()
    }

    fun previous() {
        if (searchResults.isEmpty()) return
        currentSearchResultIndex = if (currentSearchResultIndex == 0) searchResults.size - 1 else currentSearchResultIndex - 1
        showCurrentResult()
    }

    private fun showCurrentResult() {
        val result = searchResults.getOrNull(currentSearchResultIndex) ?: return
        val id = result.id
        val timestamp = result.timestamp
        if (id != null && timestamp != null) {
            jumpToMessage(id, timestamp)
        }
    }

    private companion object {
        const val SEARCH_LIMIT = 100
    }
}
