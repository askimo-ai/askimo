/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.ui.agent.run.model.AgentEditorSelection

internal data class AgentEditorCursor(
    val path: String,
    val line: Int,
    val column: Int,
    val selection: AgentEditorSelection? = null,
)

internal fun agentEditorLineNumber(input: String, lineCount: Int): Int? = input.toIntOrNull()?.takeIf { it in 1..lineCount }
