/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.git.action.GitWriteDocuments
import java.nio.file.Path

/** The editor's documents, open in a tab or not. */
internal object EditorGitWriteDocuments : GitWriteDocuments {
    override suspend fun saveDirty(root: Path): List<Path> = AgentWorkspaceDocumentSessions.saveDirtyAtOrBelow(root.toString())

    override suspend fun checkForExternalChanges(root: Path) {
        for ((_, session) in AgentWorkspaceDocumentSessions.sessionsAtOrBelow(root.toString())) session.checkForExternalChanges()
    }

    override fun hasUnsaved(root: Path): Boolean = AgentWorkspaceDocumentSessions.sessionsAtOrBelow(root.toString()).any { (_, session) ->
        session.state.value.isDirty
    }
}
