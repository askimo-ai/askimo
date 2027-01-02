/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui.util

import androidx.compose.ui.platform.UriHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import java.awt.Desktop
import java.io.File
import java.net.URI

/**
 * Custom URI handler for desktop that properly handles file:// URLs.
 * This ensures that file links work correctly across different file types and paths.
 * Falls back to internal viewer if system cannot open the file.
 */
class CustomUriHandler(
    private val onShowFileViewer: ((title: String, filePath: String, content: String) -> Unit)? = null,
    private val onShowError: ((title: String, message: String) -> Unit)? = null,
) : UriHandler {
    private val log = logger<CustomUriHandler>()
    private var desktopProvider: () -> UriDesktop? = {
        if (Desktop.isDesktopSupported()) AwtUriDesktop(Desktop.getDesktop()) else null
    }

    internal constructor(
        onShowFileViewer: ((String, String, String) -> Unit)?,
        onShowError: ((String, String) -> Unit)?,
        desktopProvider: () -> UriDesktop?,
    ) : this(onShowFileViewer, onShowError) {
        this.desktopProvider = desktopProvider
    }

    override fun openUri(uri: String) {
        try {
            when {
                uri.startsWith("file://") -> openFileUri(uri)
                uri.startsWith("http://") || uri.startsWith("https://") -> openWebUri(uri)
                else -> log.warn("Unsupported URI scheme: $uri")
            }
        } catch (e: Exception) {
            log.error("Failed to open URI: $uri", e)
            onShowError?.invoke(
                "Error Opening Link",
                "Failed to open:\n\n$uri\n\nError: ${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    private fun openFileUri(uri: String) {
        val file = File(URI(uri).path)
        if (!file.exists()) {
            log.warn("File does not exist: ${file.absolutePath}")
            onShowError?.invoke("File Not Found", "The file does not exist:\n\n${file.absolutePath}")
            return
        }
        if (!file.isFile) {
            log.warn("Path is not a file: ${file.absolutePath}")
            onShowError?.invoke("Invalid File", "The path is not a file:\n\n${file.absolutePath}")
            return
        }

        val desktop = desktopProvider()
        var wasOpenedSuccessfully = false
        if (desktop != null && desktop.isSupported(Desktop.Action.OPEN)) {
            try {
                desktop.open(file)
                log.debug("Opened file: ${file.absolutePath}")
                wasOpenedSuccessfully = true
            } catch (e: Exception) {
                log.warn("Failed to open file with system default: ${file.absolutePath}", e)
            }
        }
        if (!wasOpenedSuccessfully) showFileInViewer(file)
    }

    private fun showFileInViewer(file: File) {
        try {
            val maxSize = 10 * 1024 * 1024
            if (file.length() > maxSize) {
                onShowError?.invoke(
                    "File Too Large",
                    "The file is too large to view internally (${file.length() / 1024 / 1024} MB).\n\n" +
                        "Please open it with an external application:\n${file.absolutePath}",
                )
                return
            }
            val content = file.readText()
            val fileName = file.name
            log.info("Opening file in internal viewer: ${file.absolutePath}")
            val title = LocalizationManager.getString("file.viewer.title.with.name", fileName)
            onShowFileViewer?.invoke(title, file.absolutePath, content)
        } catch (e: Exception) {
            log.error("Failed to read file: ${file.absolutePath}", e)
            onShowError?.invoke(
                "Cannot Read File",
                "Unable to read the file:\n\n${file.absolutePath}\n\nError: ${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    private fun openWebUri(uri: String) {
        val desktop = desktopProvider()
        if (desktop != null && desktop.isSupported(Desktop.Action.BROWSE)) {
            desktop.browse(URI(uri))
            log.debug("Opened URL in browser: $uri")
        }
    }
}

internal interface UriDesktop {
    fun isSupported(action: Desktop.Action): Boolean
    fun open(file: File)
    fun browse(uri: URI)
}

private class AwtUriDesktop(private val desktop: Desktop) : UriDesktop {
    override fun isSupported(action: Desktop.Action): Boolean = desktop.isSupported(action)
    override fun open(file: File) = desktop.open(file)
    override fun browse(uri: URI) = desktop.browse(uri)
}
