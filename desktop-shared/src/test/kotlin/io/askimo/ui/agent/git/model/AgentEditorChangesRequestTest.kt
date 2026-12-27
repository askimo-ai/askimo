/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.vcs.diff.UnifiedLineDiff
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AgentEditorChangesRequestTest {

    private fun ready(current: String, patch: String = "@@ -1 +1 @@\n-a\n+b\n") = AgentGitFileDiff.Ready(
        baseline = "a\n",
        current = current,
        result = UnifiedLineDiff(changes = emptyList(), patch = patch),
    )

    @Test
    fun `waits until the document and the diff of its current text are loaded`() {
        assertEquals(AgentGitChangesOutcome.WAIT, agentGitChangesOutcome(ready("b\n"), isLoaded = false, text = "b\n"))
        assertEquals(AgentGitChangesOutcome.WAIT, agentGitChangesOutcome(AgentGitFileDiff.Loading, isLoaded = true, text = "b\n"))
        // Also what a just-opened file shows before Git reports its status.
        assertEquals(AgentGitChangesOutcome.WAIT, agentGitChangesOutcome(AgentGitFileDiff.NoChanges, isLoaded = true, text = "b\n"))
        // A diff of older text is kept while the new text is diffed.
        assertEquals(AgentGitChangesOutcome.WAIT, agentGitChangesOutcome(ready("old\n"), isLoaded = true, text = "b\n"))
    }

    @Test
    fun `opens for a diff of the current text and gives up when there is nothing to compare`() {
        assertEquals(AgentGitChangesOutcome.OPEN, agentGitChangesOutcome(ready("b\n"), isLoaded = true, text = "b\n"))
        assertEquals(AgentGitChangesOutcome.NONE, agentGitChangesOutcome(ready("b\n", patch = ""), isLoaded = true, text = "b\n"))
        assertEquals(AgentGitChangesOutcome.NONE, agentGitChangesOutcome(AgentGitFileDiff.NotTracked(emptyList()), isLoaded = true, text = "b\n"))
        assertEquals(AgentGitChangesOutcome.NONE, agentGitChangesOutcome(AgentGitFileDiff.Unavailable, isLoaded = true, text = "b\n"))
    }
}
