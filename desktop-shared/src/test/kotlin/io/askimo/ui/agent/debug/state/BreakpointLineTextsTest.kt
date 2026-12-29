/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import io.askimo.core.debug.Breakpoint
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class BreakpointLineTextsTest {
    @Test
    fun `the code of each line comes from the open editor before the disk, trimmed, and none past the end`(@TempDir root: Path) {
        val saved = Files.writeString(root.resolve("Saved.java"), "class Saved {\n    int a;\n}\n")
        val edited = Files.writeString(root.resolve("Edited.java"), "class Edited {}\n")
        val binary = Files.write(root.resolve("Data.java"), byteArrayOf(1, 0, 2))
        val missing = root.resolve("Missing.java")
        val breakpoints = listOf(
            Breakpoint(saved, 2),
            Breakpoint(saved, 9),
            Breakpoint(edited, 2),
            Breakpoint(binary, 1),
            Breakpoint(missing, 1),
        )

        val texts = breakpointLineTexts(breakpoints) { path -> if (path == edited) "class Edited {\n\tvoid run() {}\n}" else null }

        assertEquals(mapOf(Breakpoint(saved, 2) to "int a;", Breakpoint(edited, 2) to "void run() {}"), texts)
    }
}
