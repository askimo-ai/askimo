/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.filter

import io.askimo.core.config.AppConfig
import java.nio.file.Path

/**
 * Filter based on project type-specific exclude patterns.
 * Falls back to common excludes if no specific project type detected.
 */
class ProjectTypeFilter : IndexingFilter {
    override val name = "projecttype"
    override val priority = 50 // Medium priority - project conventions

    override fun shouldExclude(path: Path, isDirectory: Boolean, context: FilterContext): Boolean {
        val relativePath = context.relativePath.replace('\\', '/')

        // Check project-specific excludes
        for (projectType in context.projectTypes) {
            if (matchesPattern(relativePath, context.fileName, projectType.excludePaths, isDirectory)) {
                return true
            }
        }

        return matchesPattern(relativePath, context.fileName, AppConfig.indexing.commonExcludes, isDirectory)
    }

    private fun matchesPattern(
        relativePath: String,
        fileName: String,
        patterns: Set<String>,
        isDirectory: Boolean,
    ): Boolean = patterns.any { pattern ->
        when {
            pattern.endsWith("/") -> isDirectory && matchesDirectory(relativePath, pattern.removeSuffix("/"))

            pattern.contains("*") -> {
                val regex = pattern.replace("*", ".*").toRegex()
                regex.matches(relativePath) || regex.matches(fileName)
            }

            else -> relativePath.contains("/$pattern/") ||
                relativePath.startsWith("$pattern/") ||
                relativePath == pattern ||
                fileName == pattern
        }
    }

    private fun matchesDirectory(relativePath: String, directory: String): Boolean = relativePath.contains("/$directory/") ||
        relativePath.startsWith("$directory/") ||
        relativePath == directory ||
        relativePath.endsWith("/$directory")
}
