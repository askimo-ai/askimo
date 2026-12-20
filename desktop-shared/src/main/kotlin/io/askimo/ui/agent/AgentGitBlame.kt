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
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import kotlinx.coroutines.delay
import java.nio.file.Path

private const val BLAME_DEBOUNCE_MILLIS = 500L

@Composable
internal fun rememberGitBlame(
    vcs: WorkspaceVcsStatusProvider,
    snapshot: VcsStatusSnapshot,
    path: String,
    contents: String,
    enabled: Boolean,
): VcsBlame? {
    val file = remember(path) { Path.of(path).toAbsolutePath().normalize() }
    val headOid = snapshot.repos.entries
        .filter { file.startsWith(it.key) }
        .maxByOrNull { it.key.nameCount }
        ?.value
        ?.headOid
    var blame by remember(vcs, file) { mutableStateOf<VcsBlame?>(null) }

    LaunchedEffect(vcs, file, contents, enabled, headOid) {
        if (!enabled) {
            blame = null
            return@LaunchedEffect
        }
        blame = null
        delay(BLAME_DEBOUNCE_MILLIS)
        val maxBytes = (AppConfig.editor.maxEditableFileSizeKb.toLong() * 1024L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        blame = vcs.blame(file, contents, maxBytes)
    }

    return blame
}
