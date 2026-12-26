/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import io.askimo.core.logging.logger
import io.askimo.core.util.IgnorePattern
import io.askimo.core.util.IgnorePatterns
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

internal enum class GlobDecision { INCLUDE, EXCLUDE, NONE }

/**
 * Include and exclude globs with ripgrep's `-g` rules: globs use `.gitignore` syntax relative to
 * the workspace root, the last matching glob wins, a match overrides ignore files, and when any
 * include glob exists a file that matches none is skipped. Directories are never skipped for not
 * matching an include glob. `.git` is always excluded.
 */
internal class WorkspaceGlobs(
    root: Path,
    includeGlobs: List<String>,
    excludeGlobs: List<String>,
) {
    private class Rule(val pattern: IgnorePattern, val isInclusion: Boolean)

    private val rules: List<Rule>

    /** True when at least one include glob exists, so unmatched files are skipped. */
    val hasIncludes: Boolean

    init {
        val includes = normalize(includeGlobs)
        val excludes = normalize(excludeGlobs).map { "!" + it.removePrefix("!") }
        rules = (includes + excludes + GIT_EXCLUDE).flatMap(::expandBraces).map { glob ->
            val pattern = IgnorePatterns.parse(glob, root, literalNamesAtAnyDepth = true, matchDescendants = false)
            Rule(pattern, isInclusion = !pattern.isNegation)
        }
        hasIncludes = rules.any { it.isInclusion }
    }

    /** [relativePath] is `/`-separated and relative to the workspace root. */
    fun decide(relativePath: String, isDirectory: Boolean): GlobDecision {
        for (index in rules.indices.reversed()) {
            val rule = rules[index]
            if (rule.pattern.isDirectoryOnly && !isDirectory) continue
            if (rule.pattern.regex.matches(relativePath)) return if (rule.isInclusion) GlobDecision.INCLUDE else GlobDecision.EXCLUDE
        }
        return GlobDecision.NONE
    }

    companion object {
        /** The glob ripgrep receives last to keep `.git` out while `--hidden` is on. */
        const val GIT_EXCLUDE = "!.git"

        private const val MAX_BRACE_EXPANSIONS = 256

        /** Trims globs and drops blank ones; ripgrep receives the same list. */
        fun normalize(globs: List<String>): List<String> = globs.map(String::trim).filter(String::isNotEmpty)

        /**
         * Expands `{a,b}` alternatives (nested allowed), which ripgrep's globs support and
         * `.gitignore` syntax does not. Braces escaped with `\` and braces without a top-level
         * comma are kept as typed.
         */
        fun expandBraces(glob: String): List<String> {
            val results = mutableListOf<String>()
            fun expand(value: String) {
                if (results.size >= MAX_BRACE_EXPANSIONS) return
                val open = findBraceGroup(value)
                if (open == null) {
                    results += value
                    return
                }
                val (start, end, alternatives) = open
                alternatives.forEach { expand(value.substring(0, start) + it + value.substring(end + 1)) }
            }
            expand(glob)
            return results
        }

        private data class BraceGroup(val start: Int, val end: Int, val alternatives: List<String>)

        private fun findBraceGroup(value: String): BraceGroup? {
            var index = 0
            while (index < value.length) {
                when (value[index]) {
                    '\\' -> index += 2

                    '[' -> index = skipClass(value, index)

                    '{' -> {
                        val group = parseGroup(value, index)
                        if (group != null) return group
                        index++
                    }

                    else -> index++
                }
            }
            return null
        }

        private fun parseGroup(value: String, start: Int): BraceGroup? {
            var depth = 0
            var partStart = start + 1
            val parts = mutableListOf<String>()
            var index = start
            while (index < value.length) {
                when (value[index]) {
                    '\\' -> index++

                    '[' -> index = skipClass(value, index) - 1

                    '{' -> depth++

                    '}' -> {
                        depth--
                        if (depth == 0) {
                            parts += value.substring(partStart, index)
                            return if (parts.size > 1) BraceGroup(start, index, parts) else null
                        }
                    }

                    ',' -> if (depth == 1) {
                        parts += value.substring(partStart, index)
                        partStart = index + 1
                    }
                }
                index++
            }
            return null
        }

        /** Returns the index after a `[...]` class starting at [start], or `start + 1` if unclosed. */
        private fun skipClass(value: String, start: Int): Int {
            var index = start + 1
            if (index < value.length && (value[index] == '!' || value[index] == '^')) index++
            if (index < value.length && value[index] == ']') index++
            while (index < value.length && value[index] != ']') index++
            return if (index < value.length) index + 1 else start + 1
        }
    }
}

