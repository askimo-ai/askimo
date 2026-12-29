/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug

import java.nio.file.Path

/** One entry of the call stack. [file] is null when no source file in the workspace matches the frame. */
data class DebugFrame(
    val method: String,
    val className: String,
    val file: Path?,
    /** 1-based, or -1 when the class has no line numbers. */
    val line: Int,
)

/**
 * A value shown in the variables tree. [id] asks [DebugSession.expand] for the children when [hasChildren];
 * it is only valid while the program stays at the stop that produced it.
 */
data class DebugVariable(
    val name: String,
    val type: String,
    val value: String,
    val hasChildren: Boolean,
    val id: Long,
)

sealed interface DebugState {
    /** Waiting for the program to listen: the build is still compiling or starting the JVM. */
    data object Connecting : DebugState

    data object Running : DebugState

    /**
     * The program is stopped at `frames[0]`. [variables] belong to the frame at [selected]. [hasVariableInfo] is
     * false when the code was compiled without local variable names, so [variables] holds `this` at most.
     * [stop] counts the stops of the session, so two stops at the same place are still two states.
     */
    data class Paused(
        val threadName: String,
        val frames: List<DebugFrame>,
        val selected: Int,
        val variables: List<DebugVariable>,
        val hasVariableInfo: Boolean,
        val stop: Long,
    ) : DebugState

    /** The session is over: the program ended or the session was closed. [reason] is set when it ended on its own. */
    data class Ended(val reason: String?) : DebugState
}
