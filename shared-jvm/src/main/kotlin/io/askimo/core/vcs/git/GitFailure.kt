/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

internal sealed interface GitOutcome {
    data class Success(val output: String) : GitOutcome

    data class Failure(val failure: GitFailure) : GitOutcome
}

internal sealed interface GitBlobOutcome {
    class Content(val bytes: ByteArray) : GitBlobOutcome

    data object NotInHead : GitBlobOutcome

    data object TooLarge : GitBlobOutcome

    data class Failed(val failure: GitFailure) : GitBlobOutcome
}

internal sealed interface GitBlameOutcome {
    data class Content(val output: String) : GitBlameOutcome

    data object NotInHead : GitBlameOutcome

    data object TooLarge : GitBlameOutcome

    data class Failed(val failure: GitFailure) : GitBlameOutcome
}

internal data class GitFailure(val kind: Kind, val detail: String) {
    /** Whether git ran and exited with [code]. */
    fun isExit(code: Int): Boolean = kind == Kind.EXIT_NONZERO && detail.startsWith("exit $code:")

    enum class Kind(val id: String, val hint: String) {
        GIT_NOT_FOUND("git_not_found", "Install git or add it to PATH."),
        XCODE_TOOLS(
            "xcode_tools",
            "Check DEVELOPER_DIR and `xcode-select -p`, or install the Command Line Tools with `xcode-select --install`.",
        ),
        UNSAFE_REPOSITORY(
            "unsafe_repository",
            "Git refused this repository's ownership; review Git's safe.directory setting.",
        ),
        TIMEOUT("timeout", "The repository may be large; consider raising gitStatus.commandTimeoutMillis."),
        EXIT_NONZERO("exit_nonzero", "Run the logged git command in a terminal to see the full error."),
        START_FAILED("start_failed", "The git process could not start."),
        CRASHED("crashed", "An unexpected error occurred while reading git output."),
        CANCELLED("cancelled", ""),
    }

    companion object {
        fun fromStderr(exitCode: Int, stderr: String): GitFailure {
            val normalized = stderr.lowercase()
            val kind = when {
                "xcrun: error" in normalized || "developer_dir" in normalized || "xcode-select" in normalized -> Kind.XCODE_TOOLS
                "dubious ownership" in normalized -> Kind.UNSAFE_REPOSITORY
                else -> Kind.EXIT_NONZERO
            }
            return GitFailure(kind, "exit $exitCode: $stderr")
        }
    }
}
