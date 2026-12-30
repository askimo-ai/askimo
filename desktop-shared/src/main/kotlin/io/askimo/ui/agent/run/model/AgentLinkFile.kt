/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.util.parseFileUrl
import io.askimo.ui.common.ui.isLocalFileLink
import java.io.File
import java.net.URLDecoder

internal fun resolveAgentLinkFile(destination: String, workspaceRoot: File): File? {
    if (!isLocalFileLink(destination)) return null
    if (destination.startsWith("file://", ignoreCase = true)) {
        // file:// URLs are always absolute, even when Windows sees no drive letter (e.g. file:///tmp/a.md).
        return try {
            File(parseFileUrl(destination).filePath).absoluteFile.normalize()
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    val pathPart = destination.substringBefore('#').substringBefore('?')
    if (pathPart.isBlank()) return null
    val path = try {
        URLDecoder.decode(pathPart.replace("+", "%2B"), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val target = File(path)
    return (if (target.isAbsolute) target else File(workspaceRoot, path)).absoluteFile.normalize()
}
