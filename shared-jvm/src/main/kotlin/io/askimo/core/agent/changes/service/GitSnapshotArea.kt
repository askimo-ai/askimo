/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.changes.service

import io.askimo.core.agent.changes.domain.SnapshotFile
import io.askimo.core.agent.changes.domain.UntrackedReason
import io.askimo.core.config.AgentChangesConfig
import io.askimo.core.logging.logger
import io.askimo.core.vcs.git.GitCommandRunner
import io.askimo.core.vcs.git.GitFailure
import io.askimo.core.vcs.git.GitOutcome
import io.askimo.core.vcs.git.GitStreamResult
import io.askimo.core.vcs.git.GitWriteOutcome
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.outputStream

/**
 * Snapshots the part of a git repository under `scope` (a repository-relative folder with `/` separators, `""` for
 * the whole repository) as a tree object, without touching the repository:
 * git works on a private index (seeded from the repository's, so unchanged files aren't hashed again) and
 * writes new objects to a private object folder that falls back to the repository's objects for reading.
 *
 * Gitattributes are read from the empty tree and `core.autocrlf` is off, so no filter or line-ending
 * conversion runs: a blob holds exactly the bytes of the file, and restoring it writes them back unchanged.
 * That needs git 2.40 ([MIN_GIT_VERSION]).
 *
 * Gitignored files are not snapshotted, nor untracked files over [AgentChangesConfig.maxUntrackedFileBytes].
 */
