/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.filter

import io.askimo.core.logging.logger
import io.askimo.core.util.IgnorePattern
import io.askimo.core.util.IgnorePatterns
import io.askimo.core.util.ProcessBuilderExt
import java.nio.file.Files
import java.nio.file.Path
import kotlin.streams.asSequence

/**
 * Parses and applies .gitignore patterns for file filtering.
 */
class GitignoreParser(private val rootPath: Path) {
    private val log = logger<GitignoreParser>()
    private val patterns = mutableListOf<IgnorePattern>()

    init {
        loadGlobalGitignore()
        loadGitignoreFiles(rootPath)
    }

    /**
     * Load global gitignore patterns from standard locations:
     * 1. Git config core.excludesfile
     * 2. ~/.config/git/ignore (XDG standard)
     * 3. ~/.gitignore_global (common convention)
     */
    private fun loadGlobalGitignore() {
        val globalGitignorePaths = mutableListOf<Path>()

        // Try to get from git config
        try {
            val process = ProcessBuilderExt("git", "config", "--global", "core.excludesfile")
                .redirectErrorStream(true)
                .start()

            val configPath = process.inputStream.bufferedReader().readText().trim()
            if (configPath.isNotEmpty()) {
                val expandedPath = if (configPath.startsWith("~/")) {
                    Path.of(System.getProperty("user.home"), configPath.substring(2))
                } else {
                    Path.of(configPath)
                }
                if (Files.exists(expandedPath)) {
                    globalGitignorePaths.add(expandedPath)
                }
            }
        } catch (e: Exception) {
            log.debug("Could not read git config for global excludesfile: ${e.message ?: e.javaClass.simpleName}")
        }

        // Add standard locations if they exist
        val userHome = System.getProperty("user.home")
        listOf(
            Path.of(userHome, ".config", "git", "ignore"),
            Path.of(userHome, ".gitignore_global"),
            Path.of(userHome, ".gitignore"),
        ).forEach { path ->
            if (Files.exists(path) && !globalGitignorePaths.contains(path)) {
                globalGitignorePaths.add(path)
            }
        }

        // Load patterns from all found global gitignore files
        globalGitignorePaths.forEach { gitignoreFile ->
            try {
                // Global gitignore patterns apply from the root
                patterns.addAll(IgnorePatterns.parseFile(gitignoreFile, rootPath))
                log.debug("Loaded global .gitignore: $gitignoreFile")
            } catch (e: Exception) {
                log.warn("Failed to load global .gitignore: $gitignoreFile", e)
            }
        }
    }

    private fun loadGitignoreFiles(path: Path) {
        try {
            Files.walk(path)
                .asSequence()
                .filter { it.fileName.toString() == ".gitignore" }
                .forEach { gitignoreFile ->
                    try {
                        patterns.addAll(IgnorePatterns.parseFile(gitignoreFile, gitignoreFile.parent))
                        log.debug("Loaded .gitignore: $gitignoreFile (${patterns.size} patterns)")
                    } catch (e: Exception) {
                        log.warn("Failed to load .gitignore: $gitignoreFile", e)
                    }
                }
        } catch (e: Exception) {
            log.warn("Failed to walk directory tree for .gitignore files", e)
        }
    }

