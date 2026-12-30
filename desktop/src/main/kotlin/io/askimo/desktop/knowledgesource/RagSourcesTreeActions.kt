/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import io.askimo.core.logging.currentFileLogger
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI

private val log = currentFileLogger()

internal fun openInFileBrowser(path: String) {
    try {
        val file = File(path)
        if (file.exists() && Desktop.isDesktopSupported()) Desktop.getDesktop().open(file)
    } catch (e: Exception) {
        log.warn("Failed to open file in browser: {}", path, e)
    }
}

internal fun openContainingFolder(filePath: String) {
    try {
        val parentFolder = File(filePath).parentFile
        if (parentFolder?.exists() == true && Desktop.isDesktopSupported()) Desktop.getDesktop().open(parentFolder)
    } catch (e: Exception) {
        log.warn("Failed to open containing folder: {}", filePath, e)
    }
}

internal fun openInBrowser(url: String) {
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) Desktop.getDesktop().browse(URI(url))
    } catch (e: Exception) {
        log.warn("Failed to open URL in browser: {}", url, e)
    }
}

internal fun copyToClipboard(text: String) {
    try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        clipboard.setContents(StringSelection(text), null)
    } catch (e: Exception) {
        log.warn("Failed to copy to clipboard", e)
    }
}
