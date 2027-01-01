/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.action

import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.chat.domain.SESSION_TITLE_MAX_LENGTH
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.AgentRunTitleUpdatedEvent
import io.askimo.core.logging.currentFileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val log = currentFileLogger()

/**
 * Best-effort AI title for an agent conversation — mirrors `ChatSessionService.createSession`'s
 * "AI title" block. On success, saves the title on every turn of [conversationId] and posts
 * [AgentRunTitleUpdatedEvent], so the run view and the history panel pick it up without a full
 * reload. Any failure keeps the fallback title.
 */
internal suspend fun refineAgentRunTitle(historyRepo: AgentRunHistoryRepository, conversationId: String, firstMessage: String) {
    try {
        val prompt = """
            Generate a short, concise title (150 words max, no quotes, no punctuation at end)
            for a conversation that starts with this user message:
            "$firstMessage"
            Respond with only the title, nothing else.
        """.trimIndent()
        val utilityChatClient = AppContext.getInstance().createUtilityClient()

        val aiTitle = utilityChatClient.sendMessage(prompt)
            .trim()
            .replace("\n", " ")
            .take(SESSION_TITLE_MAX_LENGTH)

        if (aiTitle.isNotBlank()) {
            withContext(Dispatchers.IO) { historyRepo.updateTitleForConversation(conversationId, aiTitle) }
            EventBus.post(AgentRunTitleUpdatedEvent(conversationId = conversationId, newTitle = aiTitle))
            log.debug("AI title generated for agent conversation {}: {}", conversationId, aiTitle)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.debug("Failed to generate AI title for agent conversation {}: {}", conversationId, e.message)
    }
}
