/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import io.askimo.core.agent.service.AgentWorkspaceFileIO
import io.askimo.core.config.AppConfig
import io.askimo.core.debug.Breakpoint
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path

/**
 * The code on each breakpoint's line, trimmed, for listing the breakpoints. It comes from [openText], the text of the
 * file's open editor, which may not be saved yet, and else from disk. A breakpoint whose file can't be read as text,
 * or whose line is past the end, gets none.
 */
internal fun breakpointLineTexts(
    breakpoints: List<Breakpoint>,
    openText: (Path) -> String? = ::openEditorText,
): Map<Breakpoint, String> = buildMap {
    for ((path, inFile) in breakpoints.groupBy { it.path }) {
        val lines = (openText(path) ?: diskText(path))?.lines() ?: continue
        for (breakpoint in inFile) {
            lines.getOrNull(breakpoint.line - 1)?.let { put(breakpoint, it.trim()) }
        }
    }
}

/** [breakpointLineTexts], read off the UI thread; empty until the first read finishes, then kept while it rereads. */
@Composable
fun rememberBreakpointLineTexts(breakpoints: List<Breakpoint>): Map<Breakpoint, String> {
    val texts by produceState(emptyMap(), breakpoints) {
        value = withContext(Dispatchers.IO) { breakpointLineTexts(breakpoints) }
    }
    return texts
}

private fun openEditorText(path: Path): String? = AgentWorkspaceDocumentSessions.find(path.toString())
    ?.state
    ?.value
    ?.takeIf { it.isLoaded }
    ?.text

private fun diskText(path: Path): String? = try {
    (AgentWorkspaceFileIO.read(path, AppConfig.editor.maxEditableFileSizeKb * 1024L) as? AgentWorkspaceFileIO.Text)?.text
} catch (_: IOException) {
    null
}
