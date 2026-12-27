/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class QuickRunShellCommandTest {

    @Test
    fun `shell command construction selects POSIX PowerShell and cmd arguments`() {
        assertEquals(listOf("/bin/sh", "-c", "echo ok"), quickRunShellCommand("/bin/sh", "echo ok", windows = false))
        assertEquals(
            listOf("C:\\Windows\\powershell.exe", "-NoLogo", "-Command", "Write-Output ok"),
            quickRunShellCommand("C:\\Windows\\powershell.exe", "Write-Output ok", windows = true),
        )
        assertEquals(
            listOf("cmd.exe", "/d", "/c", "echo ok"),
            quickRunShellCommand("cmd.exe", "echo ok", windows = true),
        )
    }
}
