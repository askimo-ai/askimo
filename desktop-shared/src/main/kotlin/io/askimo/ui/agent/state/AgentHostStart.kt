/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.core.agent.domain.Workspace

/** What an Agent host shows when it is created. */
sealed interface AgentHostStart {
    /** The most recently used workspace (the main window's Agent view). */
    data object LastUsed : AgentHostStart

    /** No workspace: the "Open a workspace" empty state. */
    data object Empty : AgentHostStart

    /** An explicit workspace (Agent windows opened for a workspace). */
    data class Open(val workspace: Workspace) : AgentHostStart
}
