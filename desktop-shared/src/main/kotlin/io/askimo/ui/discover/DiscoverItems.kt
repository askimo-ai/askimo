/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.domain.PlanExecution
import kotlin.time.Instant

/** The kinds of work the Discover page offers, in their default order. */
enum class DiscoverKind { CHAT, AGENT, PLAN }

/** Filter tabs of the Discover "Recent" list. [kind] is null for "All". */
enum class RecentFilter(val kind: DiscoverKind?) {
    ALL(null),
    CHATS(DiscoverKind.CHAT),
    AGENT(DiscoverKind.AGENT),
    PLANS(DiscoverKind.PLAN),
    ;

    companion object {
        /** Parses a persisted filter name, falling back to [ALL] for unknown or missing values. */
        fun fromName(name: String?): RecentFilter = entries.firstOrNull { it.name == name } ?: ALL
    }
}

/** One entry of the Discover Continue strip or Recent list. */
sealed interface DiscoverItem {
    val kind: DiscoverKind
    val lastActivity: Instant

    /** Stable key for lazy lists and test tags. */
    val key: String

    /** A chat session without a project. */
    data class Chat(val session: ChatSession) : DiscoverItem {
        override val kind get() = DiscoverKind.CHAT
        override val lastActivity get() = session.updatedAt
        override val key get() = "chat:${session.id}"
    }

    /**
     * An agent conversation, represented by its latest turn.
     *
     * @property latestTurn the most recent run of the conversation; supplies its activity time and id.
     * @property workspaceName display name of the conversation's workspace.
     * @property workspacePath path of the conversation's workspace folder.
     * @property isFolderPresent false when the workspace folder is gone; such items can't be opened.
     */
    data class AgentConversation(
        val latestTurn: AgentRunRecord,
        val workspaceName: String,
        val workspacePath: String,
        val isFolderPresent: Boolean,
    ) : DiscoverItem {
        override val kind get() = DiscoverKind.AGENT
        override val lastActivity get() = latestTurn.createdAt
        override val key get() = "agent:${latestTurn.conversationId}"
    }

    /** A run of a plan that still exists. */
    data class PlanRun(val plan: PlanDef, val execution: PlanExecution) : DiscoverItem {
        override val kind get() = DiscoverKind.PLAN
        override val lastActivity get() = execution.updatedAt
        override val key get() = "plan:${execution.id}"
    }
}

/**
 * Recent activity of each kind, each list newest first.
 */
data class DiscoverActivity(
    val chats: List<DiscoverItem.Chat> = emptyList(),
    val agentConversations: List<DiscoverItem.AgentConversation> = emptyList(),
    val planRuns: List<DiscoverItem.PlanRun> = emptyList(),
) {
    private fun itemsOf(kind: DiscoverKind): List<DiscoverItem> = when (kind) {
        DiscoverKind.CHAT -> chats
        DiscoverKind.AGENT -> agentConversations
        DiscoverKind.PLAN -> planRuns
    }

    /**
     * Items shown in the Recent list for [filter], newest first.
     *
     * "All" merges every enabled kind and keeps the newest [limit]. A filter whose kind is
     * disabled behaves like "All" (see [effectiveFilter]).
     */
    fun recentItems(filter: RecentFilter, enabledKinds: Set<DiscoverKind>, limit: Int = RECENT_LIMIT): List<DiscoverItem> {
        val kinds = effectiveFilter(filter, enabledKinds).kind?.let(::listOf) ?: enabledKinds
        return kinds.flatMap(::itemsOf).sortedByDescending { it.lastActivity }.take(limit)
    }

    /** The newest item of each enabled kind, newest first. Empty when there is nothing to continue. */
    fun continueItems(enabledKinds: Set<DiscoverKind>): List<DiscoverItem> = DiscoverKind.entries
        .filter { it in enabledKinds }
        .mapNotNull { itemsOf(it).maxByOrNull(DiscoverItem::lastActivity) }
        .sortedByDescending { it.lastActivity }

    /** The kind of the most recent activity among enabled kinds; [DiscoverKind.CHAT] when there is none. */
    fun lastUsedKind(enabledKinds: Set<DiscoverKind>): DiscoverKind = continueItems(enabledKinds).firstOrNull()?.kind ?: DiscoverKind.CHAT

    companion object {
        /** Number of items loaded per kind and shown in the Recent list. */
        const val RECENT_LIMIT = 10
    }
}

/** Returns [filter], or [RecentFilter.ALL] when its kind is disabled. */
fun effectiveFilter(filter: RecentFilter, enabledKinds: Set<DiscoverKind>): RecentFilter = if (filter.kind == null || filter.kind in enabledKinds) filter else RecentFilter.ALL

/** Filter tabs to show: none when fewer than two kinds are enabled. */
fun visibleFilters(enabledKinds: Set<DiscoverKind>): List<RecentFilter> = if (enabledKinds.size < 2) emptyList() else RecentFilter.entries.filter { it.kind == null || it.kind in enabledKinds }

/** Action buttons in display order: [lastUsed] first, then the rest in default order. */
fun orderedActions(lastUsed: DiscoverKind, enabledKinds: Set<DiscoverKind>): List<DiscoverKind> = DiscoverKind.entries.filter { it in enabledKinds }.sortedBy { if (it == lastUsed) 0 else 1 }
