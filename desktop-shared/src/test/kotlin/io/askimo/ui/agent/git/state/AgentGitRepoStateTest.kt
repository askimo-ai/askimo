/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import io.askimo.core.vcs.VcsRepoResult
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.model.FakeRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@AskimoTestHome
class AgentGitRepoStateTest {

    @Test
    fun `a write's reload waits for the summary load that a later refresh started`(@TempDir tempDir: Path) = runBlocking {
        val repository = FakeRepository(tempDir)
        val gate = CompletableDeferred<Unit>()
        repository.summaryGate = gate

        coroutineScope {
            val state = AgentGitRepoState(repository, tempDir, scope = this)
            val written = state.refresh()
            yield()
            // HEAD moved meanwhile, as after a switch: this load cancels the first one, which never ends.
            val moved = state.refresh()
            yield()
            assertFalse(written.isCompleted)
            gate.complete(Unit)
            written.join()
            assertTrue(state.summary is VcsRepoResult.Ok)
            assertEquals(1, state.summaryVersion)
            moved.join()
        }
    }
}
