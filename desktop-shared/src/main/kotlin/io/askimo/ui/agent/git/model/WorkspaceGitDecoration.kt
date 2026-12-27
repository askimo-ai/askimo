/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo

/** Git decoration for one file-tree row; all fields null/false means "nothing to show". */
internal data class WorkspaceGitDecoration(
    val status: VcsFileStatus? = null,
    val hasFolderChanges: Boolean = false,
    val repo: VcsRepoInfo? = null,
) {
    val isEmpty: Boolean get() = status == null && !hasFolderChanges && repo == null

    companion object {
        val NONE = WorkspaceGitDecoration()
    }
}
