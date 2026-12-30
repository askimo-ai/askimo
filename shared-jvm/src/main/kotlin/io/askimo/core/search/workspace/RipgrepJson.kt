/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths

/** Where the bundled `rg` binary is, or why it cannot be used. */
internal sealed interface RipgrepLocation {
    data class Found(val executable: Path) : RipgrepLocation

    data class Unavailable(val reason: String) : RipgrepLocation
}

internal object RipgrepLocator {
    /** Path to an `rg` binary to use instead of the bundled one (development and tests). */
    const val PATH_PROPERTY = "askimo.search.rg"

    /** `true` forces the JVM fallback. */
    const val FORCE_FALLBACK_PROPERTY = "askimo.search.forceJvmFallback"

    private const val RESOURCES_DIR_PROPERTY = "compose.application.resources.dir"

    fun locate(): RipgrepLocation = locate(System::getProperty)

    /** [property] reads system properties; tests pass a map instead of changing JVM-wide state. */
    fun locate(property: (String) -> String?): RipgrepLocation {
        if (property(FORCE_FALLBACK_PROPERTY).toBoolean()) {
            return RipgrepLocation.Unavailable("Basic search was forced with -D$FORCE_FALLBACK_PROPERTY")
        }
        val override = property(PATH_PROPERTY)?.takeIf { it.isNotBlank() }
        val candidate = when {
            override != null -> toPath(override) ?: return RipgrepLocation.Unavailable("Invalid ripgrep path: $override")

            else -> {
                val resources = property(RESOURCES_DIR_PROPERTY)?.takeIf { it.isNotBlank() }
                    ?: return RipgrepLocation.Unavailable("The app's resources folder is not set, so the bundled ripgrep cannot be found")
                val dir = toPath(resources) ?: return RipgrepLocation.Unavailable("Invalid resources folder: $resources")
                dir.resolve(executableName(property("os.name")))
            }
        }
        return when {
            !Files.isRegularFile(candidate) -> RipgrepLocation.Unavailable("ripgrep was not found at $candidate")
            !Files.isExecutable(candidate) -> RipgrepLocation.Unavailable("ripgrep at $candidate is not executable")
            else -> RipgrepLocation.Found(candidate)
        }
    }

    private fun executableName(osName: String?): String = if (osName.orEmpty().startsWith("Windows", ignoreCase = true)) "rg.exe" else "rg"

    private fun toPath(value: String): Path? = try {
        Paths.get(value)
    } catch (_: InvalidPathException) {
        null
    }
}

/** Builds ripgrep's command line; see the Find in Files design for why each flag is used. */
internal object RipgrepArguments {
    fun build(
        executable: Path,
        request: WorkspaceSearchRequest,
        settings: WorkspaceSearchSettings,
        searchPath: String,
    ): List<String> = buildList {
        add(executable.toString())
        addAll(
            listOf(
                "--json",
                "--no-config",
                "--hidden",
                "--no-require-git",
                "--crlf",
                "--engine",
                "auto",
                "--line-number",
                "--max-filesize",
                "${settings.maxFileSizeKb}K",
                "--max-count",
                settings.maxMatchesPerFile.toString(),
            ),
        )
        if (request.mode == SearchMode.LITERAL) add("--fixed-strings")
        add(if (request.isCaseSensitive) "--case-sensitive" else "--ignore-case")
        if (request.isWholeWord) add("--word-regexp")
        WorkspaceGlobs.normalize(request.includeGlobs).forEach { addAll(listOf("--glob", it)) }
        WorkspaceGlobs.normalize(request.excludeGlobs + settings.extraExcludeGlobs).forEach {
            addAll(listOf("--glob", "!" + it.removePrefix("!")))
        }
        addAll(listOf("--glob", WorkspaceGlobs.GIT_EXCLUDE))
        addAll(listOf("--regexp", request.query, "--", searchPath))
    }
}

/**
 * Turns ripgrep's `--json` lines into [WorkspaceSearchEvent]s. Each file's matches are held until
 * its `end` event so a file ripgrep later finds to be binary (`binary_offset`) is dropped whole.
 * Both caps count individual matches; [isCapReached] tells the caller to stop ripgrep.
 */
