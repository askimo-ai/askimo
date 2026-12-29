/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import io.askimo.core.debug.DebugSourceResolver
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name

/**
 * Finds a frame's source file by its path under a source root (`com/acme/Foo.java`) among the JVM source files of the
 * workspace at [root]. When no file is at that path, a file of that name whose `package` declaration matches the
 * path's folders is taken instead, since neither Java nor Kotlin requires a file's folders to follow its package.
 * The files are listed the first time something is looked up, and not again, so a file added during a session isn't
 * found. Symbolic links aren't followed, and folders that hold generated or downloaded files (`.git`, `node_modules`,
 * and `build`, `target` or `out` outside a `src` folder) are skipped.
 */
class JdiSourceResolver(private val root: Path) : DebugSourceResolver {
    private val filesByName: Map<String, List<Path>> by lazy { listSourceFiles() }
    private val resolved = ConcurrentHashMap<String, Optional<Path>>()

    override fun resolve(sourcePath: String): Path? = resolved.computeIfAbsent(sourcePath) { Optional.ofNullable(find(it)) }.orElse(null)

    private fun find(sourcePath: String): Path? {
        val named = filesByName[sourcePath.substringAfterLast('/')].orEmpty()
        val atPath = named.filter { file ->
            val path = file.invariantSeparatorsPathString
            path == sourcePath || path.endsWith("/$sourcePath")
        }
        val matching = atPath.ifEmpty {
            val packageName = sourcePath.substringBeforeLast('/', "").replace('/', '.')
            named.filter { declaredPackage(it) == packageName }
        }
        return matching.minWithOrNull(compareBy({ "/src/" !in it.invariantSeparatorsPathString }, { it.invariantSeparatorsPathString }))
    }

    /** The package [file] declares, empty for none, or null when it can't be read. */
    private fun declaredPackage(file: Path): String? = try {
        Files.newBufferedReader(file).useLines { lines ->
            val match = lines.take(PACKAGE_SEARCH_LINES).firstNotNullOfOrNull { PACKAGE.find(it) }
            match?.run { groupValues[1] }.orEmpty().replace("`", "")
        }
    } catch (_: IOException) {
        null
    }

    private fun listSourceFiles(): Map<String, List<Path>> {
        val found = HashMap<String, MutableList<Path>>()
        var count = 0
        var srcDepth = 0
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val name = dir.name
                    if (dir != root && (name in ALWAYS_SKIPPED || (srcDepth == 0 && name in SKIPPED_OUTSIDE_SRC))) {
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    if (name == "src") srcDepth++
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (dir.name == "src" && srcDepth > 0) srcDepth--
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile && file.extension in SOURCE_EXTENSIONS) {
                        found.getOrPut(file.name) { mutableListOf() }.add(file)
                        if (++count >= MAX_FILES) return FileVisitResult.TERMINATE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
            },
        )
        return found
    }

    private companion object {
        const val MAX_FILES = 200_000
        const val PACKAGE_SEARCH_LINES = 200
        val PACKAGE = Regex("""^\s*package\s+([\w.`]+)""")
        val SOURCE_EXTENSIONS = setOf("java", "kt", "scala", "groovy")
        val ALWAYS_SKIPPED = setOf(".git", ".gradle", ".idea", ".kotlin", "node_modules")
        val SKIPPED_OUTSIDE_SRC = setOf("build", "target", "out")
    }
}
