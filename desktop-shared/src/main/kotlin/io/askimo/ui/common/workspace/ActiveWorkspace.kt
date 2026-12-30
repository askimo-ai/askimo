/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import io.askimo.core.agent.domain.Workspace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The workspace one Agent host (the main window's Agent view or an Agent window) is working in,
 * set by its Agent view and read by that host's terminal and Quick Runs. Null while none is open.
 */
@Stable
class ActiveWorkspace(initial: Workspace? = null) {
    private val current = MutableStateFlow(initial)

    val workspace: StateFlow<Workspace?> = current.asStateFlow()

    fun update(workspace: Workspace?) {
        current.value = workspace
    }
}

@Composable
fun rememberActiveWorkspace(): ActiveWorkspace = remember { ActiveWorkspace() }
