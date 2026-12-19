/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.domain

import kotlinx.serialization.Serializable

/**
 * A workspace file attached to one agent turn. Attachments are delivered by reference: the
 * agent runs inside the workspace, so it reads [relativePath] itself instead of receiving the
 * file content in the prompt.
 *
 * @param relativePath Path relative to the workspace root, always `/`-separated.
 * @param sizeBytes    File size when it was attached — display only.
 */
@Serializable
data class AgentAttachment(
    val relativePath: String,
    val sizeBytes: Long = 0,
) {
    val fileName: String get() = relativePath.substringAfterLast('/')
}
