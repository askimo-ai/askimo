/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import io.askimo.core.config.AppConfig
import kotlinx.coroutines.flow.Flow
import java.nio.file.Path

enum class SearchMode { LITERAL, REGEX }

/**
 * One Find in Files query. [includeGlobs] and [excludeGlobs] use `.gitignore` syntax relative
 * to [root], like ripgrep's `-g`. [scope] limits the search to a folder inside [root].
 */
data class WorkspaceSearchRequest(
    val root: Path,
    val query: String,
    val mode: SearchMode = SearchMode.LITERAL,
    val isCaseSensitive: Boolean = false,
    val isWholeWord: Boolean = false,
    val includeGlobs: List<String> = emptyList(),
    val excludeGlobs: List<String> = emptyList(),
    val scope: Path? = null,
)

/** The current text of an open editor document, searched instead of the file on disk. */
data class OpenBufferSnapshot(val path: Path, val text: String)

enum class SearchBackend { RIPGREP, JVM_FALLBACK }

enum class WorkspaceSearchFailure {
    INVALID_PATTERN,
    MULTILINE_NOT_SUPPORTED,
    INVALID_SCOPE,
    ERROR,
}

/**
 * A bounded window of the matched line. [matchStart] and [matchEnd] index into [text]; the
 * match may be clipped at the window's end. `\r` characters are shown as spaces.
 */
data class SearchPreview(
    val text: String,
    val matchStart: Int,
    val matchEnd: Int,
    val isCutAtStart: Boolean,
    val isCutAtEnd: Boolean,
)

/**
 * One match. Columns are 0-based UTF-16 offsets within the line, and [line] is 1-based. On line 1
 * they exclude a leading UTF-8 BOM, like ripgrep; see [WorkspaceSearchOffsets.bomShift].
 *
 * [matchedText] holds at most [MAX_MATCHED_TEXT_CHARS] characters; [length] is the full length.
 */
data class SearchMatch(
    val line: Int,
    val startColumn: Int,
    val endColumn: Int,
    val matchedText: String,
    val preview: SearchPreview,
) {
    /** Identifies the match within its file's result set. */
    val id: String get() = "$line:$startColumn"

    /** 1-based column for display. */
    val column: Int get() = startColumn + 1

    val length: Int get() = endColumn - startColumn

    companion object {
        const val MAX_MATCHED_TEXT_CHARS = 1_000
    }
}

sealed interface WorkspaceSearchEvent {
    data class Started(val backend: SearchBackend, val fallbackReason: String? = null) : WorkspaceSearchEvent

    /** All matches of one file, in line order. [isFromOpenBuffer] marks results from an editor's text. */
    data class FileMatches(
        val file: Path,
        val matches: List<SearchMatch>,
        val isFromOpenBuffer: Boolean = false,
    ) : WorkspaceSearchEvent

    data class Progress(val filesScanned: Long) : WorkspaceSearchEvent

    /**
     * [isTruncated] is true when a cap was hit or a file was skipped by the regex time budget
     * ([regexTimeouts] counts those files). [areOpenBuffersSkipped] is true when the query is not a
     * valid Java regex, so open editors were not searched and their on-disk contents were used.
     */
    data class Completed(
        val filesScanned: Long,
        val matchCount: Int,
        val isTruncated: Boolean,
        val warnings: List<String> = emptyList(),
        val regexTimeouts: Int = 0,
        val areOpenBuffersSkipped: Boolean = false,
    ) : WorkspaceSearchEvent

    data class Failed(
        val reason: WorkspaceSearchFailure,
        val message: String,
        val cause: Throwable? = null,
    ) : WorkspaceSearchEvent
}

/**
 * Streams the results of one search. Collect it on a lifecycle scope and cancel collection to
 * abandon the search; an abandoned search emits no [WorkspaceSearchEvent.Completed].
 */
interface WorkspaceSearcher {
    fun search(
        request: WorkspaceSearchRequest,
        openBuffers: List<OpenBufferSnapshot> = emptyList(),
    ): Flow<WorkspaceSearchEvent>
}

/** Limits read when a search starts. */
data class WorkspaceSearchSettings(
    val maxResults: Int = 20_000,
    val maxMatchesPerFile: Int = 1_000,
    val maxFileSizeKb: Int = 512,
    val extraExcludeGlobs: List<String> = emptyList(),
    val maxConcurrentScans: Int = 4,
    val regexTimeoutMillisPerFile: Long = 2_000,
) {
    val maxFileSizeBytes: Long get() = maxFileSizeKb * 1024L

    companion object {
        fun fromAppConfig(): WorkspaceSearchSettings {
            val search = AppConfig.workspaceSearch
            return WorkspaceSearchSettings(
                maxResults = search.maxResults,
                maxMatchesPerFile = search.maxMatchesPerFile,
                maxFileSizeKb = AppConfig.editor.maxEditableFileSizeKb,
                extraExcludeGlobs = search.extraExcludeGlobs,
                maxConcurrentScans = search.maxConcurrentScans,
                regexTimeoutMillisPerFile = search.regexTimeoutMillisPerFile.toLong(),
            )
        }
    }
}

/**
 * Folders the JVM fallback and Quick Open never enter. Ripgrep does not use this list; it
 * follows the workspace's ignore files.
 */
object WorkspaceIgnoredDirectories {
    val NAMES: Set<String> = setOf(
        ".git",
        ".gradle",
        ".idea",
        ".next",
        ".venv",
        "build",
        "dist",
        "node_modules",
        "out",
        "target",
        "venv",
    )

    /** Compares case-insensitively, as Quick Open always has. */
    fun contains(directoryName: String): Boolean = directoryName.lowercase() in NAMES
}
