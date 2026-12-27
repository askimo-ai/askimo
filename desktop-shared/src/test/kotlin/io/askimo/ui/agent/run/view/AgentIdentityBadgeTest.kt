/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import io.askimo.core.agent.domain.AgentKind
import io.askimo.ui.common.theme.AppColors.CategoricalHue
import kotlin.test.Test
import kotlin.test.assertEquals

class AgentIdentityBadgeTest {
    @Test
    fun `agent kinds define unique IDs and short names`() {
        assertEquals(listOf("claude", "antigravity", "codex", "copilot"), AgentKind.entries.map { it.id })
        assertEquals(listOf("CC", "AG", "CX", "CP"), AgentKind.entries.map { it.shortName })
        assertEquals(AgentKind.entries.size, AgentKind.entries.map { it.id }.toSet().size)
        assertEquals(AgentKind.entries.size, AgentKind.entries.map { it.shortName }.toSet().size)
    }

    @Test
    fun `every agent kind gets a distinct badge hue`() {
        val hues = AgentKind.entries.map { CategoricalHue.at(it.ordinal) }

        assertEquals(AgentKind.entries.size, hues.toSet().size)
    }
}
