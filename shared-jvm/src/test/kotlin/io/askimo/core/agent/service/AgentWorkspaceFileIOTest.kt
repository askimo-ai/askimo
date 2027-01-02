/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.service

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AgentWorkspaceFileIOTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `read accepts text at its byte limit and rejects larger text`() {
        val file = tempDir.resolve("file.txt")
        file.writeText("abc")

        val exact = assertIs<AgentWorkspaceFileIO.Text>(AgentWorkspaceFileIO.read(file, maxBytes = 3))
        val tooSmall = assertIs<AgentWorkspaceFileIO.Unavailable>(AgentWorkspaceFileIO.read(file, maxBytes = 2))

        assertEquals("abc", exact.text)
        assertEquals("File is too large to edit", tooSmall.problem)
    }
}
