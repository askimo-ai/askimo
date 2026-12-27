/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

internal fun lineStartOffsets(text: String): IntArray {
    val starts = mutableListOf(0)
    text.forEachIndexed { index, char ->
        if (char == '\n') starts += index + 1
    }
    return starts.toIntArray()
}

internal fun logicalLineAt(lineStarts: IntArray, offset: Int): Int {
    val index = lineStarts.binarySearch(offset)
    return if (index >= 0) index else -index - 2
}

/** Shows line breaks as ⏎ and tabs as spaces, so a replacement stays on one row. */
internal fun String.singleLine(): String = replace("\r\n", "⏎").replace('\n', '⏎').replace('\r', '⏎').replace('\t', ' ')
