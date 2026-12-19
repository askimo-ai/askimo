/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentAttachment

/**
 * Builds the prompt text sent to an agent for a turn that has attached files.
 *
 * The attachment block is appended *after* the user's text so a leading slash command
 * (`/skill ...`) is still the first thing the agent runtime sees.
 */
object AgentAttachmentPrompt {
    const val HEADER = "Attached files (workspace-relative paths, read them as needed):"

    fun compose(userText: String, attachments: List<AgentAttachment>): String {
        if (attachments.isEmpty()) return userText
        return buildString {
            append(userText.trimEnd())
            append("\n\n")
            append(HEADER)
            attachments.forEach { append("\n- `").append(it.relativePath).append('`') }
        }
    }
}
