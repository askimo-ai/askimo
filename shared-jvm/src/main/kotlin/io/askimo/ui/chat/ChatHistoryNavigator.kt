/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.db.PaginationDirection
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.logging.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Instant

/**
 * Moves the visible window of a long conversation: loads older pages when scrolling up and
 * loads the messages around a target message (search results, bookmarks).
 */
internal class ChatHistoryNavigator(
    private val state: ChatUiState,
    private val scope: CoroutineScope,
    private val chatSessionService: ChatSessionService,
) {
    private val log = logger<ChatHistoryNavigator>()

    /** Prepends the previous page. No-op while loading or when there are no older messages. */
    fun loadPrevious() {
        val sessionId = state.currentSessionId.value
        val cursor = state.currentCursor
        if (state.isLoadingPrevious || !state.hasMoreMessages || cursor == null || sessionId == null) {
            return
        }

        scope.launch {
            try {
                state.isLoadingPrevious = true

                val (previousMessages, nextCursor) = withContext(Dispatchers.IO) {
                    chatSessionService.loadPreviousMessages(sessionId, cursor, MESSAGE_PAGE_SIZE)
                }

                state.messages = previousMessages + state.messages
                // Signals the UI that messages were prepended (restore viewport, don't scroll to bottom).
                state.prependGeneration++
                state.currentCursor = nextCursor
                state.hasMoreMessages = nextCursor != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load previous messages", e)
                state.errorMessage = ExceptionHandler.handle(e, "loading previous messages", "Failed to load previous messages. Please try again.")
            } finally {
                state.isLoadingPrevious = false
            }
        }
    }

    /**
     * Replaces the visible messages with up to half a page before and after the target, then asks
     * the UI to scroll to it. Search mode is intentionally left as is, since the target is often a
     * search result.
     */
    fun jumpToMessage(messageId: String, messageTimestamp: Instant) {
        val sessionId = state.currentSessionId.value ?: return

        scope.launch {
            try {
                state.isLoading = true
                val halfPageSize = MESSAGE_PAGE_SIZE / 2

                val (beforeMessages, afterMessages, targetMessage) = withContext(Dispatchers.IO) {
                    val (before, _) = chatSessionService.loadPreviousMessages(sessionId, messageTimestamp, halfPageSize)
                    val (after, _) = chatSessionService.getMessagesPaginated(
                        sessionId = sessionId,
                        limit = halfPageSize,
                        cursor = messageTimestamp,
                        direction = PaginationDirection.FORWARD,
                    )
                    val target = chatSessionService.getMessages(sessionId).find { it.id == messageId }
                    Triple(before, after, target)
                }

                state.messages = beforeMessages + listOfNotNull(targetMessage) + afterMessages
                state.currentCursor = beforeMessages.firstOrNull()?.timestamp
                state.hasMoreMessages = state.currentCursor != null

                state.isLoading = false
                // Signal ChatView to scroll to the target message after recomposition
                state.pendingScrollToMessageId = messageId
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.errorMessage = ExceptionHandler.handle(e, "jumping to message", "Failed to navigate to message. Please try again.")
                state.isLoading = false
            }
        }
    }
}
