/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug

import kotlinx.coroutines.flow.StateFlow
import java.nio.file.Path

/** Finds the workspace file for a frame's source, so the editor can open it. */
fun interface DebugSourceResolver {
    /** [sourcePath] is relative to a source root, such as `com/acme/Foo.java`. Null when no file matches. */
    fun resolve(sourcePath: String): Path?
}

/** Attaches a debugger to a program that waits for one. Made by a [io.askimo.core.run.RunSupportFactory]. */
interface DebugAdapter {
    /**
     * Connects to the program listening on 127.0.0.1:[port] and keeps trying until it listens, the program ends or
     * the session is closed. The program is held back until the session is attached and has set the [breakpoints].
     * Later changes to [breakpoints] reach the running program.
     */
    fun attach(port: Int, sources: DebugSourceResolver, breakpoints: StateFlow<List<Breakpoint>>): DebugSession
}
