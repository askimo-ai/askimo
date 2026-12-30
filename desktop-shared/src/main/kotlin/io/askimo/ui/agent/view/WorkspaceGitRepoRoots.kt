/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import io.askimo.core.vcs.WorkspaceVcsRepository
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import java.nio.file.Path

/**
 * The workspace's repositories from [repository] (see [WorkspaceVcsRepository.repoRoots]), empty until the first scan
 * ends. They are listed again for a new [repository] (a workspace opened, or Git status turned on), when [refreshKey]
 * changes, and when the window regains focus, so repositories cloned or removed meanwhile show.
 */
@Composable
internal fun rememberWorkspaceGitRepoRoots(repository: WorkspaceVcsRepository, refreshKey: Any?): List<Path> {
    var roots by remember(repository) { mutableStateOf(emptyList<Path>()) }
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(repository, refreshKey) {
        roots = repository.repoRoots()
        snapshotFlow { windowInfo.isWindowFocused }
            .drop(1)
            .filter { it }
            .collect { roots = repository.repoRoots() }
    }
    return roots
}