internal class GitSnapshotArea(
    override val id: String,
    private val runner: GitCommandRunner,
    override val root: Path,
    private val scope: String,
    private val tempDir: Path,
    private val limits: () -> AgentChangesConfig,
) : SnapshotArea {
    private val log = logger<GitSnapshotArea>()

    private class Tree(val id: String) : AreaSnapshot

    private var env: Map<String, String>? = null

    private val timeoutMillis: Long get() = limits().snapshotTimeoutMillis.toLong()

    private val pathspec: String get() = if (scope.isEmpty()) ":/" else ":(top,literal)$scope"

    override fun snapshot(): AreaSnapshot {
        val env = prepare()
        val large = largeUntrackedFiles(env)
        val pathspecs = listOf(pathspec) + large.map { ":(top,literal,exclude)$it" }
        val add = runner.write(
            root,
            ADD_ARGS,
            timeoutMillis,
            idle = false,
            env = env,
            stdin = pathspecs.joinToString(NUL.toString()).toByteArray(Charsets.UTF_8),
        )
        if (add is GitWriteOutcome.Failed) {
            // --ignore-errors adds what it can and still exits non-zero for an unreadable file.
            if (add.failure.kind != GitFailure.Kind.EXIT_NONZERO) throw unavailable(add.failure)
            log.warn("[agent-changes] git add reported errors in {}: {}", root, add.stderr.take(MAX_LOGGED_CHARS))
        }
        return Tree(write(listOf("write-tree"), env).trim())
    }

    override fun diff(from: AreaSnapshot, to: AreaSnapshot): List<AreaChange> {
        val fromTree = (from as Tree).id
        val toTree = (to as Tree).id
        if (fromTree == toTree) return emptyList()
        val env = prepare()
        val raw = collect(listOf("diff-tree", "-r", "-z", "--no-renames", "--raw", "--no-abbrev", fromTree, toTree), env)
        return parseRawDiff(raw).filter { scope.isEmpty() || it.path.startsWith("$scope/") }
    }

    override fun copyTo(file: SnapshotFile, target: Path) {
        check(file.areaId == id) { "File belongs to area ${file.areaId}, not $id" }
        val env = prepare()
        val result = target.outputStream().use { output ->
            runner.pipe(root, listOf("cat-file", "blob", file.id), timeoutMillis, env) { buffer, length ->
                output.write(buffer, 0, length)
                true
            }
        }
        if (result != GitStreamResult.Completed) throw IOException("Could not read the snapshot of a file: ${result.describe()}")
    }

    override fun close() {
        val _ = runCatching { tempDir.toFile().deleteRecursively() }
            .onFailure { log.warn("[agent-changes] could not delete {}", tempDir, it) }
    }

    /** Creates the private index and object folder once; returns git's environment for every command. */
    private fun prepare(): Map<String, String> {
        env?.let { return it }
        val paths = when (val outcome = runner.output(root, listOf("rev-parse", "--git-path", "index", "--git-path", "objects"), timeoutMillis)) {
            is GitOutcome.Success -> outcome.output.lines().filter { it.isNotBlank() }
            is GitOutcome.Failure -> throw unavailable(outcome.failure)
        }
        if (paths.size != 2) throw AreaUnavailableException(UntrackedReason.FAILED, "Unexpected git rev-parse output in $root")
        val repoIndex = root.resolve(paths[0])
        val repoObjects = root.resolve(paths[1]).toAbsolutePath()
        val objects = Files.createDirectories(tempDir.resolve("objects"))
        val index = tempDir.resolve("index")
        if (Files.isRegularFile(repoIndex)) Files.copy(repoIndex, index, StandardCopyOption.REPLACE_EXISTING)
        val base = mapOf(
            "GIT_INDEX_FILE" to index.toString(),
            "GIT_OBJECT_DIRECTORY" to objects.toString(),
            "GIT_ALTERNATE_OBJECT_DIRECTORIES" to repoObjects.toString(),
        )
        // The empty tree's id depends on the repository's hash algorithm, so ask git for it.
        val emptyTree = write(listOf("mktree", "-z"), base, stdin = ByteArray(0)).trim()
        return (base + ("GIT_ATTR_SOURCE" to emptyTree)).also { env = it }
    }

    /** Untracked, not ignored files under [scope] bigger than the limit; repository-relative. */
    private fun largeUntrackedFiles(env: Map<String, String>): List<String> {
        val maxBytes = limits().maxUntrackedFileBytes
        val listing = collect(listOf("ls-files", "-o", "--exclude-standard", "-z", "--", pathspec), env)
        return splitNul(listing).filter { path ->
            val file = root.resolve(path)
            Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && runCatching { Files.size(file) > maxBytes }.getOrDefault(false)
        }
    }

    private fun write(args: List<String>, env: Map<String, String>, stdin: ByteArray? = null): String = when (val outcome = runner.write(root, args, timeoutMillis, idle = false, env = env, stdin = stdin)) {
        is GitWriteOutcome.Done -> outcome.stdout
        is GitWriteOutcome.Failed -> throw unavailable(outcome.failure)
    }

    /** All of stdout, up to [MAX_LISTING_BYTES]. */
    private fun collect(args: List<String>, env: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        var isTooLarge = false
        val result = runner.pipe(root, args, timeoutMillis, env) { buffer, length ->
            if (out.size().toLong() + length > MAX_LISTING_BYTES) {
                isTooLarge = true
                false
            } else {
                out.write(buffer, 0, length)
                true
            }
        }
        if (isTooLarge) throw AreaUnavailableException(UntrackedReason.TOO_LARGE, "git ${args.first()} printed more than $MAX_LISTING_BYTES bytes in $root")
        return when (result) {
            GitStreamResult.Completed -> out.toByteArray()

            GitStreamResult.TimedOut -> throw AreaUnavailableException(UntrackedReason.TIMEOUT, "git ${args.first()} timed out in $root")

            GitStreamResult.Stopped, GitStreamResult.Cancelled, is GitStreamResult.Failed ->
                throw AreaUnavailableException(UntrackedReason.FAILED, "git ${args.first()} failed in $root: ${result.describe()}")
        }
    }

    private fun unavailable(failure: GitFailure) = AreaUnavailableException(
        if (failure.kind == GitFailure.Kind.TIMEOUT) UntrackedReason.TIMEOUT else UntrackedReason.FAILED,
        "git failed in $root: ${failure.kind.id} ${failure.detail.take(MAX_LOGGED_CHARS)}",
    )

    /** Parses `git diff-tree -r -z --raw`: `:<old mode> <new mode> <old id> <new id> <status>` NUL `<path>` NUL. */
    internal fun parseRawDiff(raw: ByteArray): List<AreaChange> {
        val fields = splitNul(raw)
        val changes = mutableListOf<AreaChange>()
        var i = 0
        while (i + 1 < fields.size) {
            val meta = fields[i].removePrefix(":").split(' ')
            val path = fields[i + 1]
            i += 2
            if (meta.size < 5) continue
            val (oldMode, newMode, oldId, newId) = meta
            if (oldMode == GITLINK_MODE || newMode == GITLINK_MODE) continue
            changes += AreaChange(path, fileOf(oldMode, oldId), fileOf(newMode, newId))
        }
        return changes
    }

    private fun fileOf(mode: String, blobId: String): SnapshotFile? = if (mode == ABSENT_MODE) {
        null
    } else {
        SnapshotFile(areaId = id, id = blobId, isExecutable = mode == EXECUTABLE_MODE, isSymlink = mode == SYMLINK_MODE)
    }

    companion object {
        /** `GIT_ATTR_SOURCE` arrived in git 2.40. */
        val MIN_GIT_VERSION = 2 to 40

        private const val NUL = '\u0000'
        private const val ABSENT_MODE = "000000"
        private const val EXECUTABLE_MODE = "100755"
        private const val SYMLINK_MODE = "120000"
        private const val GITLINK_MODE = "160000"
        private const val MAX_LISTING_BYTES = 64L * 1024 * 1024
        private const val MAX_LOGGED_CHARS = 500

        private val ADD_ARGS = listOf(
            "-c", "core.autocrlf=false",
            "-c", "core.safecrlf=false",
            "-c", "advice.addEmbeddedRepo=false",
            "add", "-A", "--ignore-errors", "--pathspec-from-file=-", "--pathspec-file-nul",
        )

        private fun splitNul(bytes: ByteArray): List<String> = String(bytes, Charsets.UTF_8).split(NUL).filter { it.isNotEmpty() }

        private fun GitStreamResult.describe(): String = when (this) {
            is GitStreamResult.Failed -> "${failure.kind.id} ${failure.detail}"
            GitStreamResult.Completed, GitStreamResult.Stopped, GitStreamResult.TimedOut, GitStreamResult.Cancelled -> toString()
        }

        /** Whether `git version` output is at least [MIN_GIT_VERSION]. */
        fun isSupportedVersion(versionOutput: String): Boolean {
            val match = Regex("""(\d+)\.(\d+)""").find(versionOutput) ?: return false
            val major = match.groupValues[1].toInt()
            val minor = match.groupValues[2].toInt()
            return major > MIN_GIT_VERSION.first || (major == MIN_GIT_VERSION.first && minor >= MIN_GIT_VERSION.second)
        }
    }
}
