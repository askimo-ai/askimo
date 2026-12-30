/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import io.askimo.core.debug.DebugVariable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class DebugVariableTreeTest {

    private fun variable(id: Long, name: String, hasChildren: Boolean = false) = DebugVariable(name, "T", "value", hasChildren, id)

    @Test
    fun `expanding fetches the children once, and collapsing hides them without fetching again`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetched = CopyOnWriteArrayList<Long>()
            val parent = variable(1, "parent", hasChildren = true)
            val tree = DebugVariableTree(
                expand = {
                    fetched += it.id
                    listOf(variable(2, "child"))
                },
                scope = scope,
            )
            val roots = listOf(parent, variable(3, "sibling"))

            assertEquals(listOf("parent", "sibling"), tree.rows(roots).map { it.variable.name })

            tree.toggle(parent)
            withTimeout(5_000) { while (tree.rows(roots).size < 3) delay(10) }
            assertEquals(listOf("parent", "child", "sibling"), tree.rows(roots).map { it.variable.name })

            tree.toggle(parent)
            assertEquals(listOf("parent", "sibling"), tree.rows(roots).map { it.variable.name })

            tree.toggle(parent)
            assertEquals(listOf("parent", "child", "sibling"), tree.rows(roots).map { it.variable.name })
            assertEquals(listOf(1L), fetched.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a variable without children can't be toggled`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetched = CopyOnWriteArrayList<Long>()
            val leaf = variable(1, "leaf")
            val tree = DebugVariableTree(expand = {
                fetched += it.id
                emptyList()
            }, scope = scope)

            tree.toggle(leaf)
            delay(100)

            assertEquals(listOf(false), tree.rows(listOf(leaf)).map { it.isExpanded })
            assertEquals(emptyList<Long>(), fetched.toList())
        } finally {
            scope.cancel()
        }
    }
}
