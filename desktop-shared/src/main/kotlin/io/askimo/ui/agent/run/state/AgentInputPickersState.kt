/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentMentionItem
import io.askimo.ui.agent.run.model.AgentMentionProvider
import io.askimo.ui.agent.run.model.AgentMentionToken
import io.askimo.ui.agent.run.model.AgentSlashToken
import io.askimo.ui.agent.run.model.agentMentionProviders
import io.askimo.ui.agent.run.model.filterAgentSlashEntries
import io.askimo.ui.agent.run.model.findAgentMentionToken
import io.askimo.ui.agent.run.model.findAgentSlashToken
import io.askimo.ui.agent.run.model.removeAgentMentionToken
import io.askimo.ui.agent.run.model.replaceAgentSlashToken

/** The keys an open picker handles; the view maps key events to these. */
internal enum class AgentPickerKey {
    NEXT,
    PREVIOUS,
    ACCEPT,
    DISMISS,
}

/**
 * The slash-command and mention pickers of the goal input. Both follow the token at the cursor in
 * the draft; the slash picker wins when both could open.
 */
@Stable
internal class AgentInputPickersState(
    private val draft: () -> TextFieldValue,
    private val onDraftChange: (TextFieldValue) -> Unit,
    private val slashEntries: () -> List<AgentSlashEntry>,
    private val mentionProviders: () -> List<AgentMentionProvider>,
) {
    val slashToken: AgentSlashToken? by derivedStateOf { findAgentSlashToken(draft()) }

    val slashMatches: List<AgentSlashEntry> by derivedStateOf {
        slashToken?.let { filterAgentSlashEntries(slashEntries(), it.query) }.orEmpty()
    }

    var slashSelectedIndex by mutableIntStateOf(0)
        private set

    private var dismissedSlashKey by mutableStateOf<String?>(null)

    private val slashKey: String? get() = slashToken?.let { "${it.start}:${it.query}" }

    val isSlashPickerExpanded: Boolean get() = slashToken != null && slashKey != dismissedSlashKey

    val mentionToken: AgentMentionToken? by derivedStateOf {
        findAgentMentionToken(draft(), mentionProviders().mapTo(mutableSetOf()) { it.trigger })
    }

    private val mentionProvider: AgentMentionProvider?
        get() = mentionToken?.let { token -> mentionProviders().firstOrNull { it.trigger == token.trigger } }

    val mentionItems: List<AgentMentionItem> by derivedStateOf {
        mentionToken?.let { mentionProvider?.items(it.query) }.orEmpty()
    }

    var mentionSelectedIndex by mutableIntStateOf(0)
        private set

    private var dismissedMentionKey by mutableStateOf<String?>(null)

    val isMentionPickerExpanded: Boolean
        get() = !isSlashPickerExpanded && mentionItems.isNotEmpty() && mentionToken?.key != dismissedMentionKey

    fun resetSlashSelection() {
        slashSelectedIndex = 0
    }

    fun resetMentionSelection() {
        mentionSelectedIndex = mentionItems.indexOfFirst { it.isEnabled }.coerceAtLeast(0)
    }

    fun selectSlashEntry(index: Int, entry: AgentSlashEntry) {
        slashSelectedIndex = index
        insertSlashEntry(entry)
    }

    fun selectMention(index: Int, item: AgentMentionItem) {
        mentionSelectedIndex = index
        applyMention(item)
    }

    fun dismissSlashPicker() {
        dismissedSlashKey = slashKey
    }

    fun dismissMentionPicker() {
        dismissedMentionKey = mentionToken?.key
    }

    /**
     * Handles [key] for the open picker and returns whether it was consumed. The release of a picker
     * key is consumed too but does nothing, so one press moves the selection by one row.
     */
    fun onKey(key: AgentPickerKey, isKeyDown: Boolean): Boolean = when {
        isSlashPickerExpanded -> {
            if (isKeyDown) onSlashKey(key)
            true
        }

        isMentionPickerExpanded -> {
            if (isKeyDown) onMentionKey(key)
            true
        }

        else -> false
    }

    private fun onSlashKey(key: AgentPickerKey) {
        when (key) {
            AgentPickerKey.NEXT -> slashSelectedIndex = moveSelection(slashSelectedIndex, 1, slashMatches.size)
            AgentPickerKey.PREVIOUS -> slashSelectedIndex = moveSelection(slashSelectedIndex, -1, slashMatches.size)
            AgentPickerKey.ACCEPT -> slashMatches.getOrNull(slashSelectedIndex)?.let(::insertSlashEntry)
            AgentPickerKey.DISMISS -> dismissSlashPicker()
        }
    }

    private fun onMentionKey(key: AgentPickerKey) {
        when (key) {
            AgentPickerKey.NEXT -> mentionSelectedIndex = moveSelection(mentionSelectedIndex, 1, mentionItems.size)
            AgentPickerKey.PREVIOUS -> mentionSelectedIndex = moveSelection(mentionSelectedIndex, -1, mentionItems.size)
            AgentPickerKey.ACCEPT -> mentionItems.getOrNull(mentionSelectedIndex)?.let(::applyMention)
            AgentPickerKey.DISMISS -> dismissMentionPicker()
        }
    }

    private fun insertSlashEntry(entry: AgentSlashEntry) {
        val token = slashToken ?: return
        if (!entry.isInvocable) return
        onDraftChange(replaceAgentSlashToken(draft(), token, entry))
        dismissedSlashKey = null
    }

    private fun applyMention(item: AgentMentionItem) {
        val token = mentionToken ?: return
        if (!item.isEnabled) return
        mentionProvider?.select(item)
        onDraftChange(removeAgentMentionToken(draft(), token))
        dismissedMentionKey = null
    }

    private fun moveSelection(index: Int, step: Int, size: Int): Int = if (size == 0) index else (index + step).coerceIn(0, size - 1)
}

/**
 * Remembers the pickers of [viewModel]'s draft. Slash entries are refreshed while a slash token is
 * typed, and each new token starts its selection at the top (or the first enabled mention).
 */
@Composable
internal fun rememberAgentInputPickersState(
    viewModel: AgentRunViewModel,
    attachmentContext: AgentAttachmentContext,
): AgentInputPickersState {
    val currentViewModel = rememberUpdatedState(viewModel)
    val providers = remember(attachmentContext) { agentMentionProviders(attachmentContext) }
    val currentProviders = rememberUpdatedState(providers)
    val pickers = remember {
        AgentInputPickersState(
            draft = { currentViewModel.value.draftInput },
            onDraftChange = { currentViewModel.value.draftInput = it },
            slashEntries = { currentViewModel.value.slashEntries },
            mentionProviders = { currentProviders.value },
        )
    }
    val slashToken = pickers.slashToken
    LaunchedEffect(slashToken?.start, slashToken?.query, viewModel.selectedAgentId) {
        if (slashToken != null) viewModel.refreshSlashEntries()
    }
    LaunchedEffect(slashToken?.start, slashToken?.query, pickers.slashMatches) {
        pickers.resetSlashSelection()
    }
    LaunchedEffect(pickers.mentionToken?.key) {
        pickers.resetMentionSelection()
    }
    return pickers
}
