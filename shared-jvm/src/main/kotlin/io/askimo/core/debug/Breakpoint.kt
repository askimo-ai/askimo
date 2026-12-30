/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug

import java.nio.file.Path

/** A line breakpoint: the program stops before [line] (1-based) of the file at [path] runs. */
data class Breakpoint(
    val path: Path,
    val line: Int,
)

/** Whether a debug session could place a [Breakpoint] in the running program. */
enum class BreakpointStatus {
    /** The program has code on that line, and the breakpoint is set there. */
    VERIFIED,

    /** The class isn't loaded yet, or the line has no code, so the breakpoint can't stop the program. */
    UNVERIFIED,
}