internal class RipgrepJsonParser(
    private val root: Path,
    private val skipPaths: Set<Path>,
    private val maxMatchesPerFile: Int,
    private val maxResults: Int,
) {
    private class FileState(val path: Path?) {
        val matches = mutableListOf<SearchMatch>()
        var matchedLines = 0
        var hasOverflow = false
        var shouldDrop = path == null
    }

    private var current: FileState? = null

    var matchCount: Int = 0
        private set
    var isTruncated: Boolean = false
        private set
    var isCapReached: Boolean = false
        private set
    var hasSeenSummary: Boolean = false
        private set

    /** `summary.stats.searches`, or the number of files with matches when there is no summary. */
    var filesScanned: Long = 0
        private set
    var hasSeenOutput: Boolean = false
        private set

    /** Parses one line of output; returns a [WorkspaceSearchEvent.FileMatches] when a file ends with matches. */
    fun accept(line: String): WorkspaceSearchEvent.FileMatches? {
        if (line.isBlank()) return null
        hasSeenOutput = true
        val message = Json.parseToJsonElement(line) as? JsonObject ?: return null
        val data = message["data"] as? JsonObject ?: return null
        return when ((message["type"] as? JsonPrimitive)?.content) {
            "begin" -> {
                current = FileState(resolve(data["path"]))
                null
            }

            "match" -> {
                current?.let { onMatch(it, data) }
                null
            }

            "end" -> {
                val file = current
                current = null
                if (file == null) null else onEnd(file, data)
            }

            "summary" -> {
                hasSeenSummary = true
                ((data["stats"] as? JsonObject)?.get("searches") as? JsonPrimitive)?.longOrNull?.let { filesScanned = it }
                null
            }

            else -> null
        }
    }

    private fun resolve(element: JsonElement?): Path? {
        val text = textOf(element) ?: return null
        val path = try {
            root.resolve(text).normalize()
        } catch (_: InvalidPathException) {
            return null
        }
        return path.takeIf { it.startsWith(root) && it !in skipPaths }
    }

    private fun onMatch(file: FileState, data: JsonObject) {
        if (file.shouldDrop) return
        val lineText = textOf(data["lines"])
        val lineNumber = (data["line_number"] as? JsonPrimitive)?.intOrNull
        if (lineText == null || lineNumber == null) {
            // Not valid UTF-8; the editor cannot open the file either.
            file.shouldDrop = true
            file.matches.clear()
            return
        }
        file.matchedLines++
        val content = lineText.removeSuffix("\n").removeSuffix("\r")
        val converter = Utf8ToUtf16(content)
        val limit = minOf(maxMatchesPerFile, maxResults - matchCount)
        (data["submatches"] as? JsonArray)?.forEach { element ->
            addSubmatch(file, element, content, converter, lineNumber, limit)
        }
    }

    private fun addSubmatch(
        file: FileState,
        element: JsonElement,
        content: String,
        converter: Utf8ToUtf16,
        lineNumber: Int,
        limit: Int,
    ) {
        val submatch = element as? JsonObject ?: return
        val startByte = (submatch["start"] as? JsonPrimitive)?.intOrNull ?: return
        val endByte = (submatch["end"] as? JsonPrimitive)?.intOrNull ?: return
        val start = converter.toUtf16(startByte)
        val end = converter.toUtf16(endByte)
        if (end <= start) return
        if (file.matches.size >= limit) {
            file.hasOverflow = true
            return
        }
        file.matches += searchMatch(content, lineNumber, 0, content.length, start, end)
    }

    private fun onEnd(file: FileState, data: JsonObject): WorkspaceSearchEvent.FileMatches? {
        if (file.shouldDrop || file.path == null) return null
        val binaryOffset = data["binary_offset"]
        if (binaryOffset != null && binaryOffset !is JsonNull) return null
        if (file.matches.isEmpty()) return null
        if (!hasSeenSummary) filesScanned++
        matchCount += file.matches.size
        if (file.hasOverflow || file.matchedLines >= maxMatchesPerFile) isTruncated = true
        if (matchCount >= maxResults) {
            isCapReached = true
            isTruncated = true
        }
        return WorkspaceSearchEvent.FileMatches(file.path, file.matches.toList())
    }

    private fun textOf(element: JsonElement?): String? = ((element as? JsonObject)?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
}
