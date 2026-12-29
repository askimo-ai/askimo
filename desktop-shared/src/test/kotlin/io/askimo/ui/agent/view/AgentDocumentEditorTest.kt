/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppContextSubmenuItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.File

class AgentDocumentEditorTest {

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `file menu offers open and copy items like the workspace panel while it has a file`() = runComposeUiTest {
        var file: File? by mutableStateOf(File("src/App.kt"))
        lateinit var items: () -> List<ContextMenuItem>
        lateinit var fileManagerLabel: String
        setContent {
            fileManagerLabel = stringResource(fileManagerLabelKey())
            items = rememberAgentFileContextMenuItems(
                onAddFileToAgent = null,
                canAddFileToAgent = false,
                onOpenTerminal = {},
                file = file,
                onShowGitHistory = null,
            )
        }
        fun fileGroupLabels() = items().filter { (it as? AppContextMenuItem)?.group == "file" }.map { it.label }
        fun openInLabels() = items().filterIsInstance<AppContextSubmenuItem>().single { it.label == "Open In" }.items.map { it.label }

        assertEquals(listOf("Open In", "Copy Path"), fileGroupLabels())
        assertEquals(listOf("Default App", fileManagerLabel, "Terminal"), openInLabels())

        file = null
        waitForIdle()

        assertEquals(listOf("Open In"), fileGroupLabels())
        assertEquals(listOf("Terminal"), openInLabels())
    }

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
