/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import io.askimo.core.logging.currentFileLogger
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private val log = currentFileLogger()

/** Larger files are not read for markers: Mark Resolved then asks nothing. */
private const val MAX_MARKER_FILE_BYTES = 10L * 1024 * 1024

/** A zero byte in this many first bytes makes a file binary, as git decides. */
private const val BINARY_CHECK_BYTES = 8 * 1024

private val MARKER_PREFIXES = listOf("<<<<<<< ", ">>>>>>> ")

/**
 * Whether the file at [file] still has a conflict marker that git wrote (R18): a line that starts with `<<<<<<< ` or
 * `>>>>>>> `. A file that is missing (deleted on one side), binary, larger than 10 MB or cannot be read has none.
 */
internal fun gitConflictMarkersIn(file: Path): Boolean = try {
    when {
        !Files.isRegularFile(file) -> false

        Files.size(file) > MAX_MARKER_FILE_BYTES -> false

        else -> {
            val bytes = Files.readAllBytes(file)
            val isBinary = (0 until minOf(bytes.size, BINARY_CHECK_BYTES)).any { bytes[it] == 0.toByte() }
            !isBinary && String(bytes, Charsets.UTF_8).lineSequence().any { line -> MARKER_PREFIXES.any(line::startsWith) }
        }
    }
} catch (e: IOException) {
    log.error("[git-write] could not read {} for conflict markers", file, e)
    false
}
