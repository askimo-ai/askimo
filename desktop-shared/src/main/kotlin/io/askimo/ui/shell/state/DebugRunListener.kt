/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.state

import io.askimo.ui.agent.debug.state.DebugPanelState
import io.askimo.ui.agent.quickrun.state.QuickRunDebugLaunch
import io.askimo.ui.agent.quickrun.state.QuickRunDebugListener

/** Hands the debug runs of a host's Quick Runs to its debugger; the two features don't import each other. */
internal class DebugRunListener(private val debug: DebugPanelState) : QuickRunDebugListener {
    override fun onLaunch(launch: QuickRunDebugLaunch) = debug.attach(launch.sessionId, launch.port, launch.language, launch.workspaceRoot)

    override fun onProcessEnded(sessionId: String) = debug.processEnded(sessionId)

    override fun onClosed(sessionId: String) = debug.close(sessionId)
}
