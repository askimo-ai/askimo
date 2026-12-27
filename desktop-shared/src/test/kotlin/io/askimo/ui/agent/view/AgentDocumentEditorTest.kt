/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.File

class AgentDocumentEditorTest {

    @Test
    fun `markdown files use markdown editor and default to edit`() {
        val editor = AgentDocumentEditorRegistry.forFile(File("README.MD"))

        assertSame(MarkdownEditor, editor)
        assertEquals(AgentDocumentEditorMode.EDIT, editor.defaultMode)
        assertEquals(
            listOf(AgentDocumentEditorMode.PREVIEW, AgentDocumentEditorMode.EDIT),
            editor.modes,
        )
    }

    @Test
    fun `other files use standard editor`() {
        assertSame(StandardDocumentEditor, AgentDocumentEditorRegistry.forFile(File("notes.txt")))
    }
}
