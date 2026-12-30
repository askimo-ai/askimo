/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsRebaseProgress
import io.askimo.core.vcs.VcsRepoOperation
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Reads what git keeps in the git dir about a multi-step operation in progress: which one, and where a rebase stands.
 * Nothing here runs git, and a file that cannot be read counts as missing.
 */
internal object GitOperationFiles {
    const val REBASE_MERGE = "rebase-merge"
    const val REBASE_APPLY = "rebase-apply"
    const val MERGE_HEAD = "MERGE_HEAD"
    const val CHERRY_PICK_HEAD = "CHERRY_PICK_HEAD"
    const val REVERT_HEAD = "REVERT_HEAD"

    /** `HEAD` is in the middle of one of these when its marker exists in the git dir. Rebase comes first: it may leave other markers. */
    private val OPERATION_MARKERS = listOf(
        REBASE_MERGE to VcsRepoOperation.REBASE,
        REBASE_APPLY to VcsRepoOperation.REBASE,
        MERGE_HEAD to VcsRepoOperation.MERGE,
        CHERRY_PICK_HEAD to VcsRepoOperation.CHERRY_PICK,
        REVERT_HEAD to VcsRepoOperation.REVERT,
        "BISECT_LOG" to VcsRepoOperation.BISECT,
    )

    private const val LOCAL_PREFIX = "refs/heads/"
    private const val MAX_FILE_CHARS = 64 * 1024
    private val OBJECT_ID = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

    fun operationIn(gitDir: Path): VcsRepoOperation? = OPERATION_MARKERS.firstOrNull { (marker, _) -> gitDir.resolve(marker).exists() }?.second

    /**
     * Where the rebase in [gitDir] stands; null when none is in progress. The interactive backend (`rebase-merge`) keeps
     * `msgnum` and `end`; the older apply backend and `git am` (`rebase-apply`) keep `next` and `last`, and `git am`
     * leaves `applying`.
     */
    fun rebaseProgress(gitDir: Path): VcsRebaseProgress? {
        val merge = gitDir.resolve(REBASE_MERGE)
        if (merge.isDirectory()) {
            return VcsRebaseProgress(
                step = merge.intIn("msgnum"),
                total = merge.intIn("end"),
                branch = merge.branchIn(),
                stoppedOid = merge.lineIn("stopped-sha")?.takeIf { it.matches(OBJECT_ID) },
                subject = merge.textIn("message").orEmpty().lineSequence().map(String::trim).firstOrNull(String::isNotEmpty),
                hasAutostash = merge.resolve("autostash").isRegularFile(),
            )
        }
        val apply = gitDir.resolve(REBASE_APPLY)
        if (!apply.isDirectory()) return null
        return VcsRebaseProgress(
            step = apply.intIn("next"),
            total = apply.intIn("last"),
            branch = apply.branchIn(),
            stoppedOid = apply.lineIn("original-commit")?.takeIf { it.matches(OBJECT_ID) },
            subject = null,
            hasAutostash = apply.resolve("autostash").isRegularFile(),
            isApplyingPatches = apply.resolve("applying").exists(),
        )
    }

    /** True while a rebase, not `git am`, is in progress: Continue, Skip and Abort run `git rebase`. */
    fun isRebasing(gitDir: Path): Boolean = gitDir.resolve(REBASE_MERGE).isDirectory() ||
        (gitDir.resolve(REBASE_APPLY).isDirectory() && !gitDir.resolve(REBASE_APPLY).resolve("applying").exists())

    fun isMerging(gitDir: Path): Boolean = gitDir.resolve(MERGE_HEAD).exists()

    /** True while a cherry-pick has stopped at a commit: Continue, Skip and Abort run `git cherry-pick`. */
    fun isCherryPicking(gitDir: Path): Boolean = gitDir.resolve(CHERRY_PICK_HEAD).exists()

    /** True while a revert has stopped at a commit: Continue, Skip and Abort run `git revert`. */
    fun isReverting(gitDir: Path): Boolean = gitDir.resolve(REVERT_HEAD).exists()

    private fun Path.textIn(name: String): String? = resolve(name)
        .takeIf { it.isRegularFile() }
        ?.let { file -> runCatching { file.readText() }.getOrNull() }
        ?.take(MAX_FILE_CHARS)

    private fun Path.lineIn(name: String): String? = textIn(name).orEmpty().lineSequence().firstOrNull().orEmpty().trim().takeIf(String::isNotEmpty)

    private fun Path.intIn(name: String): Int? = lineIn(name)?.toIntOrNull()?.takeIf { it >= 0 }

    /** `head-name` is the full ref of the branch, or `detached HEAD`. */
    private fun Path.branchIn(): String? = lineIn("head-name")?.takeIf { it.startsWith(LOCAL_PREFIX) }?.removePrefix(LOCAL_PREFIX)
}
