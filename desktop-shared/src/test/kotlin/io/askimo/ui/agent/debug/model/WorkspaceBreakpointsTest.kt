/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class WorkspaceBreakpointsTest {
    @Test
    fun `toggling adds a breakpoint and a second toggle removes it, dropping an empty file`() {
        val added = WorkspaceBreakpoints().toggled("src/A.java", 9).toggled("src/A.java", 3)
        assertEquals(listOf(3, 9), added.files.getValue("src/A.java").toList())
        assertTrue(added.has("src/A.java", 9))
        assertEquals(2, added.count)

        val removed = added.toggled("src/A.java", 3).toggled("src/A.java", 9)
        assertFalse(removed.has("src/A.java", 9))
        assertEquals(WorkspaceBreakpoints(), removed)
    }

    @Test
    fun `a breakpoint turned off stays until removed, and toggling it removes it with its flag`() {
        val state = WorkspaceBreakpoints().toggled("A", 3).toggled("A", 9).withEnabled("A", setOf(9, 50), isEnabled = false)

        assertEquals(mapOf("A" to setOf(9)), state.disabled)
        assertTrue(state.isEnabled("A", 3))
        assertFalse(state.isEnabled("A", 9))
        assertEquals(2, state.count)
        assertEquals(WorkspaceBreakpoints(mapOf("A" to setOf(3, 9))), state.withEnabled("A", setOf(9), isEnabled = true))
        assertEquals(WorkspaceBreakpoints(mapOf("A" to setOf(3))), state.toggled("A", 9))
        assertEquals(WorkspaceBreakpoints(mapOf("A" to setOf(3))), state.without("A", setOf(9)))
        assertTrue(state.toggled("A", 9).toggled("A", 9).isEnabled("A", 9))
    }

    @Test
    fun `shifting keeps each breakpoint on or off, and an on one wins when an edit joins two lines`() {
        val text = "line1\nline2\nline3"
        val joined = "line1line2\nline3"
        fun state(lines: Set<Int>, off: Set<Int>) = WorkspaceBreakpoints(mapOf("A" to lines), mapOf("A" to off).filterValues { it.isNotEmpty() })

        assertEquals(state(setOf(2, 4), setOf(4)), state(setOf(1, 3), setOf(3)).shifted("A", text, "x\n$text"))
        assertEquals(state(setOf(1), emptySet()), state(setOf(1, 2), setOf(2)).shifted("A", text, joined))
        assertEquals(state(setOf(1), emptySet()), state(setOf(1, 2), setOf(1)).shifted("A", text, joined))
        assertEquals(state(setOf(1), setOf(1)), state(setOf(1, 2), setOf(1, 2)).shifted("A", text, joined))
    }

    @Test
    fun `markers are the breakpoints of one file, gray when off, hollow when a program reported them unverified`() {
        val a = Path.of("/ws/A.java")
        val b = Path.of("/ws/B.java")
        val entries = listOf(
            BreakpointEntry(Breakpoint(a, 3), isEnabled = true),
            BreakpointEntry(Breakpoint(a, 7), isEnabled = true),
            BreakpointEntry(Breakpoint(a, 9), isEnabled = false),
            BreakpointEntry(Breakpoint(b, 3), isEnabled = true),
        )

        assertEquals(
            mapOf(3 to BreakpointMarker.ACTIVE, 7 to BreakpointMarker.ACTIVE, 9 to BreakpointMarker.DISABLED),
            breakpointMarkers(a, entries, emptyMap()),
        )
        assertEquals(
            mapOf(3 to BreakpointMarker.ACTIVE, 7 to BreakpointMarker.UNVERIFIED, 9 to BreakpointMarker.DISABLED),
            breakpointMarkers(
                a,
                entries,
                listOf(Breakpoint(a, 7), Breakpoint(a, 9), Breakpoint(b, 3)).associateWith { BreakpointStatus.UNVERIFIED },
            ),
        )
        assertEquals(emptyMap<Int, BreakpointMarker>(), breakpointMarkers(Path.of("/ws/C.java"), entries, emptyMap()))
    }
}
