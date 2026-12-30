/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug

import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DebugPortTest {
    @Test
    fun `gives a port that can be bound on the loopback address`() {
        val port = DebugPort.free()
        assertTrue(port in 1..65535)
        ServerSocket(port, 1, InetAddress.getLoopbackAddress()).use { assertEquals(port, it.localPort) }
    }
}
