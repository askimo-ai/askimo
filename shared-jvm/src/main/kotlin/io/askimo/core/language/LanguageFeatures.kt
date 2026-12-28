/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.language

/**
 * How a language writes comments. Keyword highlighting and folding read it to skip comment text.
 * [blockStart] and [blockEnd] are both set or both null. [areNestedBlocksSupported] is true when a block
 * comment can contain another one, as in Kotlin and Rust.
 */
data class CommentSyntax(
    val line: String? = null,
    val blockStart: String? = null,
    val blockEnd: String? = null,
    val areNestedBlocksSupported: Boolean = false,
) {
    init {
        val hasBlockStart = blockStart != null
        require(hasBlockStart == (blockEnd != null)) { "Block comments need both a start and an end" }
    }

    companion object {
        /** `//` and `/* */`. */
        val C_STYLE = CommentSyntax("//", "/*", "*/")

        /** `//` and `/* */`, where block comments nest. */
        val C_STYLE_NESTED = C_STYLE.copy(areNestedBlocksSupported = true)

        /** `#` only. */
        val HASH = CommentSyntax("#")

        /** `--` and `/* */`. */
        val SQL = CommentSyntax("--", "/*", "*/")
    }
}

/** How the code highlighter colors a language. */
sealed interface Highlighting {
    /** Keywords, strings, numbers, annotations and function calls, with [CodeLanguage.comments]. */
    data class Keywords(val words: Set<String>) : Highlighting

    data object Json : Highlighting

    /** XML-like tags, attributes and comments. */
    data object Markup : Highlighting

    data object Yaml : Highlighting

    data object Properties : Highlighting

    data object Batch : Highlighting
}

/** Kinds of fold regions the editor offers. */
enum class FoldStyle {
    /** `{ }` and `[ ]` blocks that span lines. */
    BRACKETS,

    /** Blocks opened by a header line and continued by deeper indentation, as in Python and YAML. */
    INDENTATION,
}

/** How Format Document handles a language. */
enum class Formatting {
    /** Pretty-prints, keeping comments and trailing commas. */
    JSON,

    /**
     * Re-indents lines from bracket nesting; only leading whitespace changes. Needs `//` and `/* */`
     * [CodeLanguage.comments].
     */
    BRACE_INDENT,
}

/**
 * What code navigation needs to know about a language. [reservedWords] are never symbols to navigate
 * to; they are deliberately fewer than the highlighted keywords, so names such as Kotlin's `data`
 * or `open` stay navigable.
 */
data class NavigationSpec(
    val reservedWords: Set<String>,
    /** True when symbols that differ only by case are the same symbol, as in SQL. */
    val isCaseInsensitive: Boolean = false,
    /** True when `$` is an ordinary identifier character, as in JavaScript. */
    val areDollarInIdentifiersAllowed: Boolean = false,
) {
    /** True when [c] can be part of an identifier. */
    fun isIdentifierChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || (c == '$' && areDollarInIdentifiersAllowed)

    /** True when [word] is reserved, so it is not a symbol to navigate to. */
    fun isReserved(word: String): Boolean = if (isCaseInsensitive) word.lowercase() in reservedWords else word in reservedWords
}
