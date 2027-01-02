/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.changes.service

import io.askimo.core.agent.changes.domain.SnapshotFile
import io.askimo.core.agent.changes.domain.UntrackedReason
import io.askimo.core.config.AgentChangesConfig
import io.askimo.core.logging.logger
import io.askimo.core.search.workspace.WorkspaceIgnoredDirectories
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermission
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Snapshots a folder that is not in a git repository by copying its files into a content-addressed store
 * (one copy per distinct content). A file whose size and modification time are unchanged since the last
 * snapshot is not read again.
 *
 * Folders in [WorkspaceIgnoredDirectories] and [excluded] are skipped, as are files over
 * [AgentChangesConfig.maxCopyFileBytes]. More than [AgentChangesConfig.maxCopyFiles] files or
 * [AgentChangesConfig.maxCopyTotalBytes] bytes makes the area unavailable.
 */
internal class CopySnapshotArea(
    override val id: String,
    override val root: Path,
    excluded: Set<Path>,
    private val storeDir: Path,
    private val limits: () -> AgentChangesConfig,
) : SnapshotArea {
    private val log = logger<CopySnapshotArea>()

    /** Folders left out, such as git repositories that have their own area; updated when new ones appear. */
    @Volatile
    var excluded: Set<Path> = excluded

    internal data class Entry(
        val size: Long,
        val modified: FileTime,
        val digest: String,
        val isExecutable: Boolean,
        val isSymlink: Boolean,
    )

    internal class Manifest(val entries: Map<String, Entry>) : AreaSnapshot

    private var previous: Map<String, Entry> = emptyMap()

    override fun snapshot(): AreaSnapshot {
        val config = limits()
        val entries = HashMap<String, Entry>()
        var totalBytes = 0L
        Files.createDirectories(storeDir)
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Snapshot cancelled")
                    if (dir == root) return FileVisitResult.CONTINUE
                    val isSkipped = WorkspaceIgnoredDirectories.contains(dir.fileName.toString()) || dir in excluded
                    return if (isSkipped) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!attrs.isRegularFile && !attrs.isSymbolicLink) return FileVisitResult.CONTINUE
                    if (attrs.isRegularFile && attrs.size() > config.maxCopyFileBytes) return FileVisitResult.CONTINUE
                    if (entries.size >= config.maxCopyFiles) {
                        throw AreaUnavailableException(UntrackedReason.TOO_LARGE, "More than ${config.maxCopyFiles} files in $root")
                    }
                    totalBytes += attrs.size()
                    if (totalBytes > config.maxCopyTotalBytes) {
                        throw AreaUnavailableException(UntrackedReason.TOO_LARGE, "More than ${config.maxCopyTotalBytes} bytes in $root")
                    }
                    val path = root.relativize(file).invariantSeparatorsPathString
                    entries[path] = entryOf(file, attrs, previous[path])
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    log.debug("[agent-changes] skipping unreadable {}: {}", file, exc.message)
                    return FileVisitResult.CONTINUE
                }
            },
        )
        previous = entries
        return Manifest(entries)
    }

    override fun diff(from: AreaSnapshot, to: AreaSnapshot): List<AreaChange> {
        val before = (from as Manifest).entries
        val after = (to as Manifest).entries
        return (before.keys + after.keys).sorted().mapNotNull { path ->
            val old = before[path]
            val new = after[path]
            if (old != null && new != null && old.digest == new.digest && old.isExecutable == new.isExecutable && old.isSymlink == new.isSymlink) {
                null
            } else {
                AreaChange(path, old?.let(::fileOf), new?.let(::fileOf))
            }
        }
    }

    override fun copyTo(file: SnapshotFile, target: Path) {
        check(file.areaId == id) { "File belongs to area ${file.areaId}, not $id" }
        Files.copy(storedPath(file.id), target, StandardCopyOption.REPLACE_EXISTING)
    }

    override fun close() {
        val _ = runCatching { storeDir.toFile().deleteRecursively() }
            .onFailure { log.warn("[agent-changes] could not delete {}", storeDir, it) }
    }

    private fun fileOf(entry: Entry) = SnapshotFile(areaId = id, id = entry.digest, isExecutable = entry.isExecutable, isSymlink = entry.isSymlink)

    private fun entryOf(file: Path, attrs: BasicFileAttributes, previous: Entry?): Entry {
        val isExecutable = !attrs.isSymbolicLink && isExecutable(file)
        val modified = attrs.lastModifiedTime()
        if (previous != null && previous.size == attrs.size() && previous.modified == modified && previous.isSymlink == attrs.isSymbolicLink) {
            return previous.copy(isExecutable = isExecutable)
        }
        val digest = if (attrs.isSymbolicLink) {
            store(Files.readSymbolicLink(file).toString().toByteArray(Charsets.UTF_8))
        } else {
            store(file)
        }
        return Entry(attrs.size(), modified, digest, isExecutable, attrs.isSymbolicLink)
    }

    private fun store(bytes: ByteArray): String {
        val digest = FileDigests.sha256(bytes)
        val target = storedPath(digest)
        if (!Files.exists(target)) {
            Files.createDirectories(target.parent)
            val temporary = Files.createTempFile(storeDir, "copy", ".tmp")
            Files.write(temporary, bytes)
            moveIntoStore(temporary, target)
        }
        return digest
    }

    /** Copies [file] into the store while hashing it, so it is read once. */
    private fun store(file: Path): String {
        val temporary = Files.createTempFile(storeDir, "copy", ".tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(Files.newOutputStream(temporary), digest).use { output ->
                Files.copy(file, output)
            }
            val hex = digest.digest().toHexString()
            val target = storedPath(hex)
            Files.createDirectories(target.parent)
            if (!Files.exists(target)) moveIntoStore(temporary, target)
            return hex
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun moveIntoStore(temporary: Path, target: Path) {
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: FileAlreadyExistsException) {
            Files.deleteIfExists(temporary)
        }
    }

    private fun storedPath(digest: String): Path = storeDir.resolve(digest.take(2)).resolve(digest)

    private fun isExecutable(file: Path): Boolean = try {
        PosixFilePermission.OWNER_EXECUTE in Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS)
    } catch (_: UnsupportedOperationException) {
        false
    }
}
