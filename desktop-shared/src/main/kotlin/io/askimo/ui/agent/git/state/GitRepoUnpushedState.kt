/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.vcs.VcsLogEvent
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.WorkspaceVcsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.nio.file.Path

/** The most unpushed commits [GitRepoUnpushedState] marks; a branch further ahead leaves its older ones unmarked. */
internal const val GIT_MAX_UNPUSHED_MARKS = 1000

/**
 * The ids of the checked-out branch's commits that are not on its upstream yet, like `git log <upstream>..HEAD`, for
 * the ↑ marks in History. They load once for each `HEAD` and upstream. Loads run in [scope]; when the dialog closes,
 * the scope is cancelled, which stops git.
 */
@Stable
internal class GitRepoUnpushedState(
    private val repository: WorkspaceVcsRepository,
    val repoRoot: Path,
    private val scope: CoroutineScope,
) {
    /** Empty while they load, and without an upstream or commits to push. */
    var ids by mutableStateOf<Set<String>>(emptySet())
        private set

    private var shown: Pair<String, String>? = null
    private var generation = 0
    private var job: Job? = null

    /** Lists the commits of [head] that [upstreamOid] does not have, [ahead] of them as the summary counts. */
    fun show(head: String?, upstreamOid: String?, ahead: Int?) {
        val key = if (head != null && upstreamOid != null && ahead != null && ahead > 0) head to upstreamOid else null
        if (key == shown) return
        shown = key
        val current = ++generation
        job?.cancel()
        ids = emptySet()
        if (key == null || ahead == null) return
        val query = VcsLogQuery(repoRoot, include = key.first, exclude = key.second, folder = null)
        job = scope.launch {
            val found = HashSet<String>()
            repository.log(query, skip = 0, limit = minOf(ahead, GIT_MAX_UNPUSHED_MARKS)).collect { event ->
                if (event is VcsLogEvent.Commits) event.commits.mapTo(found) { it.id }
            }
            if (current == generation) ids = found
        }
    }
}
