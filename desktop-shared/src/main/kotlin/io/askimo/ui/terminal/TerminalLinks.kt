/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import com.jediterm.terminal.model.hyperlinks.HyperlinkFilter
import com.jediterm.terminal.model.hyperlinks.LinkResult
import com.jediterm.terminal.model.hyperlinks.LinkResultItem
import com.jediterm.terminal.ui.hyperlinks.LinkInfoEx
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.util.Platform
import java.awt.Desktop
import java.awt.EventQueue
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.io.File
import java.net.URI
import java.util.Collections
import java.util.WeakHashMap
import javax.swing.JComponent
import javax.swing.JWindow
import javax.swing.SwingUtilities

private val log = currentFileLogger()

private val terminalUrlRegex = Regex("""\bhttps?://[^\s<>"'`]+""")
private val terminalPathRegex = Regex(
    """(?<![\w~])(?:[A-Za-z]:)?(?:~[/\\]|\.\.?[/\\]|[/\\])?(?:[\w.@+-]+[/\\])*[\w@+-]+\.[A-Za-z0-9]{1,12}(?::\d+(?::\d+)?)?""",
)
private val trailingUrlPunctuation = ".,;:!?'\")]}>"
private val lineAndColumnSuffix = Regex(""":\d+(?::\d+)?$""")

internal sealed interface TerminalLinkTarget {
    data class Url(val value: String) : TerminalLinkTarget
    data class FilePath(val file: File) : TerminalLinkTarget
}

internal data class TerminalLinkMatch(
    val start: Int,
    val end: Int,
    val target: TerminalLinkTarget,
)

internal fun findTerminalLinks(line: String, baseDirectories: List<File>): List<TerminalLinkMatch> {
    val links = mutableListOf<TerminalLinkMatch>()
    val urlRanges = mutableListOf<IntRange>()

    terminalUrlRegex.findAll(line).forEach { match ->
        val url = match.value.trimEnd { it in trailingUrlPunctuation }
        if (url.isNotEmpty()) {
            links += TerminalLinkMatch(
                start = match.range.first,
                end = match.range.first + url.length,
                target = TerminalLinkTarget.Url(url),
            )
        }
        urlRanges += match.range
    }

    terminalPathRegex.findAll(line).forEach { match ->
        if (urlRanges.any { it.first <= match.range.last && match.range.first <= it.last }) return@forEach
        val path = match.value.replace(lineAndColumnSuffix, "")
        val file = resolveTerminalFile(path, baseDirectories) ?: return@forEach
        links += TerminalLinkMatch(
            start = match.range.first,
            end = match.range.last + 1,
            target = TerminalLinkTarget.FilePath(file),
        )
    }

    return links.sortedBy(TerminalLinkMatch::start)
}

private fun resolveTerminalFile(path: String, baseDirectories: List<File>): File? {
    val expandedPath = when {
        path == "~" -> System.getProperty("user.home")

        path.startsWith("~/") || path.startsWith("~\\") ->
            System.getProperty("user.home") + path.substring(1)

        path.startsWith("~") -> return null

        else -> path
    }
    val file = File(expandedPath)
    if (file.isAbsolute) return file.takeIf(File::isFile)?.canonicalFile
    return baseDirectories.asSequence()
        .map { File(it, expandedPath) }
        .firstOrNull(File::isFile)
        ?.canonicalFile
}

/**
 * Detects URLs and existing file paths in terminal output. File paths are resolved relative to
 * the terminal's current working directory, with its initial working directory as a fallback.
 */
