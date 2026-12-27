/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.state

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.nio.file.Path

/** An open document's text when a search starts, and the document's later texts. */
internal class WorkspaceSearchBuffer(
    val path: String,
    val text: String,
    val textChanges: Flow<String>,
)

/** Live editor documents under [root]; their text is searched instead of the files on disk. */
internal fun openDocumentBuffers(root: Path): List<WorkspaceSearchBuffer> = AgentWorkspaceDocumentSessions.sessionsAtOrBelow(root.toString()).mapNotNull { (path, session) ->
    val state = session.state.value
    if (state.isLoaded && state.isEditable) {
        WorkspaceSearchBuffer(path, state.text, session.state.map { it.text })
    } else {
        null
    }
}
