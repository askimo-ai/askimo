/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.logging.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saves per-session chat settings (directive, web search, resource collections, MCP servers)
 * in the background after the UI has already updated optimistically.
 */
internal class SessionSettingsPersister(
    private val scope: CoroutineScope,
    private val chatSessionService: ChatSessionService,
) {
    private val log = logger<SessionSettingsPersister>()

    // Latest in-flight write per session for order-sensitive settings. Each new write joins the
    // previous one (cancellation can't interrupt an in-flight DB write), so the last write wins.
    private val enabledMcpServersWriteJobs = mutableMapOf<String, Job>()
    private val activeResourceCollectionsWriteJobs = mutableMapOf<String, Job>()

    fun saveDirective(sessionId: String, directiveId: String?) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    chatSessionService.updateSessionDirective(sessionId, directiveId)
                }
                log.debug("Updated directive for session $sessionId to ${directiveId ?: "none"}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to update session directive: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }

    fun saveWebSearch(sessionId: String, enabled: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) {
                chatSessionService.setWebSearchForSession(sessionId, enabled)
            }
            log.debug("Web search in RAG set to $enabled for session $sessionId")
        }
    }

    /**
     * Persisting invalidates the session's cached ChatClient (see
     * `ChatSessionService.updateSessionActiveResourceCollections`) so the next message rebuilds
     * the RAG retriever against the new selection.
     */
    fun saveActiveResourceCollections(sessionId: String, collectionIds: List<String>) {
        saveInOrder(activeResourceCollectionsWriteJobs, sessionId, "active resource collections") {
            chatSessionService.updateSessionActiveResourceCollections(sessionId, collectionIds)
            log.debug("Updated active resource collections for session {} to {}", sessionId, collectionIds)
        }
    }

    fun saveEnabledMcpServers(sessionId: String, serverIds: Set<String>) {
        saveInOrder(enabledMcpServersWriteJobs, sessionId, "enabled MCP servers") {
            chatSessionService.updateSessionEnabledMcpServers(sessionId, serverIds.toList())
            log.debug("Updated enabled MCP servers for session {} to {}", sessionId, serverIds)
        }
    }

    private fun saveInOrder(jobs: MutableMap<String, Job>, sessionId: String, what: String, write: () -> Unit) {
        val previousJob = jobs[sessionId]
        jobs[sessionId] = scope.launch {
            previousJob?.join()
            try {
                withContext(Dispatchers.IO) { write() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to update session $what: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }
}
