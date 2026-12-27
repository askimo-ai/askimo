/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class QuickRunEnvTextTest {

    @Test
    fun `environment text round trips separators escapes and windows paths`() {
        val env = listOf(
            EnvVar("PATH", "/usr/bin:/bin"),
            EnvVar("JDBC", "jdbc:x;a=b"),
            EnvVar("WIN", "C:\\tools\\"),
            EnvVar("EMPTY", ""),
        )

        val text = formatQuickRunEnv(env)

        assertEquals("PATH=/usr/bin:/bin;JDBC=jdbc:x\\;a=b;WIN=C:\\tools\\\\;EMPTY=", text)
        assertEquals(env, parseQuickRunEnv(text))
    }

    @Test
    fun `environment text accepts pasted lines and skips empty entries`() {
        assertEquals(
            listOf(EnvVar("A", "1"), EnvVar("B", " two "), EnvVar("FLAG", "")),
            parseQuickRunEnv(" A=1;;\r\nB= two \nFLAG;"),
        )
    }
}
