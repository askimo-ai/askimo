/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import io.askimo.core.debug.DebugVariable
import io.askimo.ui.agent.debug.model.VariableRow
import io.askimo.ui.agent.debug.model.flattenVariables
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The expanded and collapsed state of one stop's variables. A variable's children are fetched from the program when
 * it is first expanded, with [expand]; ids are only good at the stop that made them, so a new stop gets a new tree.
 */
@Stable
internal class DebugVariableTree(
    private val expand: suspend (DebugVariable) -> List<DebugVariable>,
    private val scope: CoroutineScope,
) {
    private val expanded = mutableStateMapOf<Long, Boolean>()
    private val children = mutableStateMapOf<Long, List<DebugVariable>>()

    fun rows(roots: List<DebugVariable>): List<VariableRow> = flattenVariables(
        roots = roots,
        expanded = expanded.filterValues { it }.keys,
        children = children,
    )

    fun toggle(variable: DebugVariable) {
        if (!variable.hasChildren) return
        val isExpanding = expanded[variable.id] != true
        expanded[variable.id] = isExpanding
        if (isExpanding && variable.id !in children) {
            scope.launch { children[variable.id] = expand(variable) }
        }
    }
}
