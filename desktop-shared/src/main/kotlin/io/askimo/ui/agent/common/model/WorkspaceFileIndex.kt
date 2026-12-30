/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import io.askimo.core.search.workspace.WorkspaceIgnoredDirectories
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal fun indexWorkspaceFiles(workDir: File): List<File> {
    val root = workDir.toPath().toAbsolutePath().normalize()
    val indexedFiles = mutableListOf<File>()
    Files.walkFileTree(
        root,
        object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val directoryName = dir.fileName?.toString()
                return if (dir != root && directoryName != null && WorkspaceIgnoredDirectories.contains(directoryName)) {
                    FileVisitResult.SKIP_SUBTREE
                } else {
                    FileVisitResult.CONTINUE
                }
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) indexedFiles += file.toFile()
                return FileVisitResult.CONTINUE
            }
        },
    )
    return indexedFiles.sortedBy { root.relativize(it.toPath().toAbsolutePath().normalize()).toString().normalizeSeparators() }
}

internal data class QuickOpenFileResult(
    val file: File,
    val relativePath: String,
    val score: Int,
)

internal fun rankWorkspaceFiles(
    workDir: File,
    files: List<File>,
    query: String,
    recentPaths: List<String>,
): List<QuickOpenFileResult> {
    val root = workDir.toPath().toAbsolutePath().normalize()
    val recentOrder = recentPaths.mapIndexed { index, path -> File(path).absoluteFile.normalize().path to index }.toMap()
    val normalizedQuery = query.trim()

    return files.mapNotNull { file ->
        val normalizedFile = file.absoluteFile.normalize()
        val relativePath = root.relativize(normalizedFile.toPath()).toString().normalizeSeparators()
        val score = if (normalizedQuery.isEmpty()) {
            0
        } else {
            val nameScore = fuzzyMatchScore(file.name, normalizedQuery)
            val pathScore = fuzzyMatchScore(relativePath, normalizedQuery)
            when {
                nameScore != null -> nameScore + 1_000
                pathScore != null -> pathScore
                else -> null
            }
        }
        score?.let { QuickOpenFileResult(normalizedFile, relativePath, it) }
    }.sortedWith(
        compareByDescending<QuickOpenFileResult> { it.score }
            .thenBy { recentOrder[it.file.path] ?: Int.MAX_VALUE }
            .thenBy { it.relativePath.lowercase() },
    )
}

internal fun fuzzyMatchScore(candidate: String, query: String): Int? {
    val normalizedQuery = query.lowercase().filterNot(Char::isWhitespace)
    if (normalizedQuery.isEmpty()) return 0

    val normalizedCandidate = candidate.lowercase()
    var searchFrom = 0
    var previousMatch = -2
    var score = 0
    normalizedQuery.forEach { character ->
        val match = normalizedCandidate.indexOf(character, searchFrom)
        if (match < 0) return null
        score += 10
        if (match == 0 || !normalizedCandidate[match - 1].isLetterOrDigit()) score += 8
        if (match == previousMatch + 1) score += 6
        score -= match - searchFrom
        searchFrom = match + 1
        previousMatch = match
    }
    return score
}

private fun String.normalizeSeparators(): String = replace(File.separatorChar, '/')
