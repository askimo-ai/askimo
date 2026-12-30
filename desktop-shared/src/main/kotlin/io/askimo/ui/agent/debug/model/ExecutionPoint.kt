/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

import io.askimo.core.debug.DebugFrame
import java.nio.file.Path

/**
 * Where the program of debug run [sessionId] is stopped, in a file of the workspace; [line] is 1-based. [revision]
 * changes with every stop and every frame the user picks, so the editor shows the line again even when it is the same
 * one as before.
 */
data class ExecutionPoint(
    val sessionId: String,
    val file: Path,
    val line: Int,
    val revision: Long,
)

/** The frame's place in the workspace, or null when it has no source file or the class has no line numbers. */
internal fun DebugFrame.sourcePosition(): Pair<Path, Int>? = file?.takeIf { line >= 1 }?.let { it to line }

/** The frame as a call stack row: `App.main`, with the class's simple name. */
internal fun DebugFrame.title(): String = "${className.substringAfterLast('.')}.$method"

/** Where the frame is: `App.java:42`, or the package of a class that has no source in the workspace. */
internal fun DebugFrame.locationLabel(): String {
    val name = file?.fileName?.toString() ?: return className.substringBeforeLast('.', missingDelimiterValue = "")
    return if (line >= 1) "$name:$line" else name
}
