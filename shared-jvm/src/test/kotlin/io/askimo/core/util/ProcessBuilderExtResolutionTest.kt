/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ProcessBuilderExtResolutionTest {
    @Test
    fun `absolute executable and command arguments are preserved`(@TempDir dir: Path) {
        val binary = Files.createFile(dir.resolve("tool"))
        binary.toFile().setExecutable(true)
        assertEquals(listOf(binary.toString(), "--option", "value"), ProcessBuilderExt.resolveCommand(listOf(binary.toString(), "--option", "value")))
        assertEquals(emptyList<String>(), ProcessBuilderExt.resolveCommand(emptyList()))
    }

    @Test
    fun `unknown command is returned unchanged and which returns null`() {
        val missing = "askimo_missing_executable_6a4ef6"
        assertEquals(listOf(missing, "--arg"), ProcessBuilderExt.resolveCommand(listOf(missing, "--arg")))
        assertNull(ProcessBuilderExt.which(missing))
    }

    @Test
    fun `windows shell candidates replace only the file extension in preferred order`() {
        assertEquals(
            listOf("C:\\dir.with.dot\\tool.exe", "C:\\dir.with.dot\\tool.cmd", "C:\\dir.with.dot\\tool.bat", "C:\\dir.with.dot\\tool.com", "C:\\dir.with.dot\\tool"),
            ProcessBuilderExt.windowsShellCandidates("C:\\dir.with.dot\\tool"),
        )
        assertEquals(
            listOf("C:/tools/tool.exe", "C:/tools/tool.CMD", "C:/tools/tool.bat", "C:/tools/tool.com", "C:/tools/tool.CMD"),
            ProcessBuilderExt.windowsShellCandidates("C:/tools/tool.CMD"),
        )
    }
}
