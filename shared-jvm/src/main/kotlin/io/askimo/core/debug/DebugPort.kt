/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug

import java.net.InetAddress
import java.net.ServerSocket

object DebugPort {
    /**
     * A TCP port that was free on the loopback address a moment ago. Another process could take it before the
     * program binds it; then the program exits and says so.
     */
    fun free(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
}
