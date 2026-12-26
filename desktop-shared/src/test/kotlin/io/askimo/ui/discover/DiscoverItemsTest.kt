/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.plan.domain.WorkflowNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class DiscoverItemsTest {

    private val base = Instant.parse("2026-01-01T00:00:00Z")
    private val allKinds = DiscoverKind.entries.toSet()

    private fun chat(id: String, minute: Int) = DiscoverItem.Chat(ChatSession(id = id, title = id, updatedAt = base.plus(minute.minutes)))

    private fun agent(conversationId: String, minute: Int) = DiscoverItem.AgentConversation(
        latestTurn = AgentRunRecord(
            workspaceId = "ws",
            conversationId = conversationId,
            title = conversationId,
            userInput = "",
            response = "",
            error = null,
            activityLog = emptyList(),
            createdAt = base.plus(minute.minutes),
        ),
        workspaceName = "ws",
        workspacePath = "/ws",
        isFolderPresent = true,
    )

    private fun planRun(id: String, minute: Int) = DiscoverItem.PlanRun(
        plan = PlanDef(id = "plan", name = "Plan", steps = emptyMap(), workflow = WorkflowNode.Step("s")),
        execution = PlanExecution(id = id, planId = "plan", planName = "Plan", updatedAt = base.plus(minute.minutes)),
    )

    private val activity = DiscoverActivity(
        chats = listOf(chat("c2", 5), chat("c1", 1)),
        agentConversations = listOf(agent("a1", 4)),
        planRuns = listOf(planRun("p2", 3), planRun("p1", 2)),
    )

    @Test
    fun `All merges every kind newest first and keeps the limit`() {
        assertEquals(listOf("chat:c2", "agent:a1", "plan:p2", "plan:p1", "chat:c1"), activity.recentItems(RecentFilter.ALL, allKinds).map { it.key })
        assertEquals(listOf("chat:c2", "agent:a1"), activity.recentItems(RecentFilter.ALL, allKinds, limit = 2).map { it.key })
    }

    @Test
    fun `a kind filter shows only that kind`() {
        assertEquals(listOf("plan:p2", "plan:p1"), activity.recentItems(RecentFilter.PLANS, allKinds).map { it.key })
        assertEquals(listOf("chat:c2", "chat:c1"), activity.recentItems(RecentFilter.CHATS, allKinds).map { it.key })
    }

    @Test
    fun `disabled kinds are left out and their filter falls back to All`() {
        val chatAndPlans = setOf(DiscoverKind.CHAT, DiscoverKind.PLAN)

        assertEquals(listOf("chat:c2", "plan:p2", "plan:p1", "chat:c1"), activity.recentItems(RecentFilter.AGENT, chatAndPlans).map { it.key })
        assertEquals(RecentFilter.ALL, effectiveFilter(RecentFilter.AGENT, chatAndPlans))
        assertEquals(listOf(RecentFilter.ALL, RecentFilter.CHATS, RecentFilter.PLANS), visibleFilters(chatAndPlans))
        assertEquals(emptyList<RecentFilter>(), visibleFilters(setOf(DiscoverKind.CHAT)))
    }

    @Test
    fun `continue shows the newest item of each enabled kind, newest first`() {
        assertEquals(listOf("chat:c2", "agent:a1", "plan:p2"), activity.continueItems(allKinds).map { it.key })
        assertEquals(listOf("chat:c2", "plan:p2"), activity.continueItems(setOf(DiscoverKind.CHAT, DiscoverKind.PLAN)).map { it.key })
    }

    @Test
    fun `last used kind follows the newest activity and defaults to chat`() {
        val agentNewest = activity.copy(agentConversations = listOf(agent("a2", 9)))

        assertEquals(DiscoverKind.AGENT, agentNewest.lastUsedKind(allKinds))
        assertEquals(DiscoverKind.CHAT, agentNewest.lastUsedKind(setOf(DiscoverKind.CHAT, DiscoverKind.PLAN)))
        assertEquals(DiscoverKind.CHAT, DiscoverActivity().lastUsedKind(allKinds))
    }

    @Test
    fun `actions put the last used kind first and keep the default order otherwise`() {
        assertEquals(listOf(DiscoverKind.PLAN, DiscoverKind.CHAT, DiscoverKind.AGENT), orderedActions(DiscoverKind.PLAN, allKinds))
        assertEquals(listOf(DiscoverKind.CHAT, DiscoverKind.PLAN), orderedActions(DiscoverKind.CHAT, setOf(DiscoverKind.PLAN, DiscoverKind.CHAT)))
    }

    @Test
    fun `unknown persisted filter names fall back to All`() {
        assertEquals(RecentFilter.PLANS, RecentFilter.fromName("PLANS"))
        assertEquals(RecentFilter.ALL, RecentFilter.fromName("bogus"))
        assertEquals(RecentFilter.ALL, RecentFilter.fromName(null))
    }
}
