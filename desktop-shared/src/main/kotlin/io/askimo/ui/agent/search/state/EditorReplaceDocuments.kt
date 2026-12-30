/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.state

import io.askimo.core.search.workspace.TextEdit
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.search.action.WorkspaceReplaceDocument
import io.askimo.ui.agent.search.action.WorkspaceReplaceDocumentState
import io.askimo.ui.agent.search.action.WorkspaceReplaceDocuments
import kotlinx.coroutines.flow.first

/** The editor's documents, open in a tab or not, for Replace in Files. */
internal object EditorReplaceDocuments : WorkspaceReplaceDocuments {
    override fun find(path: String): WorkspaceReplaceDocument? = AgentWorkspaceDocumentSessions.find(path)?.let(::SessionReplaceDocument)

    override fun get(path: String): WorkspaceReplaceDocument = SessionReplaceDocument(AgentWorkspaceDocumentSessions.get(path))

    override fun remove(path: String) {
        AgentWorkspaceDocumentSessions.remove(path)
    }
}

private class SessionReplaceDocument(private val session: AgentWorkspaceDocumentSession) : WorkspaceReplaceDocument {
    override val state: WorkspaceReplaceDocumentState get() = session.state.value.forReplace()

    override suspend fun awaitLoaded(): WorkspaceReplaceDocumentState = session.state.first { it.isLoaded }.forReplace()

    override fun applyRecordedEdit(expectedText: String, newText: String, edits: List<TextEdit>): Boolean = session.applyRecordedEdit(expectedText, newText, edits)

    override suspend fun reloadFromDisk() {
        session.reloadFromDisk()
    }

    override suspend fun saveNow() {
        session.saveNow()
    }
}

private fun AgentWorkspaceDocumentState.forReplace() = WorkspaceReplaceDocumentState(
    text = text,
    isLoaded = isLoaded,
    isEditable = isEditable,
    isDirty = isDirty,
    hasExternalChanges = hasExternalChanges,
    loadError = loadError,
)
