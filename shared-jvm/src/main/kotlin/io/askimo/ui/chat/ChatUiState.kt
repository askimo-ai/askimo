/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.ToolApprovalRequest
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Instant

internal const val MESSAGE_PAGE_SIZE = 50
internal const val MESSAGE_BUFFER_THRESHOLD = MESSAGE_PAGE_SIZE * 2

/**
 * Observable conversation state shared by [ChatViewModel] and its collaborators
 * ([ChatTurnRunner], [ChatHistoryNavigator]). [ChatViewModel] exposes these fields
 * read-only; only the view model and its collaborators mutate them.
 */
internal class ChatUiState(initialDirective: String?) {
    val currentSessionId = MutableStateFlow<String?>(null)

    var messages by mutableStateOf(emptyList<ChatMessageDTO>())
    var isLoading by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var currentResponse by mutableStateOf("")

    var isLoadingPrevious by mutableStateOf(false)
    var hasMoreMessages by mutableStateOf(false)

    /** Cursor (oldest loaded message's timestamp) for loading older messages; not observed by the UI. */
    var currentCursor: Instant? = null

    // Incremented on each prepend, letting the UI tell a prepend (keep viewport) apart
    // from an append (scroll to bottom).
    var prependGeneration by mutableStateOf(0)

    var selectedDirective by mutableStateOf(initialDirective)

    /** Persistent user-selected resource collections for this session (chip state). */
    var activeResourceCollectionIds by mutableStateOf<List<String>>(emptyList())

    /** Persistent set of MCP server IDs enabled in this session's tools popup. */
    var enabledMcpServerIds by mutableStateOf<Set<String>>(emptySet())

    var sessionTitle by mutableStateOf<String?>(null)
    var project by mutableStateOf<Project?>(null)

    var activeTimeline by mutableStateOf<List<TurnTimelineEntry>>(emptyList())
    var pendingToolApproval by mutableStateOf<ToolApprovalRequest?>(null)

    // Per-message timelines (incl. thinking) for turns completed earlier in this session,
    // keyed by message id — mirrors AgentRunArea's completedGroups. Falls back to
    // ChatMessageDTO.contentBlocks (tool+text only) once no longer in this map.
    var completedTimelines by mutableStateOf<Map<String, List<TurnTimelineGroup>>>(emptyMap())

    var bookmarkedMessageIds by mutableStateOf<Set<String>>(emptySet())
    var pendingScrollToMessageId by mutableStateOf<String?>(null)

    // The user message currently being edited, or null. Session-scoped (one ChatViewModel per
    // session, cached in SessionManager)
    var editingMessage by mutableStateOf<ChatMessageDTO?>(null)
}
