/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import java.nio.file.Path

/** The most breakpoints one workspace keeps, on or off. */
const val BREAKPOINT_MAX_COUNT = 200

/**
 * The breakpoints of a workspace: 1-based lines by file, where a file is its path relative to the workspace root with
 * `/` separators, so the same state reads on every system and survives moving the workspace. [disabled] holds the
 * lines of [files] that are turned off: they stay in the editor but no program stops there.
 */
data class WorkspaceBreakpoints(
    val files: Map<String, Set<Int>> = emptyMap(),
    val disabled: Map<String, Set<Int>> = emptyMap(),
) {
    val count: Int get() = files.values.sumOf { it.size }

    fun has(path: String, line: Int): Boolean = line in files[path].orEmpty()

    fun isEnabled(path: String, line: Int): Boolean = has(path, line) && line !in disabled[path].orEmpty()

    /** Adds the breakpoint, turned on, or removes it when [path] has one on [line] already, whether on or off. */
    fun toggled(path: String, line: Int): WorkspaceBreakpoints {
        val lines = files[path].orEmpty()
        return withLines(path, if (line in lines) lines - line else lines + line)
    }

    /**
     * Replaces the lines of [path], of which [disabledLines] are off; a file without lines is dropped. Off lines that
     * aren't among [lines] are ignored.
     */
    fun withLines(path: String, lines: Set<Int>, disabledLines: Set<Int> = disabled[path].orEmpty()): WorkspaceBreakpoints {
        val off = disabledLines.intersect(lines)
        return WorkspaceBreakpoints(
            files = if (lines.isEmpty()) files - path else files + (path to lines.toSortedSet()),
            disabled = if (off.isEmpty()) disabled - path else disabled + (path to off.toSortedSet()),
        )
    }

    /** Turns the breakpoints on [lines] of [path] on or off; lines without one are ignored. */
    fun withEnabled(path: String, lines: Set<Int>, isEnabled: Boolean): WorkspaceBreakpoints {
        val current = disabled[path].orEmpty()
        return withLines(path, files[path].orEmpty(), if (isEnabled) current - lines else current + lines)
    }

    /** Removes the breakpoints on [lines] of [path], on or off. */
    fun without(path: String, lines: Set<Int>): WorkspaceBreakpoints = withLines(path, files[path].orEmpty() - lines)

    /**
     * Moves the breakpoints of [path] with its lines after its text changed from [oldText] to [newText], as
     * [shiftBreakpointLines] does, keeping each one on or off. When an edit joins an on and an off breakpoint on one
     * line, the one that stays is on.
     */
    fun shifted(path: String, oldText: String, newText: String): WorkspaceBreakpoints {
        val lines = files[path] ?: return this
        val off = disabled[path].orEmpty()
        val on = shiftBreakpointLines(lines - off, oldText, newText)
        val movedOff = shiftBreakpointLines(off, oldText, newText) - on
        return withLines(path, on + movedOff, movedOff)
    }
}

/** A breakpoint of the workspace and whether it is on; a debug session gets only the ones that are. */
data class BreakpointEntry(val breakpoint: Breakpoint, val isEnabled: Boolean)

/** How a breakpoint shows in the editor gutter. */
enum class BreakpointMarker {
    /** On, and set in the running program, or no program runs. */
    ACTIVE,

    /** On, but the running program reported it [BreakpointStatus.UNVERIFIED]: its class hasn't loaded, or the line has no code. */
    UNVERIFIED,

    /** Off: no program stops there. */
    DISABLED,
}

/** The markers of the breakpoints of the file at [path] by line, given what a running program reported in [statuses]. */
fun breakpointMarkers(
    path: Path,
    entries: List<BreakpointEntry>,
    statuses: Map<Breakpoint, BreakpointStatus>,
): Map<Int, BreakpointMarker> = buildMap {
    for ((breakpoint, isEnabled) in entries) {
        if (breakpoint.path != path) continue
        put(
            breakpoint.line,
            when {
                !isEnabled -> BreakpointMarker.DISABLED
                statuses[breakpoint] == BreakpointStatus.UNVERIFIED -> BreakpointMarker.UNVERIFIED
                else -> BreakpointMarker.ACTIVE
            },
        )
    }
}
