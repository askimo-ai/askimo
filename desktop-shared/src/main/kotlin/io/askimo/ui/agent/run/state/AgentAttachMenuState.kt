/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.ui.agent.common.model.QuickOpenFileResult
import io.askimo.ui.agent.common.model.indexWorkspaceFiles
import io.askimo.ui.agent.common.model.rankWorkspaceFiles
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.canPickAttachFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext

private const val MAX_ATTACH_SEARCH_RESULTS = 50

/** What the search part of the attach popup shows below the search field. */
internal enum class AgentAttachSearchContent {
    LOADING,
    FAILED,
    EMPTY,
    RESULTS,
}

/**
 * The paperclip popup of the agent input. It opens on the open editor files and switches to a
 * workspace search; picking a file toggles it, closes the popup and gives focus back to the input.
 */
@Stable
internal class AgentAttachMenuState(
    private val workDir: File,
    initialSearchRequestKey: Int,
    private val indexFiles: (File) -> List<File> = ::indexWorkspaceFiles,
) {
    var isExpanded by mutableStateOf(false)
        private set
    var isSearchMode by mutableStateOf(false)
        private set
    var query by mutableStateOf(TextFieldValue())
        private set
    var files by mutableStateOf<List<File>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var hasScanFailed by mutableStateOf(false)
        private set
    var results by mutableStateOf<List<QuickOpenFileResult>>(emptyList())
        private set
    var selectedIndex by mutableIntStateOf(0)
        private set
    var isSearchFocusRequested by mutableStateOf(false)
        private set

    private var observedSearchRequestKey = initialSearchRequestKey

    val content: AgentAttachSearchContent
        get() = when {
            isLoading -> AgentAttachSearchContent.LOADING
            hasScanFailed -> AgentAttachSearchContent.FAILED
            results.isEmpty() -> AgentAttachSearchContent.EMPTY
            else -> AgentAttachSearchContent.RESULTS
        }

    fun openMenu() {
        isSearchMode = false
        query = TextFieldValue()
        isExpanded = true
    }

    fun openSearch() {
        isSearchMode = true
        query = TextFieldValue()
        isSearchFocusRequested = true
    }

    fun showOpenFiles() {
        isSearchMode = false
        query = TextFieldValue()
    }

    fun close() {
        isExpanded = false
        isSearchMode = false
        query = TextFieldValue()
    }

    fun updateQuery(value: TextFieldValue) {
        query = value
    }

    fun resetSelection() {
        selectedIndex = 0
    }

    fun onSearchFocusRequested() {
        isSearchFocusRequested = false
    }

    /** The attach-file shortcut bumps [key]; the key seen when the popup was created doesn't open it. */
    fun onSearchRequest(key: Int) {
        val shouldOpenSearch = key > 0 && key != observedSearchRequestKey
        observedSearchRequestKey = key
        if (shouldOpenSearch) {
            isExpanded = true
            openSearch()
        }
    }

    suspend fun scan(context: CoroutineContext = Dispatchers.IO) {
        isLoading = true
        hasScanFailed = false
        try {
            files = withContext(context) { indexFiles(workDir) }
        } catch (_: IOException) {
            hasScanFailed = true
        } finally {
            isLoading = false
        }
    }

    suspend fun rank(openFilePaths: List<String>, context: CoroutineContext = Dispatchers.Default) {
        if (isLoading || hasScanFailed) return
        val scannedFiles = files
        val queryText = query.text
        results = withContext(context) {
            rankWorkspaceFiles(workDir, scannedFiles, queryText, openFilePaths).take(MAX_ATTACH_SEARCH_RESULTS)
        }
    }

    fun pick(file: File, context: AgentAttachmentContext) {
        context.toggleFile(file)
        close()
        context.onRequestInputFocus()
    }

    /** Handles a key typed in the search field; every [AgentPickerKey] is consumed. */
    fun onSearchKey(key: AgentPickerKey, context: AgentAttachmentContext): Boolean {
        when (key) {
            AgentPickerKey.NEXT -> moveSelection(1)
            AgentPickerKey.PREVIOUS -> moveSelection(-1)
            AgentPickerKey.ACCEPT -> pickSelected(context)
            AgentPickerKey.DISMISS -> dismiss(context)
        }
        return true
    }

    private fun moveSelection(delta: Int) {
        if (results.isNotEmpty()) selectedIndex = (selectedIndex + delta).coerceIn(0, results.lastIndex)
    }

    private fun pickSelected(context: AgentAttachmentContext) {
        val file = results.getOrNull(selectedIndex)?.file ?: return
        if (canPickAttachFile(file.path in context.selectedAbsolutePaths, context.attachments.isFull)) pick(file, context)
    }

    private fun dismiss(context: AgentAttachmentContext) {
        if (query.text.isNotEmpty()) {
            query = TextFieldValue()
        } else {
            close()
            context.onRequestInputFocus()
        }
    }
}

/**
 * Remembers the attach popup of [context]'s workspace and runs its scan, ranking and search
 * shortcut. A new workspace starts a fresh, closed popup.
 */
@Composable
internal fun rememberAgentAttachMenuState(context: AgentAttachmentContext): AgentAttachMenuState {
    val workDir = context.attachments.workDir
    val state = remember(workDir) { AgentAttachMenuState(workDir, context.searchRequestKey) }
    val isSearching = state.isExpanded && state.isSearchMode

    LaunchedEffect(state, isSearching) {
        if (isSearching) state.scan()
    }

    LaunchedEffect(state, isSearching, state.files, state.query.text, context.openFilePaths, state.isLoading, state.hasScanFailed) {
        if (isSearching) state.rank(context.openFilePaths)
    }

    LaunchedEffect(state, context.searchRequestKey) {
        state.onSearchRequest(context.searchRequestKey)
    }

    LaunchedEffect(state, state.query.text, state.results) {
        state.resetSelection()
    }

    return state
}
