/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.service

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

private const val READ_BUFFER_BYTES = 8 * 1024

/**
 * Byte-level reads and guarded writes of workspace text files, shared by editor documents and
 * Replace in Files. Text is returned exactly as stored: line endings and a leading BOM are kept.
 */
object AgentWorkspaceFileIO {
    private const val MISSING_FINGERPRINT = "missing"

    sealed interface Read {
        /** Identifies the file's current contents; equal fingerprints mean unchanged contents. */
        val fingerprint: String
    }

    /** A UTF-8 text file; [text] is the strict decoding of its bytes. */
    class Text(override val fingerprint: String, val text: String) : Read

    /** A file that can't be edited as text; [problem] says why. */
    class Unavailable(override val fingerprint: String, val problem: String) : Read

    sealed interface WriteResult {
        data class Written(val fingerprint: String) : WriteResult

        /** The file no longer matched the expected fingerprint, so nothing was written. */
        data class Changed(val current: Read) : WriteResult
    }

    fun read(path: Path, maxBytes: Long): Read {
        if (!Files.exists(path)) return Unavailable(MISSING_FINGERPRINT, "File not found")

        val size = Files.size(path)
        if (size > maxBytes) {
            return Unavailable(largeFingerprint(size, path), "File is too large to edit")
        }

        val bytes = Files.newInputStream(path).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(READ_BUFFER_BYTES)
            while (true) {
                val remaining = maxBytes - output.size()
                val requested = if (remaining >= buffer.size) buffer.size else (remaining + 1).coerceAtLeast(1).toInt()
                val count = input.read(buffer, 0, requested)
                if (count < 0) break
                output.write(buffer, 0, count)
                if (output.size().toLong() > maxBytes) {
                    return Unavailable(largeFingerprint(Files.size(path), path), "File is too large to edit")
                }
            }
            output.toByteArray()
        }
        val fingerprint = bytes.sha256()
        if (bytes.any { it == 0.toByte() }) return Unavailable(fingerprint, "Binary file")

        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return Unavailable(fingerprint, "File is not UTF-8 text")
        }
        return Text(fingerprint, text)
    }

    /**
     * Replaces [path]'s contents with [bytes] only if they still have [expectedFingerprint]. Writes a
     * temporary file next to it, copies the POSIX permissions, re-checks, then moves it into place,
     * so a failure never leaves a partly written file.
     */
    fun writeIfUnchanged(
        path: Path,
        expectedFingerprint: String,
        bytes: ByteArray,
        maxBytes: Long,
    ): WriteResult {
        val current = read(path, maxBytes)
        if (current.fingerprint != expectedFingerprint) return WriteResult.Changed(current)

        val parent = path.parent ?: error("File has no parent directory")
        val temporary = Files.createTempFile(parent, ".${path.fileName}.", ".askimo-tmp")
        try {
            Files.write(temporary, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
            val permissions = if (Files.exists(path)) {
                try {
                    Files.getPosixFilePermissions(path)
                } catch (_: UnsupportedOperationException) {
                    null
                }
            } else {
                null
            }
            if (permissions != null) Files.setPosixFilePermissions(temporary, permissions)

            val beforeCommit = read(path, maxBytes)
            if (beforeCommit.fingerprint != expectedFingerprint) return WriteResult.Changed(beforeCommit)

            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
            }

            return WriteResult.Written(
                if (bytes.size > maxBytes) largeFingerprint(bytes.size.toLong(), path) else bytes.sha256(),
            )
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun largeFingerprint(size: Long, path: Path) = "large:$size:${Files.getLastModifiedTime(path)}"

    private fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256")
        .digest(this)
        .toHexString()
}
