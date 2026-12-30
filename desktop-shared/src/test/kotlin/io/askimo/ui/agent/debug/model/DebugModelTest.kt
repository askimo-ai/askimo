/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

import io.askimo.core.debug.DebugFrame
import io.askimo.core.debug.DebugVariable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.file.Path

class DebugVariableRowsTest {

    private fun variable(id: Long, name: String = "v$id", hasChildren: Boolean = false) = DebugVariable(name, "T", "value", hasChildren, id)

    @Test
    fun `lists the children of an expanded variable right below it, at one level deeper`() {
        val list = variable(1, "list", hasChildren = true)
        val count = variable(2, "count")
        val first = variable(3, "first", hasChildren = true)
        val nested = variable(4, "nested")

        val rows = flattenVariables(
            roots = listOf(list, count),
            expanded = setOf(1L, 3L),
            children = mapOf(1L to listOf(first), 3L to listOf(nested)),
        )

        assertEquals(listOf("list" to 0, "first" to 1, "nested" to 2, "count" to 0), rows.map { it.variable.name to it.depth })
        assertEquals(listOf(true, true, false, false), rows.map { it.isExpanded })
    }

    @Test
    fun `an expanded variable whose children haven't arrived shows none, and a leaf never expands`() {
        val pending = variable(1, "pending", hasChildren = true)
        val leaf = variable(2, "leaf")

        val rows = flattenVariables(listOf(pending, leaf), expanded = setOf(1L, 2L), children = emptyMap())

        assertEquals(listOf("pending", "leaf"), rows.map { it.variable.name })
        assertEquals(listOf(true, false), rows.map { it.isExpanded })
    }

    @Test
    fun `a collapsed variable hides children that were loaded before`() {
        val parent = variable(1, "parent", hasChildren = true)

        val rows = flattenVariables(listOf(parent), expanded = emptySet(), children = mapOf(1L to listOf(variable(2))))

        assertEquals(listOf("parent"), rows.map { it.variable.name })
        assertFalse(rows.single().isExpanded)
    }
}

class ExecutionPointTest {

    private val file = Path.of("/workspace/src/App.java")

    @Test
    fun `a frame has a source position only with a file and a line number`() {
        assertEquals(file to 12, DebugFrame("main", "demo.App", file, 12).sourcePosition())
        assertNull(DebugFrame("main", "demo.App", null, 12).sourcePosition())
        assertNull(DebugFrame("main", "demo.App", file, -1).sourcePosition())
        assertNull(DebugFrame("main", "demo.App", file, 0).sourcePosition())
    }

    @Test
    fun `a frame is titled with the simple class name and located by file and line`() {
        val frame = DebugFrame("main", "demo.App", file, 12)

        assertEquals("App.main", frame.title())
        assertEquals("App.java:12", frame.locationLabel())
        assertEquals("Outer\$Inner.run", DebugFrame("run", "demo.Outer\$Inner", file, 3).title())
        assertEquals("Main.main", DebugFrame("main", "Main", null, 1).title())
    }

    @Test
    fun `a frame without a line shows its file, and one without a file shows its package`() {
        assertEquals("App.java", DebugFrame("main", "demo.App", file, -1).locationLabel())
        assertEquals("java.util", DebugFrame("add", "java.util.ArrayList", null, -1).locationLabel())
        assertEquals("", DebugFrame("main", "Main", null, -1).locationLabel())
    }
}
