/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import io.askimo.core.util.AskimoHome
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.isDirectory

/** The root the file-system tools may touch and the directory relative paths resolve against. */
internal object FsPathGuard {
    var allowedRoot: Path = AskimoHome.userHome().toAbsolutePath().normalize()
        private set
    var cwd: Path = Paths.get("").toAbsolutePath().normalize()
        private set

    fun setRoot(root: Path) {
        allowedRoot = root.toAbsolutePath().normalize()
        cwd = root.toAbsolutePath().normalize()
    }

    private fun expandHome(raw: String): Path = AskimoHome.expandTilde(raw)

    private fun normalizeUnderRoot(raw: String): Path {
        val p0 = expandHome(raw)
        val abs = if (p0.isAbsolute) p0 else cwd.resolve(p0)
        val norm = abs.normalize().toAbsolutePath()
        require(norm.startsWith(allowedRoot)) { "Path escapes allowed root: $norm" }
        return norm
    }

    /**
     * Resolve "~" and relative paths (relative to CWD), normalize, and ensure under allowedRoot.
     * @param raw The user-supplied path; may start with `~` or be relative to the current working directory
     * @param requireExists if true, validates that the path exists and is readable (for read operations)
     */
    fun resolveAndGuard(raw: String, requireExists: Boolean = true): Path {
        val norm = normalizeUnderRoot(raw)
        if (requireExists) {
            require(Files.exists(norm)) { "Path not found: $norm" }
            require(Files.isReadable(norm)) { "Path not readable: $norm" }
        }
        return norm
    }

    fun safeDir(raw: String): Path {
        val dir = resolveAndGuard(raw)
        require(dir.isDirectory()) { "Not a directory: $raw" }
        return dir
    }

    /** The directory a command runs in: [raw] guarded like other paths, or the current directory. */
    fun resolveWorkingDirectory(raw: String?): Path {
        if (raw == null) return cwd
        val norm = normalizeUnderRoot(raw)
        require(Files.exists(norm) && norm.isDirectory()) { "Directory not found: $norm" }
        return norm
    }
}
