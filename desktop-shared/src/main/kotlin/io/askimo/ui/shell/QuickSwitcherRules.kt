/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.ui.input.key.Key

/** The highlighted row after pressing Down: one row lower, stopping at the last row. */
internal fun selectionBelow(selectedIndex: Int, resultCount: Int): Int = if (resultCount == 0) selectedIndex else (selectedIndex + 1).coerceAtMost(resultCount - 1)

/** The highlighted row after pressing Up: one row higher, stopping at the first row. */
internal fun selectionAbove(selectedIndex: Int, resultCount: Int): Int = if (resultCount == 0) selectedIndex else (selectedIndex - 1).coerceAtLeast(0)

/**
 * Routes a key-down in the quick switcher's search field.
 *
 * @return `true` when the key was handled (and should be consumed), `false` to let it through
 */
internal fun handleQuickSwitcherKey(
    key: Key,
    selectedIndex: Int,
    resultCount: Int,
    onSelectionChange: (Int) -> Unit,
    onOpenSelected: () -> Unit,
): Boolean = when (key) {
    Key.DirectionDown -> {
        onSelectionChange(selectionBelow(selectedIndex, resultCount))
        true
    }

    Key.DirectionUp -> {
        onSelectionChange(selectionAbove(selectedIndex, resultCount))
        true
    }

    Key.Enter -> {
        onOpenSelected()
        true
    }

    else -> false
}
