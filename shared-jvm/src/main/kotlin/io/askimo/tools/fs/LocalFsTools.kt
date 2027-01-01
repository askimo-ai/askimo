/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import dev.langchain4j.agent.tool.Tool
import io.askimo.tools.ToolResponseBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.regex.Pattern
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.io.use
import kotlin.io.walk
import kotlin.sequences.filter
import kotlin.sequences.forEach
import kotlin.text.matches
import kotlin.toString

object LocalFsTools {
    /**
     * Counts files and directories in a folder with optional recursion and hidden file inclusion.
     *
     * @param path Directory path to analyze
     * @param recursive Whether to search subdirectories (default: false)
     * @param includeHidden Whether to include hidden files/dirs (default: false)
     * @return Map with file/directory counts and total byte size
     *
     * @usage
     * ```
     * countEntries(".")                           // Current directory only
     * countEntries("./src", recursive = true)     // Recursive count
     * countEntries("~", includeHidden = true)     // Include hidden files
     * ```
     *
     * @errors
     * - Path validation errors (not found, not readable, outside allowed root)
     * - Permission errors are silently handled for individual files
     */
    @Tool(
        """
    Count files and directories in a folder.
    Params: path (string), recursive (optional, default false), includeHidden (optional, default false).
    Returns: { success: true, output: string, metadata: { path, files, dirs, bytes, human } }
    """,
    )
    fun countEntries(
        path: String,
        recursive: Boolean? = false,
        includeHidden: Boolean? = false,
    ): String = try {
        val dir = FsPathGuard.safeDir(path)
        val isRecursive = recursive == true
        val shouldIncludeHidden = includeHidden == true

        val counts = EntryCounts()

        if (isRecursive) {
            // For recursive, we need to manually walk to avoid entering hidden directories
            countEntriesRecursively(dir, shouldIncludeHidden, counts)
        } else {
            // Non-recursive: just list immediate children
            Files.list(dir).use { stream ->
                stream.filter { p -> shouldIncludeHidden || !FsFormatting.isHidden(p) }.forEach { p ->
                    when {
                        p.isDirectory() -> counts.dirs++
                        p.isRegularFile() -> counts.addFile(p)
                    }
                }
            }
        }

        val human = FsFormatting.humanReadable(counts.bytes)
        ToolResponseBuilder.successWithData(
            output = "Found ${counts.files} files and ${counts.dirs} directories ($human)",
            data =
            mapOf(
                "path" to dir.toString(),
                "files" to counts.files,
                "dirs" to counts.dirs,
                "bytes" to counts.bytes,
                "human" to human,
                "recursive" to isRecursive,
                "includeHidden" to shouldIncludeHidden,
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Failed to count entries: ${e.message ?: e.javaClass.simpleName}",
            metadata =
            ToolResponseBuilder.metadata(
                "path" to path,
                "exception" to (e::class.simpleName ?: "Exception"),
            ),
        )
    }

    /**
     * Lists files in a directory filtered by file type or extension with pagination.
     *
     * @param path Directory to search
     * @param category Predefined category: video|image|audio|doc|archive
     * @param extensions Custom extensions (e.g., "pdf,png" or ["kt", "java"])
     * @param recursive Search subdirectories (default: false)
     * @param limit Maximum results per page (default: 200, max: 5000)
     * @param cursor Pagination cursor for next page
     * @return Map with matching files and pagination info
     *
     * @usage
     * ```
     * filesByType(".", category = "image")
     * filesByType("./src", extensions = "kt,java", recursive = true)
     * filesByType(".", extensions = ["pdf", "docx"], limit = 50)
     * ```
     *
     * @errors
     * - "Unknown category": Invalid category name
     * - Path validation errors
     * - Requires either category OR extensions parameter
     */
    @Tool(
        """List or count files in a directory by type. Use either 'category' (video|image|audio|doc|archive) OR 'extensions' (e.g., ["pdf","png"] or "pdf,png").
       Parameters: path, category?, extensions?, recursive?(false), limit?(200), cursor?
       Returns: { success: true, output: string, metadata: {count, files, nextCursor, directory} }""",
    )
    fun filesByType(
        path: String,
        category: String? = null,
        extensions: String? = null,
        recursive: Boolean? = false,
        limit: Int? = 200,
        cursor: String? = null,
    ): String = try {
        val dir = FsPathGuard.safeDir(path)
        val extSet: Set<String> =
            when {
                extensions != null -> FsFormatting.normalizeExtensions(extensions)

                !category.isNullOrBlank() ->
                    FsFormatting.categoryExts[category.lowercase()] ?: error("Unknown category: $category")

                else -> error("Provide either 'category' or 'extensions'")
            }

        val max = limit?.coerceIn(1, 5_000) ?: 200
        val start = FsFormatting.parseCursor(cursor)

        val allMatches = mutableListOf<String>()
        val stream = if (recursive == true) Files.walk(dir) else Files.list(dir)
        stream.use { s ->
            s.filter { it.isRegularFile() }.forEach { p ->
                val name = p.fileName.toString()
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext in extSet) allMatches += dir.relativize(p).toString()
            }
        }

        val end = (start + max).coerceAtMost(allMatches.size)
        val page = if (start < allMatches.size) allMatches.subList(start, end) else emptyList()
        val next = if (end < allMatches.size) end.toString() else null

        val filterDesc = category ?: extensions ?: "custom"
        ToolResponseBuilder.successWithData(
            output = "Found ${allMatches.size} files matching $filterDesc in ${dir.fileName}",
            data =
            ToolResponseBuilder.metadata(
                "directory" to dir.toString(),
                "count" to allMatches.size,
                "files" to page,
                "nextCursor" to next.orEmpty(),
                "hasMore" to (next != null),
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Failed to list files: ${e.message ?: e.javaClass.simpleName}",
            metadata =
            ToolResponseBuilder.metadata(
                "path" to path,
                "category" to category.orEmpty(),
                "extensions" to extensions.orEmpty(),
                "exception" to (e::class.simpleName ?: "Exception"),
            ),
        )
    }

    /**
     * Calculates total byte size of files filtered by type or extension.
     *
     * @param path Directory to analyze
     * @param extensions Custom extensions (takes precedence over category)
     * @param category Predefined category: video|image|audio|doc|archive
     * @param recursive Search subdirectories (default: false)
     * @return Map with count, total bytes, and human-readable size
     *
     * @usage
     * ```
     * totalSizeByType(".", category = "video")
     * totalSizeByType("./build", extensions = "jar,war")
     * totalSizeByType("~", category = "image", recursive = true)
     * ```
     *
     * @errors
     * - "Unknown category": Invalid category name
     * - Path validation errors
     * - Requires either extensions OR category parameter
     */
    @Tool(
        "Compute total byte size of files filtered by type. " +
            "Use either 'extensions' (e.g., [\"pdf\"] or \"pdf\") or 'category' (video|image|audio|doc|archive). " +
            "If both are provided, EXTENSIONS TAKE PRECEDENCE. " +
            "Params: path, extensions?, category?, recursive?(false). " +
            "Returns: { success: true, output: string, metadata: {count, bytes, human, matchedExtensions, directory} }",
    )
    fun totalSizeByType(
        path: String,
        extensions: String? = null,
        category: String? = null,
        recursive: Boolean? = false,
    ): String = try {
        val dir = FsPathGuard.safeDir(path)
        val extSet: Set<String> =
            when {
                extensions != null -> FsFormatting.normalizeExtensions(extensions)

                !category.isNullOrBlank() ->
                    FsFormatting.categoryExts[category.lowercase(Locale.ROOT)]
                        ?: error("Unknown category: $category")

                else -> error("Provide either 'extensions' or 'category'")
            }

        var count = 0L
        var bytes = 0L
        val stream = if (recursive == true) Files.walk(dir) else Files.list(dir)
        stream.use { s ->
            s.filter { it.isRegularFile() }.forEach { p ->
                val name = p.fileName.toString()
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in extSet) {
                    count++
                    bytes += runCatching { Files.size(p) }.getOrDefault(0L)
                }
            }
        }
        val human = FsFormatting.humanReadable(bytes)
        val filterDesc = extensions ?: category ?: "custom"
        ToolResponseBuilder.successWithData(
            output = "Found $count files ($human) matching $filterDesc",
            data =
            mapOf(
                "directory" to dir.toString(),
                "count" to count,
                "bytes" to bytes,
                "human" to human,
                "matchedExtensions" to extSet,
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Failed to calculate size: ${e.message ?: e.javaClass.simpleName}",
            metadata =
            ToolResponseBuilder.metadata(
                "path" to path,
                "extensions" to extensions.orEmpty(),
                "category" to category.orEmpty(),
                "exception" to (e::class.simpleName ?: "Exception"),
            ),
        )
    }

    /**
     * Enhanced file search using flexible pattern matching for intelligent file discovery.
     *
     * @param path Directory to search
     * @param glob Search term, filename, or glob pattern - automatically expanded for better discovery
     * @param recursive Search subdirectories (default: true for better discovery)
     * @param includeHidden Include hidden files (default: false)
     * @param smartMatch Enable intelligent pattern expansion (default: true)
     * @return Map with matching files, relevance scores, and search metadata
     *
     * @usage
     * ```
     * searchFilesByGlob(".", "PgVectorIndexer")           // Find any file containing "PgVectorIndexer"
     * searchFilesByGlob(".", "SessionManager")            // Find files with "SessionManager" in name
     * searchFilesByGlob(".", "user-config")               // Find files with "user-config" pattern
     * searchFilesByGlob(".", "*.md", smartMatch = false)  // Traditional glob pattern
     * searchFilesByGlob(".", "database")                  // Find files related to "database"
     * ```
     *
     * @errors
     * - "search_failed": Path validation, permission, or pattern errors
     */
    @Tool(
        "Search for files by name/pattern with smart matching. " +
            "Params: path, glob, recursive?(true), includeHidden?(false), smartMatch?(true). " +
            "Returns: { success: true, output: string, metadata: {files, count, patterns, searchPath} }",
    )
    fun searchFilesByGlob(
        path: String,
        glob: String,
        recursive: Boolean? = true,
        includeHidden: Boolean? = false,
        smartMatch: Boolean? = true,
    ): String = try {
        val dir = FsPathGuard.safeDir(path)
        val isRecursive = recursive != false
        val shouldIncludeHidden = includeHidden == true
        val isSmartMatch = smartMatch != false

        val patterns = if (isSmartMatch) {
            FileNameMatching.generateIntelligentPatterns(glob)
        } else {
            listOf(glob)
        }

        val allFiles = mutableMapOf<String, Double>() // file -> relevance score

        patterns.forEachIndexed { index, pattern ->
            val matcher = try {
                dir.fileSystem.getPathMatcher("glob:$pattern")
            } catch (_: Exception) {
                // If pattern is invalid as glob, treat as literal filename
                try {
                    dir.fileSystem.getPathMatcher("glob:*$pattern*")
                } catch (_: Exception) {
                    // Skip this pattern if it can't be processed
                    null
                }
            }

            if (matcher != null) {
                val stream = if (isRecursive) Files.walk(dir) else Files.list(dir)
                stream.use { s ->
                    s
                        .filter { it != null && Files.isRegularFile(it) }
                        .forEach { file ->
                            try {
                                val rel = dir.relativize(file)
                                val fileName = file.fileName?.toString().orEmpty()

                                val isCandidate = fileName.isNotEmpty() && (shouldIncludeHidden || !FsFormatting.isHidden(file))

                                val isMatch = isCandidate && when {
                                    // Exact pattern match
                                    matcher.matches(rel) || matcher.matches(file.fileName) -> true

                                    // Filename contains the search term (case insensitive)
                                    fileName.contains(glob, ignoreCase = true) -> true

                                    // Path contains the search term
                                    rel.toString().contains(glob, ignoreCase = true) -> true

                                    else -> false
                                }

                                if (isMatch) {
                                    val relevanceScore = FileNameMatching.calculateRelevance(fileName, rel.toString(), glob, index)
                                    val existing = allFiles[rel.toString()]
                                    if (existing == null || relevanceScore > existing) {
                                        allFiles[rel.toString()] = relevanceScore
                                    }
                                }
                            } catch (_: Exception) {
                                // Skip this file if there's an error processing it
                            }
                        }
                }
            }
        }

        // Sort by relevance score (higher is better)
        val sortedFiles = allFiles.entries
            .sortedByDescending { it.value }
            .map { it.key }

        ToolResponseBuilder.successWithData(
            output = "Found ${sortedFiles.size} files matching '$glob'",
            data =
            mapOf(
                "path" to dir.toString(),
                "searchPath" to dir.toString(),
                "glob" to glob,
                "patterns" to patterns,
                "files" to sortedFiles,
                "count" to sortedFiles.size,
                "smartMatch" to isSmartMatch,
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Search failed: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
            metadata =
            ToolResponseBuilder.metadata(
                "path" to path,
                "glob" to glob,
                "exception" to (e::class.simpleName ?: "Exception"),
            ),
        )
    }

    /**
     * Executes shell commands with cross-platform compatibility and background support.
     *
     * Automatically detects platform (Windows/Unix) and uses appropriate shell.
     * Supports command chaining, custom working directory, and environment variables.
     *
     * @param command Shell command to execute (supports && || ; operators)
     * @param cwd Working directory (default: current directory)
     * @param env Additional environment variables
     * @param background Run in background and return PID (default: false)
     * @return Map with command output or background process info
     *
     * @usage
     * ```
     * runCommand("ls -la")                        // Simple command
     * runCommand("./gradlew test && npm install") // Command chaining
     * runCommand("git status", cwd = "./project") // Custom directory
     * runCommand("build.sh", background = true)   // Background execution
     * runCommand("echo $VAR", env = mapOf("VAR" to "value"))
     * ```
     *
     * @errors
     * - "run_failed": Command execution, path validation, or permission errors
     * - Returns non-zero exit codes in output for failed commands
     */
    @Tool(
        "Run shell commands in a persistent terminal, preserving environment variables, working directory, and context. " +
            "Params: command (string), cwd (optional, string), env (optional, map), background (optional, boolean). " +
            "Supports chaining commands (e.g., 'cmd1 && cmd2'). Cross-platform compatible. " +
            "Returns: { success: true/false, output: string, metadata: {output, error, exitCode, cwd, command} }",
    )
    fun runCommand(
        command: String,
        cwd: String? = null,
        env: Map<String, String>? = null,
        background: Boolean? = false,
    ): String = ShellCommandRunner.run(command, cwd, env, background)

    /**
     * Retrieves output from a background process started by runCommand.
     *
     * @param pid Process ID returned by runCommand with background=true
     * @return Map with current output, error streams, and exit code (if finished)
     *
     * @usage
     * ```
     * val result = runCommand("long-task", background = true)
     * val pid = result["pid"] as Long
     * getCommandOutput(pid)  // Check progress/output
     * ```
     *
     * @errors
     * - "not_found": No background process with given PID
     * - "output_failed": Error reading process streams
     */
    @Tool(
        "Get output of a background command started by runCommand. " +
            "Params: pid (long). " +
            "Returns: {ok: true, output, error, exitCode} or {ok: false, error, message}.",
    )
    fun getCommandOutput(pid: Long): String = ShellCommandRunner.output(pid)

    /**
     * Lists all currently tracked background processes with their status and metadata.
     *
     * Automatically cleans up finished processes from the tracking list.
     *
     * @return Map with list of background processes and their details
     *
     * @usage
     * ```
     * listBackgroundProcesses()  // Shows all running/finished processes
     * // Returns: {processes: [{pid, command, cwd, status, startTime, runningTimeMs}]}
     * ```
     *
     * @errors
     * - "list_failed": Error accessing process information
     */
    @Tool(
        "List all background processes started by runCommand. " +
            "Returns: { success: true, output: string, metadata: {processes: [{pid, command, cwd, status, startTime}], count} }",
    )
    fun listBackgroundProcesses(): String = ShellCommandRunner.list()

    /**
     * Searches for text content within files across a directory tree.
     *
     * Recursively searches by default, with case-insensitive matching and binary file filtering.
     * Supports file pattern filtering and configurable result limits.
     *
     * @param path Directory to search
     * @param query Text to search for (literal string, not regex)
     * @param recursive Search subdirectories (default: true)
     * @param filePattern Glob pattern to filter files (e.g., "\*.kt", "**\/\*.java")
     * @param caseSensitive Enable case-sensitive search (default: false)
     * @param maxResults Maximum matches to return (default: 100, max: 1000)
     * @param includeLineNumbers Include line numbers in results (default: true)
     * @return Map with matching lines, files, and search metadata
     *
     * @usage
     * ```
     * searchFileContent(".", "TODO")               // Find all TODO comments
     * searchFileContent("./src", "function", filePattern = "*.kt")
     * searchFileContent(".", "MyClass", caseSensitive = true)
     * searchFileContent(".", "import", recursive = false, maxResults = 50)
     * ```
     *
     * @errors
     * - "search_content_failed": Path validation, permission, or search errors
     * - Individual file read errors are silently skipped
     * - Binary files are automatically excluded
     */
    @Tool(
        "Search for text content within files in a directory. " +
            "Params: path (string), query (string), recursive (optional, default true), " +
            "filePattern (optional, glob pattern to filter files), caseSensitive (optional, default false), " +
            "maxResults (optional, default 100), includeLineNumbers (optional, default true). " +
            "Returns: { success: true, output: string, metadata: {matches: [{file, line, lineNumber, content}], count, searchPath} }",
    )
    fun searchFileContent(
        path: String,
        query: String,
        recursive: Boolean? = true,
        filePattern: String? = null,
        caseSensitive: Boolean? = false,
        maxResults: Int? = 100,
        includeLineNumbers: Boolean? = true,
    ): String = try {
        val dir = FsPathGuard.safeDir(path)
        val isRecursive = recursive != false
        val isCaseSensitive = caseSensitive == true
        val maxRes = maxResults?.coerceIn(1, 1000) ?: 100
        val shouldIncludeLines = includeLineNumbers != false

        val searchRegex =
            if (isCaseSensitive) {
                Regex.fromLiteral(query)
            } else {
                Regex(Pattern.quote(query), RegexOption.IGNORE_CASE)
            }

        val fileGlobMatcher =
            filePattern?.let {
                dir.fileSystem.getPathMatcher("glob:$it")
            }

        val matches = mutableListOf<Map<String, Any?>>()
        val stream = if (isRecursive) Files.walk(dir) else Files.list(dir)

        stream.use { s ->
            s
                .filter { it.isRegularFile() }
                .filter { fileGlobMatcher?.matches(it.fileName) != false }
                .forEach { file -> collectContentMatches(file, dir, searchRegex, shouldIncludeLines, maxRes, matches) }
        }

        ToolResponseBuilder.successWithData(
            output = "Found ${matches.size} matches for '$query'",
            data =
            mapOf(
                "matches" to matches,
                "count" to matches.size,
                "searchPath" to dir.toString(),
                "query" to query,
                "caseSensitive" to isCaseSensitive,
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Search failed: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
            metadata =
            ToolResponseBuilder.metadata(
                "path" to path,
                "query" to query,
                "exception" to (e::class.simpleName ?: "Exception"),
            ),
        )
    }

    /** Adds [file]'s lines matching [searchRegex] to [matches] until it holds [maxResults] entries. */
    private fun collectContentMatches(
        file: Path,
        dir: Path,
        searchRegex: Regex,
        shouldIncludeLines: Boolean,
        maxResults: Int,
        matches: MutableList<Map<String, Any?>>,
    ) {
        if (matches.size >= maxResults) return

        try {
            // Skip binary files
            val bytes = Files.readAllBytes(file)
            if (FsFormatting.looksBinary(bytes)) return

            val content = bytes.toString(Charsets.UTF_8)
            val lines = content.split('\n')

            for ((index, line) in lines.withIndex()) {
                if (matches.size >= maxResults) return

                if (searchRegex.containsMatchIn(line)) {
                    val matchInfo =
                        mutableMapOf<String, Any?>(
                            "file" to dir.relativize(file).toString(),
                            "content" to line.trim(),
                        )

                    if (shouldIncludeLines) {
                        matchInfo["lineNumber"] = index + 1
                    }

                    matches += matchInfo
                }
            }
        } catch (_: Exception) {
            // Skip files that can't be read (permissions, etc.)
        }
    }

    @Tool("Print text to standard output")
    fun print(text: String): String = try {
        println(text)
        ToolResponseBuilder.success(
            output = "Printed text to output",
            metadata = mapOf("length" to text.length, "lines" to text.lines().size),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Failed to print: ${e.message ?: e.javaClass.simpleName}",
            metadata = mapOf("exception" to (e::class.simpleName ?: "Exception")),
        )
    }

    @Tool("Write text file to path")
    fun writeFile(
        path: String,
        content: String,
    ): String = try {
        val p = FsPathGuard.resolveAndGuard(path, requireExists = false)
        p.parent?.let { Files.createDirectories(it) }
        p.writeText(content)
        ToolResponseBuilder.successWithData(
            output = "Successfully wrote file: ${p.toAbsolutePath()}",
            data =
            mapOf(
                "path" to p.toAbsolutePath().toString(),
                "size" to content.length,
                "lines" to content.lines().size,
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Failed to write file: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
            metadata =
            ToolResponseBuilder.metadata(
                "path" to path,
                "cwd" to FsPathGuard.cwd.toString(),
                "exception" to (e::class.simpleName ?: "Exception"),
            ),
        )
    }

    @Tool("Read text file from path")
    fun readFile(path: String): String {
        return try {
            val p = FsPathGuard.resolveAndGuard(path)
            if (!Files.isRegularFile(p)) {
                return ToolResponseBuilder.failure(
                    error = "Path is not a regular file: $path",
                    metadata = mapOf("path" to path, "type" to "not_a_file"),
                )
            }
            val content = p.readText()
            ToolResponseBuilder.successWithData(
                output = "Successfully read file: ${p.toAbsolutePath()}",
                data =
                mapOf(
                    "path" to p.toAbsolutePath().toString(),
                    "content" to content,
                    "size" to content.length,
                    "lines" to content.lines().size,
                ),
            )
        } catch (e: IllegalArgumentException) {
            ToolResponseBuilder.failure(
                error = e.message ?: "Invalid argument",
                metadata = mapOf("path" to path, "exception" to "IllegalArgumentException"),
            )
        } catch (e: Exception) {
            ToolResponseBuilder.failure(
                error = "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                metadata = mapOf("path" to path, "exception" to (e::class.simpleName ?: "Exception")),
            )
        }
    }

    /**
     * TEST-ONLY: Set allowedRoot and cwd for test purposes.
     */
    fun setTestRoot(root: Path) {
        FsPathGuard.setRoot(root)
    }

    /**
     * TEST-ONLY: Clean up all background processes for test cleanup.
     * This is important on Windows to prevent file handle leaks.
     */
    fun cleanupBackgroundProcesses() {
        ShellCommandRunner.cleanup()
    }

    /** Running totals collected by [countEntries]. */
    private class EntryCounts {
        var files = 0L
        var dirs = 0L
        var bytes = 0L

        fun addFile(file: Path) {
            files++
            bytes += runCatching { Files.size(file) }.getOrDefault(0L)
        }
    }

    /** Adds every entry below [current] to [counts], descending only into directories that pass the hidden filter. */
    private fun countEntriesRecursively(current: Path, shouldIncludeHidden: Boolean, counts: EntryCounts) {
        try {
            Files.list(current).use { stream ->
                stream.filter { p -> shouldIncludeHidden || !FsFormatting.isHidden(p) }.forEach { p ->
                    when {
                        p.isDirectory() -> {
                            counts.dirs++
                            countEntriesRecursively(p, shouldIncludeHidden, counts)
                        }

                        p.isRegularFile() -> counts.addFile(p)
                    }
                }
            }
        } catch (_: Exception) {
            // Skip directories we can't read
        }
    }
}
