/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.UnifiedLineDiff

internal sealed interface AgentGitFileDiff {
    val lineChanges: List<LineChange>

    data class Ready(
        val baseline: String,
        val current: String,
        val result: UnifiedLineDiff,
    ) : AgentGitFileDiff {
        override val lineChanges: List<LineChange> get() = result.changes
    }

    data class NotTracked(
        override val lineChanges: List<LineChange>,
    ) : AgentGitFileDiff

    data object Loading : AgentGitFileDiff {
        override val lineChanges: List<LineChange> = emptyList()
    }

    data object NoChanges : AgentGitFileDiff {
        override val lineChanges: List<LineChange> = emptyList()
    }

    data object TooLarge : AgentGitFileDiff {
        override val lineChanges: List<LineChange> = emptyList()
    }

    data object Binary : AgentGitFileDiff {
        override val lineChanges: List<LineChange> = emptyList()
    }

    data object Unavailable : AgentGitFileDiff {
        override val lineChanges: List<LineChange> = emptyList()
    }
}
