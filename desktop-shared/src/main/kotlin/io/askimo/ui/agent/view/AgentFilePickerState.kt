/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.ui.agent.common.model.QuickOpenFileResult
import io.askimo.ui.agent.common.model.indexWorkspaceFiles
import io.askimo.ui.agent.common.model.rankWorkspaceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext

internal const val MAX_QUICK_OPEN_RESULTS = 100

/** What the file picker list shows instead of (or as) its results. */
internal enum class AgentFilePickerContent { LOADING, FAILED, EMPTY, RESULTS }

/**
 * State of the fuzzy workspace file picker: the scanned files, the ranked results for the current
 * query and the keyboard selection. The dialog creates one per work directory.
 */
@Stable
internal class AgentFilePickerState(
    private val workDir: File,
    private val indexFiles: (File) -> List<File> = ::indexWorkspaceFiles,
) {
    /** The search field's value; its composition tells the key handler when an IME is mid-word. */
    var queryValue by mutableStateOf(TextFieldValue(""))
        private set
    val query: String get() = queryValue.text
    var files by mutableStateOf<List<File>>(emptyList())
        private set
    var isLoading by mutableStateOf(true)
        private set
    var isRanking by mutableStateOf(false)
        private set
    var hasScanFailed by mutableStateOf(false)
        private set
    var selectedIndex by mutableIntStateOf(0)
        private set
    var results by mutableStateOf<List<QuickOpenFileResult>>(emptyList())
        private set

    val content: AgentFilePickerContent
        get() = when {
            isLoading || isRanking -> AgentFilePickerContent.LOADING
            hasScanFailed -> AgentFilePickerContent.FAILED
            results.isEmpty() -> AgentFilePickerContent.EMPTY
            else -> AgentFilePickerContent.RESULTS
        }

    /** The row to scroll to so the selection stays visible, or null when there are no results. */
    val scrollTarget: Int?
        get() = if (results.isEmpty()) null else selectedIndex.coerceIn(0, results.lastIndex)

    val selectedFile: File?
        get() = results.getOrNull(selectedIndex)?.file

    fun updateQuery(value: TextFieldValue) {
        queryValue = value
    }

    fun resetSelection() {
        selectedIndex = 0
    }

    fun selectNext() {
        if (results.isNotEmpty()) selectedIndex = (selectedIndex + 1).coerceAtMost(results.lastIndex)
    }

    fun selectPrevious() {
        if (results.isNotEmpty()) selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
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

    suspend fun rank(recentPaths: List<String>, context: CoroutineContext = Dispatchers.Default) {
        isRanking = true
        val currentQuery = query
        val currentFiles = files
        results = withContext(context) {
            rankWorkspaceFiles(workDir, currentFiles, currentQuery, recentPaths).take(MAX_QUICK_OPEN_RESULTS)
        }
        isRanking = false
    }

    /** Handles a key press in the search field; returns whether the key was consumed. */
    fun onKeyDown(key: Key, onPickFile: (File) -> Unit, onDismiss: () -> Unit): Boolean = when (key) {
        Key.DirectionDown -> {
            selectNext()
            true
        }

        Key.DirectionUp -> {
            selectPrevious()
            true
        }

        Key.Enter -> {
            selectedFile?.let(onPickFile)
            true
        }

        Key.Escape -> {
            onDismiss()
            true
        }

        else -> false
    }
}

/** The folder part of a workspace-relative path, or "" for a file at the workspace root. */
internal fun filePickerFolder(relativePath: String): String = relativePath.substringBeforeLast('/', "")

/** In multi-select mode ([checkedPaths] != null), whether [file] is currently checked. */
internal fun isFilePickerChecked(checkedPaths: Set<String>?, file: File): Boolean = checkedPaths != null && file.path in checkedPaths

/** Indices in [text] matched, in order, by the characters of [query] (case and whitespace ignored). */
internal fun fuzzyMatchIndices(text: String, query: String): List<Int> {
    val normalizedQuery = query.lowercase().filterNot(Char::isWhitespace)
    val normalizedText = text.lowercase()
    var searchFrom = 0
    return normalizedQuery.mapNotNull { character ->
        val match = normalizedText.indexOf(character, searchFrom)
        if (match < 0) {
            null
        } else {
            searchFrom = match + 1
            match
        }
    }
}
