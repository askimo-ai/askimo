/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import io.askimo.core.search.workspace.DefaultWorkspaceSearcher
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchMode
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchOffsets
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.core.search.workspace.WorkspaceSearcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Code navigation by text search, for every language and with no setup. Usages are whole-word
 * matches of the symbol's name, and definitions are the matches that [DeclarationPatterns]
 * recognize, so both can include unrelated symbols that share the name.
 */
class TextCodeNavigationProvider(
    private val searcher: WorkspaceSearcher = DefaultWorkspaceSearcher.shared,
) : CodeNavigationProvider {
    override val id: String = ID
    override val priority: Int = 0
    override val isExact: Boolean = false

    override fun supports(language: CodeLanguage?, root: Path): Boolean = true

    override fun findUsages(request: NavigationRequest, scope: UsageScope): Flow<UsageEvent> = flow {
        emit(UsageEvent.Started(id, isExact))
        val lines = LineSource(request)
        var count = 0
        searcher.search(searchRequest(request, scope), searchBuffers(request)).collect { event ->
            when (event) {
                is WorkspaceSearchEvent.FileMatches -> {
                    val file = event.file.toAbsolutePath().normalize()
                    val locations = locations(request, file, event.matches, lines)
                    if (locations.isNotEmpty()) {
                        count += locations.size
                        emit(UsageEvent.FileUsages(file, locations, event.isFromOpenBuffer))
                    }
                }

                is WorkspaceSearchEvent.Completed -> emit(UsageEvent.Completed(count, event.isTruncated, event.warnings))

                is WorkspaceSearchEvent.Failed -> emit(UsageEvent.Failed(event.message, event.cause))

                is WorkspaceSearchEvent.Started, is WorkspaceSearchEvent.Progress -> Unit
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun findDefinitions(request: NavigationRequest): DefinitionResult {
        if (request.language == null) return DefinitionResult.None
        val declarations = mutableListOf<CodeLocation>()
        var failure: UsageEvent.Failed? = null
        findUsages(request, UsageScope.FAMILY).collect { event ->
            when (event) {
                is UsageEvent.FileUsages -> event.locations.filterTo(declarations) { it.kind == CodeLocationKind.DECLARATION }
                is UsageEvent.Failed -> failure = event
                is UsageEvent.Started, is UsageEvent.Completed, is UsageEvent.Unavailable -> Unit
            }
        }
        failure?.let { return DefinitionResult.Failed(it.message, it.cause) }
        if (declarations.isEmpty()) return DefinitionResult.None
        // An unqualified name usually refers to a declaration in the same file when there is one.
        val candidates = if (request.symbol.isMemberAccess) {
            declarations
        } else {
            declarations.filter { it.file == request.file }.ifEmpty { declarations }
        }
        return DefinitionResult.Found(id, isExact, rankDefinitions(request, candidates))
    }

    private fun searchRequest(request: NavigationRequest, scope: UsageScope): WorkspaceSearchRequest {
        val name = request.symbol.name
        return WorkspaceSearchRequest(
            root = request.root,
            query = name,
            mode = SearchMode.LITERAL,
            isCaseSensitive = request.language?.navigation?.isCaseInsensitive != true,
            // Word boundaries only work for names made of word characters; others are checked afterwards.
            isWholeWord = name.all { it.isLetterOrDigit() || it == '_' },
            includeGlobs = if (scope == UsageScope.FAMILY) request.language?.family?.includeGlobs.orEmpty() else emptyList(),
        )
    }

    private fun searchBuffers(request: NavigationRequest): List<OpenBufferSnapshot> = request.openBuffers.filterNot { it.path.toAbsolutePath().normalize() == request.file } +
        OpenBufferSnapshot(request.file, request.text)

    private fun locations(
        request: NavigationRequest,
        file: Path,
        matches: List<SearchMatch>,
        lines: LineSource,
    ): List<CodeLocation> {
        // A family member without navigation support (such as Scala for Kotlin) uses the request's rules.
        val language = CodeLanguage.fromPath(file)?.takeIf { it.isNavigable } ?: request.language
        return matches.mapNotNull { match -> location(request, language, file, match, lines) }
    }

    private fun location(
        request: NavigationRequest,
        language: CodeLanguage?,
        file: Path,
        match: SearchMatch,
        lines: LineSource,
    ): CodeLocation? {
        val (before, after) = lines.split(file, match) ?: return null
        if (!isWholeSymbol(language, request.symbol.name, before, after)) return null
        val kind = if (DeclarationPatterns.isDeclaration(language, match.matchedText, before, after)) {
            CodeLocationKind.DECLARATION
        } else {
            CodeLocationKind.USAGE
        }
        return CodeLocation(file, match, kind)
    }

    /** Reads the text around matches whose preview doesn't hold the whole line. */
    private class LineSource(private val request: NavigationRequest) {
        private val files = HashMap<Path, List<String>?>()

        fun split(file: Path, match: SearchMatch): Pair<String, String>? {
            val preview = match.preview
            if (!preview.isCutAtStart && !preview.isCutAtEnd) {
                return preview.text.substring(0, preview.matchStart) to preview.text.substring(preview.matchEnd)
            }
            val line = lines(file)?.getOrNull(match.line - 1) ?: return null
            if (match.endColumn > line.length) return null
            return line.substring(0, match.startColumn) to line.substring(match.endColumn).removeSuffix("\r")
        }

        private fun lines(file: Path): List<String>? = files.getOrPut(file) {
            val text = when (file) {
                request.file -> request.text

                else -> request.openBuffers.firstOrNull { it.path.toAbsolutePath().normalize() == file }?.text
                    ?: runCatching { String(Files.readAllBytes(file), StandardCharsets.UTF_8) }.getOrNull()
            }
            text?.run { substring(WorkspaceSearchOffsets.leadingBomLength(text)).split('\n') }
        }
    }

    companion object {
        const val ID = "text"

        private val PHP_PROPERTY = Regex("""\b(?:public|private|protected|var|static|readonly)\b[^=;(]*\$$""")

        /**
         * False when the text next to a match continues the identifier, such as `$foo` for
         * `foo` in JavaScript or `foo?` for `foo` in Ruby.
         */
        internal fun isWholeSymbol(language: CodeLanguage?, symbol: String, before: String, after: String): Boolean {
            val previous = before.lastOrNull()
            val next = after.firstOrNull()
            val navigation = language?.navigation
            val isPart: (Char) -> Boolean = { navigation?.isIdentifierChar(it) ?: (it.isLetterOrDigit() || it == '_') }
            if (previous != null && isPart(previous)) return false
            if (next != null && isPart(next)) return false
            return when (language) {
                CodeLanguage.RUBY -> {
                    val hasSigil = previous == '@' || (previous == '$' && !symbol.startsWith('$'))
                    val hasSuffix = next != null && next in "?!" && after.getOrNull(1) != '=' && symbol.last() !in "?!"
                    !hasSigil && !hasSuffix
                }

                // `$foo` is a variable and `foo` a function, except in property declarations.
                CodeLanguage.PHP -> previous != '$' || symbol.startsWith('$') || PHP_PROPERTY.containsMatchIn(before)

                CodeLanguage.KOTLIN, CodeLanguage.JAVA, CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT, CodeLanguage.PYTHON,
                CodeLanguage.GO, CodeLanguage.RUST, CodeLanguage.C, CodeLanguage.CPP, CodeLanguage.CSHARP, CodeLanguage.SWIFT,
                CodeLanguage.SHELL, CodeLanguage.SQL, CodeLanguage.JSON, CodeLanguage.XML, CodeLanguage.HTML, CodeLanguage.SVG,
                CodeLanguage.YAML, CodeLanguage.TOML, CodeLanguage.PROPERTIES, CodeLanguage.BATCH, CodeLanguage.SCALA,
                CodeLanguage.GROOVY, CodeLanguage.GRADLE, CodeLanguage.DART, CodeLanguage.VUE, CodeLanguage.SVELTE,
                CodeLanguage.ASTRO, CodeLanguage.CSS, CodeLanguage.MARKDOWN, CodeLanguage.RESTRUCTURED_TEXT,
                CodeLanguage.PLAIN_TEXT, CodeLanguage.OBJECTIVE_C, CodeLanguage.FSHARP, CodeLanguage.VISUAL_BASIC,
                CodeLanguage.RAZOR, CodeLanguage.ERB, null,
                -> true
            }
        }

        /**
         * Same-file candidates first, from the nearest line above the caret, then the lines below;
         * then the caret file's folder; then other files by path.
         */
        internal fun rankDefinitions(request: NavigationRequest, locations: List<CodeLocation>): List<CodeLocation> {
            val folder = request.file.parent
            return locations.sortedWith(
                compareBy<CodeLocation> { location ->
                    when {
                        location.file == request.file && location.match.line <= request.line -> 0
                        location.file == request.file -> 1
                        location.file.parent == folder -> 2
                        else -> 3
                    }
                }.thenBy { if (it.file == request.file && it.match.line <= request.line) request.line - it.match.line else 0 }
                    .thenBy { it.file.toString() }
                    .thenBy { it.match.line }
                    .thenBy { it.match.startColumn },
            )
        }
    }
}
