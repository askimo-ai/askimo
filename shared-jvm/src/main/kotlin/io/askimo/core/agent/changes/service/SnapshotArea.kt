/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.changes.service

import io.askimo.core.agent.changes.domain.SnapshotFile
import io.askimo.core.agent.changes.domain.UntrackedReason
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

/** The state of an area at one moment; only its own [SnapshotArea] understands it. */
internal interface AreaSnapshot

/** A file that differs between two snapshots of one area. [path] is relative to the area root, with `/`. */
internal data class AreaChange(val path: String, val before: SnapshotFile?, val after: SnapshotFile?)

/**
 * A part of the workspace that is snapshotted one way: a git repository, or a folder copied file by file.
 * Calls block and stop when the calling thread is interrupted. One caller at a time.
 */
internal interface SnapshotArea : AutoCloseable {
    val id: String
    val root: Path

    /** @throws AreaUnavailableException when the area can't be snapshotted. */
    fun snapshot(): AreaSnapshot

    /** @throws AreaUnavailableException when the changes can't be listed. */
    fun diff(from: AreaSnapshot, to: AreaSnapshot): List<AreaChange>

    /** Writes the bytes of [file] to [target]; for a symlink, the bytes of its target path. */
    fun copyTo(file: SnapshotFile, target: Path)

    /** Deletes what the area stored. */
    override fun close()
}

internal class AreaUnavailableException(val reason: UntrackedReason, message: String) : Exception(message)

/** Identifies a file's content the same way for every area, so a restore can check the file is unchanged. */
object FileDigests {
    private const val LINK_PREFIX = "link:"
    private const val BUFFER_BYTES = 64 * 1024

    /**
     * SHA-256 (hex) of a regular file's bytes, the same value as the editor's file fingerprint; `link:<sha>` of a
     * symbolic link's target; `null` when there is no file at [path].
     */
    fun of(path: Path): String? = when {
        Files.isSymbolicLink(path) -> ofLinkTarget(Files.readSymbolicLink(path).toString().toByteArray(Charsets.UTF_8))
        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) -> sha256(path)
        else -> null
    }

    /** The digest of a symbolic link whose target path has [targetBytes]. */
    fun ofLinkTarget(targetBytes: ByteArray): String = LINK_PREFIX + sha256(targetBytes)

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHexString()
    }
}
