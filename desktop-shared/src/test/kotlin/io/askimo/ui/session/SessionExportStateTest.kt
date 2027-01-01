/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.service.ChatSessionExporterService
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.export.ExportFormat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
@OptIn(ExperimentalCoroutinesApi::class)
class SessionExportStateTest {
    @TempDir
    lateinit var dir: Path

    private val service = mock<ChatSessionService>()
    private val exporter = mock<ChatSessionExporterService>()
    private val errors = mutableListOf<String>()

    private fun TestScope.newState() = SessionExportState(
        scope = this,
        sessionService = service,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        onError = { errors += it },
        createExporter = { exporter },
    )

    private fun TestScope.openDialog(): SessionExportState {
        whenever(service.getSessionById("s1")).thenReturn(ChatSession(id = "s1", title = "Plan"))
        val state = newState()
        state.exportSession("s1")
        advanceUntilIdle()
        return state
    }

    @Test
    fun `opening the dialog uses a timestamped markdown filename`() = runTest {
        val state = openDialog()

        assertTrue(state.isExportDialogVisible)
        assertEquals("s1", state.exportSessionId)
        assertEquals("Plan", state.exportSessionTitle)
        assertEquals(ExportFormat.MARKDOWN, state.exportFormat)
        assertTrue(state.exportDefaultFilename.matches(Regex("chat_export_\\d{8}_\\d{6}\\.${ExportFormat.MARKDOWN.extension}")))
    }

    @Test
    fun `changing the format swaps the filename extension`() = runTest {
        val state = openDialog()
        val base = state.exportDefaultFilename.substringBeforeLast('.')

        state.updateExportFormat(ExportFormat.JSON)

        assertEquals("$base.${ExportFormat.JSON.extension}", state.exportDefaultFilename)
    }

    @Test
    fun `a missing session reports an error instead of opening the dialog`() = runTest {
        val state = newState()

        state.exportSession("gone")
        advanceUntilIdle()

        assertFalse(state.isExportDialogVisible)
        assertEquals(listOf(LocalizationManager.getString("sessions.error.not.found")), errors)
    }

    @Test
    fun `filenames over 255 characters are rejected`() = runTest {
        val state = openDialog()

        state.executeExport(dir.resolve("a".repeat(256) + ".md").toString())
        advanceUntilIdle()

        assertEquals(listOf(LocalizationManager.getString("file.name.too.long")), errors)
        verify(exporter, never()).exportToMarkdown(any(), any())
    }

    @Test
    fun `a new file is exported directly and closes the dialog`() = runTest {
        val target = dir.resolve("chat.md").toString()
        whenever(exporter.exportToMarkdown("s1", target)).thenReturn(Result.success(Unit))
        val state = openDialog()

        state.executeExport(target)
        advanceUntilIdle()

        verify(exporter).exportToMarkdown("s1", target)
        assertFalse(state.isExportDialogVisible)
        assertEquals("${LocalizationManager.getString("session.export.success.message")} $target", state.successMessage)
        state.dismissSuccessMessage()
        assertNull(state.successMessage)
    }

    @Test
    fun `an existing file asks first and exports only after confirmation`() = runTest {
        val target = Files.writeString(dir.resolve("chat.json"), "{}").toString()
        whenever(exporter.exportToJson("s1", target)).thenReturn(Result.success(Unit))
        val state = openDialog()
        state.updateExportFormat(ExportFormat.JSON)

        state.executeExport(target)
        advanceUntilIdle()
        assertTrue(state.isOverwriteConfirmationVisible)
        assertEquals(target, state.pendingExportPath)
        verify(exporter, never()).exportToJson(any(), any())

        state.confirmOverwrite()
        advanceUntilIdle()
        assertFalse(state.isOverwriteConfirmationVisible)
        assertNull(state.pendingExportPath)
        verify(exporter).exportToJson("s1", target)
    }

    @Test
    fun `cancelling the overwrite keeps the dialog open and exports nothing`() = runTest {
        val target = Files.writeString(dir.resolve("chat.md"), "old").toString()
        val state = openDialog()

        state.executeExport(target)
        advanceUntilIdle()
        state.cancelOverwrite()
        advanceUntilIdle()

        assertFalse(state.isOverwriteConfirmationVisible)
        assertTrue(state.isExportDialogVisible)
        verify(exporter, never()).exportToMarkdown(any(), any())
    }

    @Test
    fun `a failed export reports an error and keeps the dialog open`() = runTest {
        val target = dir.resolve("chat.md").toString()
        whenever(exporter.exportToMarkdown("s1", target)).thenReturn(Result.failure(IllegalStateException("disk full")))
        val state = openDialog()

        state.executeExport(target)
        advanceUntilIdle()

        assertEquals(1, errors.size)
        assertTrue(state.isExportDialogVisible)
        assertNull(state.successMessage)
    }
}
