/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import kotlin.test.Test
import kotlin.test.assertEquals

class ExternalAgentLoaderTest {

    @Test
    fun `registered agents match every kind exactly once`() {
        val agents = ExternalAgentLoader.all()

        assertEquals(AgentKind.entries, agents.map { it.kind })
        assertEquals(AgentKind.entries.size, agents.map { it.id }.toSet().size)
        assertEquals(AgentKind.entries.size, AgentKind.entries.map { it.shortName }.toSet().size)
        AgentKind.entries.forEach { kind ->
            assertEquals(kind, kind.create().kind)
        }
    }
}
