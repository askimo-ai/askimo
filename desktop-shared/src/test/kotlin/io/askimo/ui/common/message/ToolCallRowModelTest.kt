/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import io.askimo.core.chat.dto.ToolCallKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ToolCallRowModelTest {

    @TempDir
    lateinit var workspace: File

    @Test
    fun `input text prefers the new text of edits and pretty-prints other JSON`() {
        val edit = """{"path":"a.kt","new_str":"fun a() = 1"}"""

        assertEquals(ToolCallInputText("fun a() = 1", isNewText = true), toolCallInputText(edit, ToolCallKind.EDIT))
        assertEquals(ToolCallInputText("{\n    \"path\": \"a.kt\",\n    \"new_str\": \"fun a() = 1\"\n}"), toolCallInputText(edit, ToolCallKind.READ))
        // Inputs cut for storage are no longer JSON and stay as stored.
        assertEquals(ToolCallInputText("""{"path":"a.k"""), toolCallInputText("""{"path":"a.k""", null))
    }

    @Test
    fun `folders are shown relative to the workspace`() {
        val files = ToolCallFiles(workspace) { _, _, _ -> }

        assertEquals("src${File.separator}ui", files.folderOf("src/ui/Panel.kt"))
        assertEquals("src${File.separator}ui", files.folderOf(File(workspace, "src/ui/Panel.kt").path))
        assertNull(files.folderOf("README.md"))
        val outside = File(workspace.parentFile, "other/notes.md").path
        assertEquals(File(outside).parent, files.folderOf(outside))
    }
}
