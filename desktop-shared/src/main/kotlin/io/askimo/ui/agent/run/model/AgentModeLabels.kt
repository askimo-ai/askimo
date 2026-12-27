/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentMode

internal fun agentModeLabelKey(mode: AgentMode): String = "agents.mode.${mode.name.lowercase()}"

internal fun agentModeDescriptionKey(mode: AgentMode): String = "${agentModeLabelKey(mode)}.description"
