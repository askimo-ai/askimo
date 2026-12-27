/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.core.agent.domain.Workspace

/** A saved workspace and whether its folder still exists. */
internal data class WorkspaceEntry(val workspace: Workspace, val isDirectory: Boolean)
