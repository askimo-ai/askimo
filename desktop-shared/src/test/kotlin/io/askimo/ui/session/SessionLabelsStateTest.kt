/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@AskimoTestHome
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLabelsStateTest {
    private val service = mock<ChatSessionService>()
    private val urgent = Label(id = "l1", name = "Urgent", color = "#FF0000")
    private val later = Label(id = "l2", name = "Later", color = "#00FF00")
    private val errors = mutableListOf<String>()

    private fun TestScope.newState(recentIds: List<String> = listOf("s1")) = SessionLabelsState(
        scope = this,
        sessionService = service,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        recentSessionIds = { recentIds },
        onError = { errors += it },
    )

    @Test
    fun `loading labels overwrites queried sessions, including ones that lost every label`() = runTest {
        whenever(service.listLabels()).thenReturn(listOf(urgent, later))
        whenever(service.labelsForSessions(listOf("s1", "s2"))).thenReturn(mapOf("s1" to listOf(urgent)))
        whenever(service.sessionIdsForLabel("l1")).thenReturn(listOf("s1", "s9"))
        val state = newState()

        state.loadLabels(listOf("s1", "s2"))
        advanceUntilIdle()

        assertEquals(listOf(urgent, later), state.allLabels)
        assertEquals(mapOf("s1" to listOf(urgent), "s2" to emptyList<Label>()), state.labelsBySessionId)
        assertEquals(mapOf("l1" to 2, "l2" to 0), state.labelUsageCounts)
    }

    @Test
    fun `reloading drops deleted labels from sessions that were not queried`() = runTest {
        whenever(service.listLabels()).thenReturn(listOf(urgent))
        whenever(service.labelsForSessions(listOf("old"))).thenReturn(mapOf("old" to listOf(urgent)))
        val state = newState()
        state.loadLabels(listOf("old"))
        advanceUntilIdle()

        whenever(service.listLabels()).thenReturn(emptyList())
        state.loadLabels(listOf("other"))
        advanceUntilIdle()

        assertEquals(emptyList<Label>(), state.labelsBySessionId["old"])
    }

    @Test
    fun `toggling a label updates immediately and saves writes in click order`() = runTest {
        whenever(service.listLabels()).thenReturn(listOf(urgent))
        val state = newState()
        state.loadLabels(listOf("s1"))
        advanceUntilIdle()

        state.toggleSessionLabel("s1", "l1")
        assertEquals(listOf(urgent), state.labelsBySessionId["s1"])
        state.toggleSessionLabel("s1", "l1")
        assertEquals(emptyList<Label>(), state.labelsBySessionId["s1"])
        advanceUntilIdle()

        inOrder(service) {
            verify(service).setSessionLabels("s1", listOf("l1"))
            verify(service).setSessionLabels("s1", emptyList())
        }
        assertEquals(0, state.labelUsageCounts["l1"])
    }

    @Test
    fun `a failed label save reloads labels for the sidebar`() = runTest {
        whenever(service.setSessionLabels(any(), any())).doThrow(IllegalStateException("db down"))
        val state = newState(recentIds = listOf("s1", "s2"))

        state.toggleSessionLabel("s1", "l1")
        advanceUntilIdle()

        verify(service).labelsForSessions(listOf("s1", "s2"))
    }

    @Test
    fun `deleting a label removes it from the active filter and reloads`() = runTest {
        val state = newState()
        state.toggleLabelFilter("l1")
        state.toggleLabelFilter("l2")

        state.deleteLabel("l1")
        advanceUntilIdle()

        verify(service).deleteLabel("l1")
        assertEquals(setOf("l2"), state.selectedLabelFilterIds)
        verify(service, times(1)).labelsForSessions(listOf("s1"))
    }

    @Test
    fun `label save failures are reported`() = runTest {
        whenever(service.createLabel(any(), any())).doThrow(IllegalStateException("duplicate"))
        val state = newState()

        state.createLabel("Urgent", "#FF0000")
        advanceUntilIdle()

        assertEquals(1, errors.size)
    }

    @Test
    fun `filter and dialog toggles`() = runTest {
        val state = newState()
        state.toggleLabelFilter("l1")
        state.toggleLabelFilter("l1")
        assertTrue(state.selectedLabelFilterIds.isEmpty())

        state.openManageLabelsDialog()
        assertTrue(state.isManageLabelsDialogVisible)
        state.closeManageLabelsDialog()
        assertEquals(false, state.isManageLabelsDialogVisible)
    }
}
