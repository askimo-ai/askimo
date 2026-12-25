/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.vcs.VcsBaseline
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineDiff
import io.askimo.core.vcs.diff.UnifiedLineDiff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Path

private const val DIFF_DEBOUNCE_MILLIS = 300L
private val log = currentFileLogger()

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

@Composable
internal fun rememberGitFileDiff(
    vcs: WorkspaceVcsStatusProvider,
    snapshot: VcsStatusSnapshot,
    path: String,
    displayPath: String,
    text: String,
    isDirty: Boolean,
): AgentGitFileDiff {
    val file = remember(path) { Path.of(path).toAbsolutePath().normalize() }
    val status = snapshot.statusOf(file)
    val repoHead = snapshot.repos.entries
        .filter { file.startsWith(it.key) }
        .maxByOrNull { it.key.nameCount }
        ?.value
        ?.headOid
    val shouldLoad = isDirty || status != null
    val loadKey = BaselineLoadKey(shouldLoad, status, repoHead)
    var baselineState by remember(vcs, file) { mutableStateOf<BaselineState?>(null) }

    LaunchedEffect(vcs, file, loadKey) {
        if (!shouldLoad) {
            baselineState = null
            return@LaunchedEffect
        }
        val maxBytes = (AppConfig.editor.maxEditableFileSizeKb.toLong() * 1024L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val baseline = vcs.baselineContent(file, maxBytes)
        baselineState = BaselineState(loadKey, baseline)
    }

    var diffState by remember(vcs, file) { mutableStateOf<AgentGitFileDiff>(AgentGitFileDiff.Loading) }
    LaunchedEffect(vcs, file, loadKey, baselineState, text, displayPath) {
        if (!shouldLoad) {
            diffState = AgentGitFileDiff.NoChanges
            return@LaunchedEffect
        }
        val baseline = baselineState?.takeIf { it.key == loadKey }?.baseline
        if (baseline == null) {
            diffState = AgentGitFileDiff.Loading
            return@LaunchedEffect
        }

        delay(DIFF_DEBOUNCE_MILLIS)
        val startedAt = System.nanoTime()
        diffState = when (baseline) {
            is VcsBaseline.Text -> {
                val limits = AppConfig.gitDiff
                val result = withContext(Dispatchers.Default) {
                    LineDiff.computeUnified(
                        baseline = baseline.content,
                        current = text,
                        oldFileName = "a/$displayPath",
                        newFileName = "b/$displayPath",
                        maxPatchChars = limits.maxPatchBytes,
                        maxPatchLines = limits.maxPatchLines,
                        maxEdits = limits.maxEditSteps,
                    )
                }
                if (result == null) {
                    AgentGitFileDiff.TooLarge
                } else if (result.changes.isEmpty()) {
                    AgentGitFileDiff.NoChanges
                } else {
                    AgentGitFileDiff.Ready(baseline.content, text, result)
                }
            }

            VcsBaseline.NotTracked -> AgentGitFileDiff.NotTracked(
                withContext(Dispatchers.Default) { LineDiff.allAdded(text) },
            )

            VcsBaseline.TooLarge -> AgentGitFileDiff.TooLarge

            VcsBaseline.Binary -> AgentGitFileDiff.Binary

            VcsBaseline.Unavailable -> AgentGitFileDiff.Unavailable
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        log.debug("[git-diff] diff for {} computed in {} ms", file, elapsedMs)
    }

    return diffState
}

private data class BaselineLoadKey(
    val shouldLoad: Boolean,
    val status: VcsFileStatus?,
    val headOid: String?,
)

private data class BaselineState(
    val key: BaselineLoadKey,
    val baseline: VcsBaseline,
)
