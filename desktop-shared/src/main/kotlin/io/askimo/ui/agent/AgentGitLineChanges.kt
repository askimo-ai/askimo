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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Path

private const val DIFF_DEBOUNCE_MILLIS = 300L
private val log = currentFileLogger()

@Composable
internal fun rememberGitLineChanges(
    vcs: WorkspaceVcsStatusProvider,
    snapshot: VcsStatusSnapshot,
    path: String,
    text: String,
    isDirty: Boolean,
): List<LineChange> {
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

    var lineChanges by remember(vcs, file) { mutableStateOf(emptyList<LineChange>()) }
    LaunchedEffect(vcs, file, loadKey, baselineState, text) {
        val baseline = baselineState?.takeIf { it.key == loadKey }?.baseline
        if (!shouldLoad || baseline == null) {
            lineChanges = emptyList()
            return@LaunchedEffect
        }

        delay(DIFF_DEBOUNCE_MILLIS)
        val startedAt = System.nanoTime()
        val result = withContext(Dispatchers.Default) {
            when (baseline) {
                is VcsBaseline.Text -> LineDiff.compute(baseline.content, text)
                VcsBaseline.NotTracked -> LineDiff.allAdded(text)
                VcsBaseline.TooLarge, VcsBaseline.Binary, VcsBaseline.Unavailable -> emptyList()
            }
        }
        lineChanges = result ?: emptyList()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        log.debug(
            "[git-diff] diff for {}: {} change(s){} in {} ms",
            file,
            result?.size ?: 0,
            if (result == null) " (line limit exceeded)" else "",
            elapsedMs,
        )
    }

    return lineChanges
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