    /**
     * Check if a path should be ignored according to .gitignore rules.
     */
    fun shouldIgnore(path: Path, isDirectory: Boolean): Boolean {
        val absoluteRelativePath = try {
            rootPath.relativize(path).toString().replace('\\', '/')
        } catch (_: Exception) {
            return false
        }

        var isIgnored = false
        var matchedPattern: IgnorePattern? = null
        var hasDirOnlyMatch = false

        // Apply patterns in order (later patterns override earlier ones)
        for (pattern in patterns) {
            // Get the directory where this .gitignore is located (relative to root)
            val patternDir = try {
                rootPath.relativize(pattern.baseDir).toString().replace('\\', '/')
            } catch (_: Exception) {
                ""
            }

            // Skip if this .gitignore doesn't apply to the path
            // (path must be within or under the .gitignore's directory)
            if (patternDir.isNotEmpty() && !absoluteRelativePath.startsWith("$patternDir/") && absoluteRelativePath != patternDir) {
                continue
            }

            // Make path relative to the .gitignore file's directory
            val pathRelativeToGitignore = if (patternDir.isEmpty()) {
                absoluteRelativePath
            } else {
                absoluteRelativePath.removePrefix("$patternDir/")
            }

            // Check if pattern matches the path relative to .gitignore location
            val isMatch = pattern.regex.matches(pathRelativeToGitignore)

            if (isMatch) {
                // Directory-only patterns only match directories
                if (pattern.isDirectoryOnly && !isDirectory) {
                    // The match may come from an ancestor directory; checked via hasIgnoredAncestor below
                    hasDirOnlyMatch = true
                    continue
                }

                isIgnored = if (pattern.isNegation) {
                    false // Negation pattern un-ignores the file
                } else {
                    true // Normal pattern ignores the file
                }
                matchedPattern = pattern
            }
        }

        // Per gitignore spec, a file inside an ignored directory is ignored, and a
        // negated pattern cannot re-include it.
        if (!isIgnored && (matchedPattern?.isNegation == true || hasDirOnlyMatch) && hasIgnoredAncestor(path)) {
            isIgnored = true
            log.trace("Path $absoluteRelativePath ignored because a parent directory is ignored")
        }

        if (isIgnored && matchedPattern != null) {
            log.trace("Path excluded by gitignore filter: $absoluteRelativePath (pattern: '${matchedPattern.pattern}', regex: '${matchedPattern.regex.pattern}')")
        }

        return isIgnored
    }

    /**
     * Check whether any ancestor directory of [path] (excluding the path
     * itself and the root) is ignored. Used to prevent negation patterns from
     * re-including files whose parent directory is already excluded.
     */
    private fun hasIgnoredAncestor(path: Path): Boolean {
        var current = path.parent
        while (current != null) {
            val relative = try {
                rootPath.relativize(current).toString()
            } catch (_: Exception) {
                null
            }
            if (relative.isNullOrEmpty()) break // Reached (or escaped) the root

            if (shouldIgnore(current, isDirectory = true)) return true
            current = current.parent
        }
        return false
    }

    fun hasPatterns(): Boolean = patterns.isNotEmpty()
}

/**
 * Filter based on .gitignore patterns.
 * Automatically discovers and applies .gitignore rules from Git repositories.
 * Detects Git repository for each path dynamically - supports multiple unrelated paths.
 */
class GitignoreFilter : IndexingFilter {
    override val name = "gitignore"
    override val priority = 10 // High priority - respect user's ignore rules first

    private val log = logger<GitignoreFilter>()

    // Cache of git root -> parser to avoid re-parsing .gitignore files
    private val parserCache = mutableMapOf<Path, GitignoreParser?>()

    /**
     * Find the Git repository root for a given path by walking up the directory tree
     */
    private fun findGitRoot(path: Path): Path? = generateSequence(path.toAbsolutePath()) { it.parent }
        .firstOrNull { candidate ->
            val gitDir = candidate.resolve(".git")
            Files.exists(gitDir) && Files.isDirectory(gitDir)
        }

    /**
     * Get or create a GitignoreParser for the given Git repository root
     */
    private fun getParserForGitRoot(gitRoot: Path): GitignoreParser? = parserCache.getOrPut(gitRoot) {
        try {
            GitignoreParser(gitRoot).takeIf { it.hasPatterns() }
        } catch (e: Exception) {
            log.warn("Failed to parse .gitignore for $gitRoot: ${e.message ?: e.javaClass.simpleName}")
            null
        }
    }

    override fun shouldExclude(path: Path, isDirectory: Boolean, context: FilterContext): Boolean {
        // Try to find Git repository root for this path
        val gitRoot = findGitRoot(if (isDirectory) path else path.parent ?: path)
            ?: return false // Not in a Git repository, don't exclude

        // Get parser for this Git repository
        val parser = getParserForGitRoot(gitRoot)
            ?: return false // No .gitignore patterns found

        // Check if path should be ignored
        return parser.shouldIgnore(path, isDirectory)
    }
}
