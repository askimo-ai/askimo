/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

import io.askimo.core.debug.DebugVariable

/** One line of the variables tree: [variable] at [depth] below the frame's own variables. */
internal data class VariableRow(
    val variable: DebugVariable,
    val depth: Int,
    val isExpanded: Boolean,
)

/**
 * The lines to show for [roots], with the children of every variable in [expanded] that has been loaded into
 * [children] listed right below it. An expanded variable whose children haven't arrived yet shows none for now.
 */
internal fun flattenVariables(
    roots: List<DebugVariable>,
    expanded: Set<Long>,
    children: Map<Long, List<DebugVariable>>,
): List<VariableRow> = buildList { appendVariables(roots, 0, expanded, children) }

private fun MutableList<VariableRow>.appendVariables(
    variables: List<DebugVariable>,
    depth: Int,
    expanded: Set<Long>,
    children: Map<Long, List<DebugVariable>>,
) {
    for (variable in variables) {
        val isExpanded = variable.hasChildren && variable.id in expanded
        add(VariableRow(variable, depth, isExpanded))
        if (isExpanded) appendVariables(children[variable.id].orEmpty(), depth + 1, expanded, children)
    }
}