internal class TerminalLinkFilter(
    private val initialDirectory: File,
    private val shellPid: Long?,
) : HyperlinkFilter {
    private val hint = TerminalLinkHint()

    @Volatile
    private var cachedShellDirectory: File? = null

    @Volatile
    private var shellDirectoryCheckedAt = 0L

    override fun apply(line: String): LinkResult? {
        if (!terminalPathRegex.containsMatchIn(line)) {
            val urls = findTerminalLinks(line, emptyList())
            if (urls.isEmpty()) return null
            return LinkResult(
                urls.map { match ->
                    LinkResultItem(match.start, match.end, linkInfo(match.target))
                },
            )
        }
        val matches = findTerminalLinks(line, baseDirectories())
        if (matches.isEmpty()) return null
        return LinkResult(
            matches.map { match ->
                LinkResultItem(match.start, match.end, linkInfo(match.target))
            },
        )
    }

    private fun baseDirectories(): List<File> {
        val now = System.currentTimeMillis()
        if (shellPid != null && now - shellDirectoryCheckedAt >= SHELL_DIRECTORY_CACHE_MILLIS) {
            cachedShellDirectory = processWorkingDirectory(shellPid)
            shellDirectoryCheckedAt = now
        }
        return listOfNotNull(cachedShellDirectory, initialDirectory).distinct()
    }

    private fun linkInfo(target: TerminalLinkTarget): com.jediterm.terminal.model.hyperlinks.LinkInfo {
        val builder = LinkInfoEx.Builder()
            .setNavigateCallback {
                when (target) {
                    is TerminalLinkTarget.Url -> openTarget(target)

                    is TerminalLinkTarget.FilePath -> if (isModifierClick()) {
                        hint.hide()
                        openTarget(target)
                    }
                }
            }
        if (target is TerminalLinkTarget.FilePath) {
            builder.setHoverConsumer(object : LinkInfoEx.HoverConsumer {
                override fun onMouseEntered(hostComponent: JComponent, linkBounds: Rectangle) {
                    hint.show(
                        hostComponent,
                        linkBounds,
                        LocalizationManager.getString("terminal.link.hint.file", Platform.modifierKey),
                    )
                }

                override fun onMouseExited() {
                    hint.hide()
                }
            })
        }
        return builder.build()
    }

    private companion object {
        const val SHELL_DIRECTORY_CACHE_MILLIS = 2_000L
    }
}

private class TerminalLinkHint {
    private var window: JWindow? = null
    private val hostsWithListeners = Collections.newSetFromMap(WeakHashMap<JComponent, Boolean>())
    private val hideListener = object : MouseAdapter() {
        override fun mousePressed(e: MouseEvent) = hide()
        override fun mouseWheelMoved(e: MouseWheelEvent) = hide()
    }

    fun show(host: JComponent, linkBounds: Rectangle, text: String) {
        hide()
        if (!host.isShowing) return
        if (hostsWithListeners.add(host)) {
            host.addMouseListener(hideListener)
            host.addMouseWheelListener(hideListener)
        }

        val tooltip = host.createToolTip().apply { tipText = text }
        val location = Point(linkBounds.x, linkBounds.y + linkBounds.height + HINT_OFFSET)
        SwingUtilities.convertPointToScreen(location, host)
        window = JWindow(SwingUtilities.getWindowAncestor(host)).apply {
            type = Window.Type.POPUP
            focusableWindowState = false
            contentPane.add(tooltip)
            pack()
            setLocation(location)
            isVisible = true
        }
    }

    fun hide() {
        window?.dispose()
        window = null
    }

    private companion object {
        const val HINT_OFFSET = 4
    }
}

private fun isModifierClick(): Boolean {
    val event = EventQueue.getCurrentEvent() as? InputEvent ?: return false
    return (event.modifiersEx and Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx) != 0
}

private fun openTarget(target: TerminalLinkTarget) {
    when (target) {
        is TerminalLinkTarget.Url -> runCatching {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                error("Opening links is not supported on this system")
            }
            Desktop.getDesktop().browse(URI(target.value))
        }.onFailure { error ->
            log.error("[terminal] failed to open URL {}", target.value, error)
        }

        is TerminalLinkTarget.FilePath -> EventBus.post(OpenFileInEditorEvent(target.file.absolutePath))
    }
}

private fun processWorkingDirectory(pid: Long): File? = runCatching {
    when {
        Platform.isLinux -> File("/proc/$pid/cwd").canonicalFile

        Platform.isMac -> {
            val process = ProcessBuilder("/usr/sbin/lsof", "-a", "-d", "cwd", "-p", pid.toString(), "-Fn")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output.lineSequence()
                .firstOrNull { it.startsWith("n") }
                ?.substring(1)
                ?.let(::File)
                ?.canonicalFile
        }

        else -> null
    }
}.getOrNull()?.takeIf(File::isDirectory)
