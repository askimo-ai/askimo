/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.core.run.RunTarget
import io.askimo.ui.agent.run.model.AgentEditorSelection

/** [offset] is the caret's offset in the text, and [runTarget] what Run at Caret runs there; null when nothing can run. */
internal data class AgentEditorCursor(
    val path: String,
    val line: Int,
    val column: Int,
    val selection: AgentEditorSelection? = null,
    val offset: Int = 0,
    val runTarget: RunTarget? = null,
)

internal fun agentEditorLineNumber(input: String, lineCount: Int): Int? = input.toIntOrNull()?.takeIf { it in 1..lineCount }
