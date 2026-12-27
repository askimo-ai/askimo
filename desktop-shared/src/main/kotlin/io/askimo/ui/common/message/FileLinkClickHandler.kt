/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.parseFilePreviewRequestEvent
import java.awt.Desktop
import java.io.File

/**
 * Builds a click handler for `file://` links rendered inside markdown messages.
 *
 * When [projectId] is non-null (project chat), the click is delegated to the in-app file
 * viewer via [EventBus]. Otherwise it falls back to opening the file with the OS default app.
 *
 * Shared by every markdown render site that needs `file://` link interception — the default
 * message body (`aiMessageBubble`) and [turnTimelineView]'s `customBody` callers.
 */
internal fun fileLinkClickHandler(projectId: String? = null): (url: String) -> Unit = { url ->
    if (url.startsWith("file://")) {
        try {
            if (projectId != null) {
                // Project chat — let the side panel handle it in the file viewer
                EventBus.post(parseFilePreviewRequestEvent(url))
            } else {
                // Non-project chat — fall back to OS file browser
                val filePath = parseFilePreviewRequestEvent(url).filePath
                val file = File(filePath)
                if (file.exists() && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(file)
                }
            }
        } catch (_: Exception) {
        }
    }
}
