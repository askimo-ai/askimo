/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage

/**
 * An identifier in a document. [start] and [end] are offsets into the text. [isMemberAccess]
 * is true after `.`, `?.`, `->` or `Type::`, where the symbol belongs to another object.
 */
data class CodeSymbol(
    val name: String,
    val start: Int,
    val end: Int,
    val isMemberAccess: Boolean = false,
)

/**
 * What the editor can tell about a symbol without searching the workspace, for the ⌘/Ctrl-hover
 * hint. [isDeclaration] uses the same line heuristics as the text provider, so it agrees with
 * Go to Definition, which shows usages when the caret is on the declaration.
 * [canGoToDefinition] is false for languages without declaration rules.
 */
data class SymbolHint(
    val symbol: CodeSymbol,
    val isDeclaration: Boolean,
    val canGoToDefinition: Boolean,
)

object CodeSymbols {
    /**
     * The identifier at or just before [offset] (a caret position), or null on whitespace,
     * punctuation, numbers, and keywords. [language] decides which characters are identifier
     * characters; null means letters, digits and `_`.
     */
    fun at(text: CharSequence, offset: Int, language: CodeLanguage?): CodeSymbol? {
        if (text.isEmpty()) return null
        val navigation = language?.navigation
        val isPart: (Char) -> Boolean = { navigation?.isIdentifierChar(it) ?: (it.isLetterOrDigit() || it == '_') }
        val caret = offset.coerceIn(0, text.length)
        val index = when {
            caret < text.length && isPart(text[caret]) -> caret
            caret > 0 && isPart(text[caret - 1]) -> caret - 1
            else -> return null
        }
        var start = index
        while (start > 0 && isPart(text[start - 1])) start--
        var end = index + 1
        while (end < text.length && isPart(text[end])) end++

        val (adjustedStart, adjustedEnd) = adjustLanguageBounds(text, start, end, language)
        val name = text.substring(adjustedStart, adjustedEnd)
        val bare = name.trimStart('$', '@')
        if (bare.isEmpty() || bare[0].isDigit()) return null
        if (navigation?.isReserved(bare) == true) return null
        return CodeSymbol(name, adjustedStart, adjustedEnd, isMemberAccess = text.isMemberAccessBefore(adjustedStart))
    }

    private fun adjustLanguageBounds(
        text: CharSequence,
        initialStart: Int,
        initialEnd: Int,
        language: CodeLanguage?,
    ): Pair<Int, Int> {
        var start = initialStart
        var end = initialEnd
        when (language) {
            CodeLanguage.PHP -> if (start > 0 && text[start - 1] == '$') start--

            CodeLanguage.RUBY -> {
                // `valid?` and `save!` are method names; `a != b` uses `!` as an operator.
                if (end < text.length && (text[end] == '?' || text[end] == '!') && text.getOrNull(end + 1) != '=') end++
                when {
                    start > 1 && text[start - 1] == '@' && text[start - 2] == '@' -> start -= 2
                    start > 0 && (text[start - 1] == '@' || text[start - 1] == '$') -> start--
                }
            }

            CodeLanguage.KOTLIN, CodeLanguage.JAVA, CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT, CodeLanguage.PYTHON,
            CodeLanguage.GO, CodeLanguage.RUST, CodeLanguage.C, CodeLanguage.CPP, CodeLanguage.CSHARP, CodeLanguage.SWIFT,
            CodeLanguage.SHELL, CodeLanguage.SQL, CodeLanguage.JSON, CodeLanguage.XML, CodeLanguage.HTML, CodeLanguage.SVG,
            CodeLanguage.YAML, CodeLanguage.TOML, CodeLanguage.PROPERTIES, CodeLanguage.BATCH, CodeLanguage.SCALA,
            CodeLanguage.GROOVY, CodeLanguage.GRADLE, CodeLanguage.DART, CodeLanguage.VUE, CodeLanguage.SVELTE,
            CodeLanguage.ASTRO, CodeLanguage.CSS, CodeLanguage.MARKDOWN, CodeLanguage.RESTRUCTURED_TEXT,
            CodeLanguage.PLAIN_TEXT, CodeLanguage.OBJECTIVE_C, CodeLanguage.FSHARP, CodeLanguage.VISUAL_BASIC,
            CodeLanguage.RAZOR, CodeLanguage.ERB, null,
            -> Unit
        }
        return start to end
    }

    /**
     * The [SymbolHint] for the symbol at [offset], or null where [at] finds none. It reads only
     * the symbol's line, so it is cheap enough to call on every mouse move.
     */
    fun hintAt(text: CharSequence, offset: Int, language: CodeLanguage?): SymbolHint? {
        val symbol = at(text, offset, language) ?: return null
        val navigable = language?.takeIf { it.isNavigable }
        return SymbolHint(
            symbol = symbol,
            isDeclaration = DeclarationPatterns.isDeclaration(navigable, text, symbol),
            canGoToDefinition = navigable != null,
        )
    }

    private fun CharSequence.isMemberAccessBefore(start: Int): Boolean {
        if (start == 0) return false
        val previous = this[start - 1]
        return when {
            previous == '.' -> getOrNull(start - 2) != '.'
            previous == '>' -> getOrNull(start - 2) == '-'
            previous == ':' && getOrNull(start - 2) == ':' -> getOrNull(start - 3)?.let { it.isLetterOrDigit() || it == '_' || it == '>' } == true
            else -> false
        }
    }
}
