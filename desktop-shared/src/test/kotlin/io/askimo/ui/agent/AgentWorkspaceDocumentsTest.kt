/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.core.config.AppConfig
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

@AskimoTestHome
class AgentWorkspaceDocumentsTest {

    @Test
    fun `editable file limit comes from editor config`() = runBlocking {
        AppConfig.updateField("editor.maxEditableFileSizeKb", 1)
        val file = Files.createTempFile("agent-document", ".kt")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Files.writeString(file, "x".repeat(1_100))
        val session = AgentWorkspaceDocumentSession(file.toString(), scope)

        try {
            val state = session.state.first { it.isLoaded }

            assertFalse(state.isEditable)
        } finally {
            session.dispose()
            scope.cancel()
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `autosave preserves existing CRLF line endings`() = runBlocking {
        val file = Files.createTempFile("agent-document", ".kt")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Files.writeString(file, "val first = 1\r\n")
        val session = AgentWorkspaceDocumentSession(file.toString(), scope)

        try {
            session.state.first { it.isLoaded }
            session.updateText("val first = 1\nval second = 2")

            withTimeout(5_000) {
                session.state.first { !it.isDirty }
            }

            assertEquals("val first = 1\r\nval second = 2", Files.readString(file))

            session.updateText("val closing = true\nval saved = true")
            assertEquals(AgentWorkspaceSaveResult.SAVED, session.saveNow())
            assertEquals("val closing = true\r\nval saved = true", Files.readString(file))
        } finally {
            session.dispose()
            scope.cancel()
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `replace from HEAD autosaves through the existing session`() = runBlocking {
        val file = Files.createTempFile("agent-document", ".kt")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Files.writeString(file, "head version\n")
        val session = AgentWorkspaceDocumentSession(file.toString(), scope)

        try {
            session.state.first { it.isLoaded }
            session.updateText("working version\n")
            assertTrue(session.replaceTextFromHead("head version\n"))

            withTimeout(5_000) {
                session.state.first { !it.isDirty }
            }

            assertEquals("head version\n", Files.readString(file))
        } finally {
            session.dispose()
            scope.cancel()
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `save before closing and handle external edits without overwriting them silently`() = runBlocking {
        val file = Files.createTempFile("agent-document", ".py")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Files.writeString(file, "original = True\n")
        val session = AgentWorkspaceDocumentSession(file.toString(), scope)

        try {
            session.state.first { it.isLoaded }
            session.updateText("local = True\nsecond = False")
            Files.writeString(file, "external = True\r\n")
            session.checkForExternalChanges()

            assertTrue(session.state.value.hasExternalChanges)
            assertFalse(session.replaceTextFromHead("committed = True\n"))
            assertEquals(AgentWorkspaceSaveResult.CONFLICT, session.saveNow())
            assertEquals("external = True\r\n", Files.readString(file))

            session.keepLocalChanges()
            assertFalse(session.state.value.hasExternalChanges)
            assertEquals(AgentWorkspaceSaveResult.SAVED, session.saveNow())
            assertEquals("local = True\r\nsecond = False", Files.readString(file))
        } finally {
            session.dispose()
            scope.cancel()
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `reload accepts the external version and discards local edits`() = runBlocking {
        val file = Files.createTempFile("agent-document", ".json")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Files.writeString(file, """{"before": true}""")
        val session = AgentWorkspaceDocumentSession(file.toString(), scope)

        try {
            session.state.first { it.isLoaded }
            session.updateText("""{"local": true}""")
            Files.writeString(file, """{"external": true}""")
            session.checkForExternalChanges()
            session.reloadFromDisk()

            assertEquals("""{"external": true}""", session.state.value.text)
            assertFalse(session.state.value.isDirty)
            assertFalse(session.state.value.hasExternalChanges)
        } finally {
            session.dispose()
            scope.cancel()
            Files.deleteIfExists(file)
        }
    }
}
