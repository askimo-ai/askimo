/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import io.askimo.core.vcs.diff.LineDiff
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class AgentGitDialogControllerTest {

    @Test
    fun `dialog closes when another tab becomes active`(@TempDir tempDir: Path) {
        val controller = AgentGitDialogController()
        controller.open(request(tempDir, "Main.kt"))

        controller.onActivePathChanged(path(tempDir, "Main.kt"))
        assertEquals(path(tempDir, "Main.kt"), controller.request?.path)

        assertNull(controller.visibleRequest(path(tempDir, "Other.kt")))
        controller.onActivePathChanged(path(tempDir, "Other.kt"))
        assertNull(controller.request)

        controller.open(request(tempDir, "Main.kt"))
        controller.onActivePathChanged(null)
        assertNull(controller.request)
    }

    @Test
    fun `opening a line closes the dialog and reveals the line in its file`(@TempDir tempDir: Path) {
        val controller = AgentGitDialogController()
        controller.open(request(tempDir, "Main.kt"))

        controller.openLine(12)

        assertNull(controller.request)
        val reveal = controller.revealRequest!!
        assertEquals(path(tempDir, "Main.kt"), reveal.path)
        assertEquals(12, reveal.line)
        assertTrue(reveal.id < 0)
        assertFalse(controller.onRevealHandled(reveal.id + 1))
        assertTrue(controller.onRevealHandled(reveal.id))
        assertNull(controller.revealRequest)
    }

    private fun path(root: Path, name: String): String = root.resolve(name).toString()

    private fun request(root: Path, name: String): AgentGitDialogRequest {
        val file = root.resolve(name)
        val baseline = "val x = 1\nval y = 2\nval z = 3\n"
        Files.writeString(file, baseline.replace("val y = 2", "val y = 3"))
        val diff = LineDiff.computeUnified(baseline, Files.readString(file), "a/$name", "b/$name")!!
        return AgentGitDialogRequest(
            path = file.toString(),
            displayPath = name,
            view = AgentGitDialogView.Changes,
            changes = AgentGitChangesSnapshot(diff, baseline, AgentWorkspaceDocumentSessions.get(file.toString())),
            repoRoot = null,
        )
    }
}
