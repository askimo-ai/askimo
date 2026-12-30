/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service.markdown

import io.askimo.core.util.suspendRunCatching
import io.askimo.ui.service.MermaidSvgService

/** Renders mermaid code fences to PNG for document exports, or returns null to fall back to a code block. */
internal object MermaidPngRenderer {
    suspend fun render(mermaidService: MermaidSvgService, diagram: String): ByteArray? {
        if (!mermaidService.isMermaidCliAvailable()) return null
        return suspendRunCatching {
            mermaidService.convertToPng(diagram, theme = "default", backgroundColor = "#ffffff")
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
