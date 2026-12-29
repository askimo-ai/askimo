/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

private const val MIN_PORT = 1
private const val MAX_PORT = 65535

/** How a [RunPlan] runs its target: as it is, or with the program's JVM waiting for a debugger. */
sealed interface RunMode {
    data object Run : RunMode

    /** The program's JVM listens on 127.0.0.1:[port] and runs no code until a debugger connects. */
    data class Debug(val port: Int) : RunMode {
        init {
            require(port in MIN_PORT..MAX_PORT) { "Not a TCP port: $port" }
        }

        /**
         * The JVM option that makes the JVM wait for a debugger. It binds the loopback address only, because
         * anyone who can reach an open debug port can run code as the user.
         */
        val jvmAgentOption: String = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port"
    }
}
