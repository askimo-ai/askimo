/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.workspace

import io.askimo.core.agent.domain.Workspace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App-wide signal for the workspace the user is currently working in, set by the Agent view. */
object ActiveWorkspace {
    private val current = MutableStateFlow<Workspace?>(null)

    val workspace: StateFlow<Workspace?> = current.asStateFlow()

    fun update(workspace: Workspace) {
        current.value = workspace
    }
}