/** The `.gitignore` and `.ignore` rules of one directory, in that order, so `.ignore` wins. */
internal class IgnoreLayer(val dir: Path, val rules: List<IgnorePattern>)

internal object WorkspaceIgnoreRules {
    private val log = logger<WorkspaceIgnoreRules>()

    val FILE_NAMES = listOf(".gitignore", ".ignore")

    /** Reads [dir]'s ignore files; null when it has none. Unreadable files are skipped. */
    fun load(dir: Path): IgnoreLayer? {
        val rules = FILE_NAMES.flatMap { name ->
            val file = dir.resolve(name)
            if (!Files.isRegularFile(file)) {
                emptyList()
            } else {
                try {
                    IgnorePatterns.parseFile(file, dir, literalNamesAtAnyDepth = true)
                } catch (e: IOException) {
                    log.debug("Skipping unreadable ignore file {}: {}", file, e.message)
                    emptyList()
                }
            }
        }
        return if (rules.isEmpty()) null else IgnoreLayer(dir, rules)
    }

    /** Applies [layers] (outermost first); the last matching rule wins and `!` re-includes. */
    fun isIgnored(layers: List<IgnoreLayer>, path: Path, isDirectory: Boolean): Boolean {
        var isPathIgnored = false
        for (layer in layers) {
            if (!path.startsWith(layer.dir) || path == layer.dir) continue
            val relative = layer.dir.relativize(path).invariantSeparatorsPathString
            for (rule in layer.rules) {
                if (rule.isDirectoryOnly && !isDirectory) continue
                if (rule.regex.matches(relative)) isPathIgnored = !rule.isNegation
            }
        }
        return isPathIgnored
    }
}

/**
 * Decides which paths the JVM fallback and the open-buffer overlay search, following ripgrep's
 * order: globs first, then (fallback only) the built-in ignored folders, then ignore files.
 * [root] and [start] must be absolute and normalized; [start] is the folder scope or [root].
 */
internal class WorkspacePathFilter(
    val root: Path,
    val start: Path,
    val globs: WorkspaceGlobs,
    private val shouldApplyBuiltInIgnoredDirectories: Boolean,
) {
    private val layerCache = HashMap<Path, IgnoreLayer?>()

    fun relativePath(path: Path): String = root.relativize(path).invariantSeparatorsPathString

    /** Whether to skip [path]; [layers] are the ignore layers of its ancestors. */
    fun isExcluded(path: Path, isDirectory: Boolean, layers: List<IgnoreLayer>): Boolean {
        when (globs.decide(relativePath(path), isDirectory)) {
            GlobDecision.INCLUDE -> return false
            GlobDecision.EXCLUDE -> return true
            GlobDecision.NONE -> if (!isDirectory && globs.hasIncludes) return true
        }
        if (isDirectory && shouldApplyBuiltInIgnoredDirectories) {
            val name = path.fileName?.toString()
            if (name != null && WorkspaceIgnoredDirectories.contains(name)) return true
        }
        return WorkspaceIgnoreRules.isIgnored(layers, path, isDirectory)
    }

    /** Layers for the folders from [root] down to the parent of [start], which the walk does not visit. */
    fun layersAboveStart(): List<IgnoreLayer> {
        val parent = start.parent
        if (start == root || parent == null) return emptyList()
        val layers = mutableListOf<IgnoreLayer>()
        var dir = root
        cachedLayer(dir)?.let(layers::add)
        for (part in root.relativize(parent)) {
            if (part.toString().isEmpty()) continue
            dir = dir.resolve(part)
            cachedLayer(dir)?.let(layers::add)
        }
        return layers
    }

    /**
     * Whether an open file would be searched: it must be inside [start], and neither it nor any
     * folder between [start] and it may be excluded. Ignore files are read from [root] down.
     */
    fun admitsFile(file: Path): Boolean {
        if (!file.startsWith(start) || file == start) return false
        val layers = layersAboveStart().toMutableList()
        cachedLayer(start)?.let(layers::add)
        var dir = start
        for (part in start.relativize(file.parent)) {
            if (part.toString().isEmpty()) continue
            dir = dir.resolve(part)
            if (isExcluded(dir, isDirectory = true, layers)) return false
            cachedLayer(dir)?.let(layers::add)
        }
        return !isExcluded(file, isDirectory = false, layers)
    }

    private fun cachedLayer(dir: Path): IgnoreLayer? = layerCache.getOrPut(dir) { WorkspaceIgnoreRules.load(dir) }
}
