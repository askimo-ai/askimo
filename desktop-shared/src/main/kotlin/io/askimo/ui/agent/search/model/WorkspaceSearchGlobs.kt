/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.model

/**
 * Turns the Search panel's "files to include/exclude" text into ripgrep `-g` globs.
 *
 * Ripgrep matches a glob only against the path it names, so a plain `src` would not search the
 * files inside `src`. Include globs are therefore expanded the way VS Code does: `src` also
 * matches everything below any folder named `src`, and `src/main` everything below that folder.
 * Exclude globs need no expansion because ripgrep skips an excluded folder with its contents.
 */
internal object WorkspaceSearchGlobs {
    /** Splits a comma-separated list, ignoring commas inside `{a,b}` alternatives. */
    fun split(text: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var braceDepth = 0
        for (c in text) {
            when {
                c == '{' -> {
                    braceDepth++
                    current.append(c)
                }

                c == '}' -> {
                    if (braceDepth > 0) braceDepth--
                    current.append(c)
                }

                c == ',' && braceDepth == 0 -> {
                    parts += current.toString()
                    current.clear()
                }

                else -> current.append(c)
            }
        }
        parts += current.toString()
        return parts.map(String::trim).filter(String::isNotEmpty)
    }

    fun includeGlobs(text: String): List<String> = split(text).flatMap(::expandInclude).distinct()

    fun excludeGlobs(text: String): List<String> = split(text).mapNotNull(::normalizeExclude).distinct()

    fun appendPreset(text: String, preset: String): String {
        if (preset in split(text)) return text
        val existing = text.trimEnd().trimEnd(',').trimEnd()
        return if (existing.isBlank()) preset else "$existing, $preset"
    }

    internal fun expandInclude(glob: String): List<String> {
        if (glob.startsWith("!")) return listOf(glob)
        val isDirOnly = glob.endsWith("/")
        val base = anchorDotSlash(glob).trimEnd('/')
        if (base.isEmpty()) return emptyList()
        if (base == "**" || base.endsWith("/**")) return listOf(base)
        val descendants = if ('/' in base) "$base/**" else "**/$base/**"
        return if (isDirOnly) listOf(descendants) else listOf(base, descendants)
    }

    private fun normalizeExclude(glob: String): String? = anchorDotSlash(glob).takeUnless { it.isEmpty() || it == "/" }

    /** `./src` is not gitignore syntax; it means `src` at the workspace root, which is `/src`. */
    private fun anchorDotSlash(glob: String): String {
        if (!glob.startsWith("./")) return glob
        var rest = glob
        while (rest.startsWith("./")) rest = rest.removePrefix("./").trimStart('/')
        return "/$rest"
    }
}
