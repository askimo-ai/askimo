/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RunModeTest {
    @Test
    fun `the debug agent waits for a debugger on the loopback address only`() {
        assertEquals(
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:50123",
            RunMode.Debug(50123).jvmAgentOption,
        )
    }

    @Test
    fun `refuses what is not a TCP port`() {
        assertFailsWith<IllegalArgumentException> { RunMode.Debug(0) }
        assertFailsWith<IllegalArgumentException> { RunMode.Debug(65536) }
        RunMode.Debug(65535)
    }
}
