/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.DebugAdapter
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugSourceResolver
import kotlinx.coroutines.flow.StateFlow

/** Debugs Java programs, and any JVM program started with a JDWP agent, through the JDK's own JDI. */
class JdiDebugAdapter : DebugAdapter {
    override fun attach(port: Int, sources: DebugSourceResolver, breakpoints: StateFlow<List<Breakpoint>>): DebugSession = JdiDebugSession(port, sources, breakpoints).apply { start() }
}
