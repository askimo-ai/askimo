/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalAction
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentApprovalRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class AgentApprovalQueueTest {

    /** A request whose decision the test can read back. */
    private class RecordedRequest(requestId: String) {
        var decision: String? = null
            private set

        val request = AgentApprovalRequest(
            requestId = requestId,
            agentName = "Agent",
            toolName = "edit",
            detail = null,
            actions = listOf(
                AgentApprovalAction("allow", "agents.approval.allow", AgentApprovalEffect.ALLOW),
                AgentApprovalAction("deny", "agents.approval.deny", AgentApprovalEffect.DENY),
            ),
            onResolve = { decision = it },
        )
    }

    @Test
    fun `a request nobody answers is denied when the agent timeout ends`() = runTest {
        val queue = queue(backgroundScope)
        val edit = RecordedRequest("edit-1")

        queue.enqueue(turnId = 1, edit.request)
        advanceTimeBy(AGENT_APPROVAL_TIMEOUT - 1.milliseconds)
        assertNull(edit.decision)
        assertEquals(listOf("edit-1"), queue.pending.map { it.requestId })

        advanceTimeBy(2.milliseconds)
        assertEquals("deny", edit.decision)
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `an answered request reaches the agent and stops its timeout`() = runTest {
        val queue = queue(backgroundScope)
        val edit = RecordedRequest("edit-1")
        queue.enqueue(turnId = 1, edit.request)
        runCurrent()

        queue.resolve("edit-1", "allow")
        advanceTimeBy(AGENT_APPROVAL_TIMEOUT * 2)

        assertEquals("allow", edit.decision)
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `a request for a turn that is no longer active is denied without a card`() = runTest {
        val queue = queue(backgroundScope, activeTurn = 2)
        val stale = RecordedRequest("edit-1")

        queue.enqueue(turnId = 1, stale.request)
        runCurrent()

        assertEquals("deny", stale.decision)
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `a repeated request id is denied and the first card stays`() = runTest {
        val queue = queue(backgroundScope)
        val first = RecordedRequest("edit-1")
        val repeated = RecordedRequest("edit-1")

        queue.enqueue(turnId = 1, first.request)
        runCurrent()
        queue.enqueue(turnId = 1, repeated.request)
        runCurrent()

        assertEquals("deny", repeated.decision)
        assertNull(first.decision)
        assertEquals(listOf(first.request), queue.pending)
    }

    @Test
    fun `ending a turn denies only that turn's requests`() = runTest {
        val queue = queue(backgroundScope, activeTurn = null)
        val earlier = RecordedRequest("edit-1")
        val later = RecordedRequest("edit-2")
        queue.enqueue(turnId = 1, earlier.request)
        queue.enqueue(turnId = 2, later.request)
        runCurrent()

        queue.denyTurn(1)

        assertEquals("deny", earlier.decision)
        assertNull(later.decision)
        assertEquals(listOf(later.request), queue.pending)
    }

    @Test
    fun `a request the agent already withdrew is removed when answered`() = runTest {
        val queue = queue(backgroundScope)
        val withdrawn = RecordedRequest("edit-1")
        queue.enqueue(turnId = 1, withdrawn.request)
        runCurrent()
        withdrawn.request.resolve("deny")

        queue.resolve("edit-1", "allow")
        runCurrent()

        assertEquals("deny", withdrawn.decision)
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `closing denies every waiting request`() = runTest {
        val queue = queue(backgroundScope)
        val edit = RecordedRequest("edit-1")
        queue.enqueue(turnId = 1, edit.request)
        runCurrent()

        queue.close()

        assertEquals("deny", edit.decision)
        assertTrue(queue.pending.isEmpty())
    }

    /** [activeTurn] `null` means every turn is active. */
    private fun queue(scope: CoroutineScope, activeTurn: Long? = 1) = AgentApprovalQueue(
        scope = scope,
        timeout = AGENT_APPROVAL_TIMEOUT,
        isTurnActive = { turnId -> activeTurn == null || turnId == activeTurn },
        gateLogId = { 0 },
    )
}
