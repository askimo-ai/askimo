/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.SearchMatch
import kotlinx.coroutines.flow.Flow
import java.nio.file.Path

/**
 * A navigation action on [symbol] in [file]. [text] is the document as the editor shows it,
 * which may differ from the file on disk. [line] is 1-based and [column] is a 0-based UTF-16
 * offset within the line, both at the caret [offset]. [language] is null unless the file's language
 * supports navigation.
 */
data class NavigationRequest(
    val root: Path,
    val file: Path,
    val text: String,
    val offset: Int,
    val line: Int,
    val column: Int,
    val symbol: CodeSymbol,
    val language: CodeLanguage?,
    val openBuffers: List<OpenBufferSnapshot> = emptyList(),
)

enum class CodeLocationKind { DECLARATION, USAGE }

/** A place [match]es the symbol in [file], with the line and preview Find in Files uses. */
data class CodeLocation(
    val file: Path,
    val match: SearchMatch,
    val kind: CodeLocationKind,
) {
    /** True when this is the symbol the caret of [request] is on. */
    fun isAt(request: NavigationRequest): Boolean = file == request.file &&
        match.line == request.line &&
        match.startColumn == request.column - (request.offset - request.symbol.start)
}

/** Which files Find Usages searches. */
enum class UsageScope {
    /** Files in the symbol's language family; every file when the language is unknown. */
    FAMILY,
    ALL,
}

/** Streamed results of one Find Usages. */
sealed interface UsageEvent {
    /** [isExact] is false when results are text matches rather than resolved references. */
    data class Started(val providerId: String, val isExact: Boolean) : UsageEvent

    /** The usages of one file, in line order. */
    data class FileUsages(val file: Path, val locations: List<CodeLocation>, val isFromOpenBuffer: Boolean = false) : UsageEvent

    data class Completed(val count: Int, val isTruncated: Boolean, val warnings: List<String> = emptyList()) : UsageEvent

    /** The provider can't answer now (for example, its language server is starting); the next provider is tried. */
    data class Unavailable(val reason: String) : UsageEvent

    data class Failed(val message: String, val cause: Throwable? = null) : UsageEvent
}

sealed interface DefinitionResult {
    /** Candidates, best first. */
    data class Found(val providerId: String, val isExact: Boolean, val locations: List<CodeLocation>) : DefinitionResult

    data object None : DefinitionResult

    /** The provider can't answer now; the next provider is tried. */
    data class Unavailable(val reason: String) : DefinitionResult

    data class Failed(val message: String, val cause: Throwable? = null) : DefinitionResult
}

/**
 * A source of Go to Definition and Find Usages results, such as text search or a language
 * server. [CodeNavigationService] asks the supporting providers in descending [priority].
 *
 * A provider that can't answer a request returns [DefinitionResult.Unavailable] or emits
 * [UsageEvent.Unavailable] as its first event, so a lower-priority provider answers instead.
 */
interface CodeNavigationProvider {
    val id: String

    val priority: Int

    /** True when results are resolved references; false for text matches. */
    val isExact: Boolean

    /** True when this provider handles [language] files in the workspace at [root]. */
    fun supports(language: CodeLanguage?, root: Path): Boolean

    fun findUsages(request: NavigationRequest, scope: UsageScope): Flow<UsageEvent>

    suspend fun findDefinitions(request: NavigationRequest): DefinitionResult
}
