/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.vcs.VcsBlameLine
import java.nio.file.Path

/** Enough to show a commit before the history list reaches it. */
internal data class GitCommitRef(
    val repoRoot: Path,
    val commitId: String,
    val path: String,
    val previousCommitId: String?,
    val previousPath: String?,
)

/** The commit a blame [line] points at, or null when the line has no commit or path. */
internal fun gitCommitRef(repoRoot: Path?, line: VcsBlameLine): GitCommitRef? {
    val commitId = line.commitId ?: return null
    val path = line.path ?: return null
    return GitCommitRef(repoRoot ?: return null, commitId, path, line.previousCommitId, line.previousPath)
}
