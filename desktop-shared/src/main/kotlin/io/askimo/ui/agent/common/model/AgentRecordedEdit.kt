/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import io.askimo.core.search.workspace.TextEdit

/**
 * A change made to a document outside its editor, such as Replace in Files. The editor shows it
 * as one undo step instead of resetting its history. [edits] index into [before].
 */
internal class AgentRecordedEdit(
    val before: String,
    val after: String,
    val edits: List<TextEdit>,
)
