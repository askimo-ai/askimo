/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.language

/**
 * Languages that refer to each other's symbols, such as Kotlin and Java. Find Usages searches the
 * files of a symbol's family unless the user widens it to every file. A family's files are those of
 * the [CodeLanguage] entries that name it.
 */
enum class CodeLanguageFamily {
    JVM,
    WEB,
    C_FAMILY,
    DOTNET,
    PYTHON,
    GO,
    RUST,
    RUBY,
    PHP,
    SWIFT,
    SHELL,
    SQL,
    ;

    val languages: List<CodeLanguage> get() = CodeLanguage.entries.filter { it.family == this }

    /** `.gitignore`-style globs that match the family's files at any depth. */
    val includeGlobs: List<String>
        get() {
            val extensions = languages.flatMap { it.extensions }.toSortedSet()
            return extensions.map { "*.$it" } + languages.flatMap { it.fileNames }.sorted()
        }
}
