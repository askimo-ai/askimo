/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.model

import io.askimo.core.search.workspace.SearchMode
import io.askimo.core.search.workspace.WorkspaceReplaceEdits
import io.askimo.core.search.workspace.WorkspaceSearchPatterns
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WorkspaceReplaceDiffRowTest {

    @Test
    fun `diff rows show changed lines with context and gaps`() {
        val text = "\uFEFFa needle\r\nb\nc\nd\ne\nf\ng\nh needle\n"
        val pattern = WorkspaceSearchPatterns.compile("needle", SearchMode.LITERAL, caseSensitive = false, wholeWord = false)

        val rows = diffRows(text, WorkspaceReplaceEdits.plan(text, pattern, "pin", SearchMode.LITERAL), contextLines = 1)

        assertEquals(
            listOf(
                WorkspaceReplaceDiffRow.Line(1, "a needle", "a pin", listOf(2 until 8), listOf(2 until 5)),
                WorkspaceReplaceDiffRow.Line(2, "b", "b", emptyList(), emptyList()),
                WorkspaceReplaceDiffRow.Gap(4),
                WorkspaceReplaceDiffRow.Line(7, "g", "g", emptyList(), emptyList()),
                WorkspaceReplaceDiffRow.Line(8, "h needle", "h pin", listOf(2 until 8), listOf(2 until 5)),
            ),
            rows,
        )
    }
}
