/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsOutputLine

/**
 * Collects the output of a running write action for [onChange], as a terminal shows it: a line that git redraws
 * is replaced by the line that follows it, and color codes are removed. Leading blank lines are skipped. Only the last
 * [MAX_LINES] lines are kept, after a `…` line when some were dropped. Git's two reading threads call [accept], so it
 * is synchronized; [onChange] runs on them. After [close], lines are ignored. [label] names the action in the log.
 */
internal class GitWriteOutput(
    private val label: String,
    private val onChange: (List<String>) -> Unit,
) {
    private val lines = ArrayDeque<String>()
    private var isLastRedrawn = false
    private var hasDropped = false
    private var isClosed = false

    @Synchronized
    fun accept(line: VcsOutputLine) {
        if (isClosed) return
        val text = line.text.replace(ESCAPE_SEQUENCE, "").trimEnd()
        if (!line.isRedrawn) log.debug("[git-write] {}: {}", label, text)
        when {
            isLastRedrawn && text.isEmpty() -> isLastRedrawn = line.isRedrawn

            isLastRedrawn -> {
                lines[lines.lastIndex] = text
                isLastRedrawn = line.isRedrawn
            }

            text.isEmpty() && (line.isRedrawn || lines.isEmpty()) -> return

            else -> {
                lines.addLast(text)
                isLastRedrawn = line.isRedrawn
                if (lines.size > MAX_LINES) {
                    lines.removeFirst()
                    hasDropped = true
                }
            }
        }
        onChange(if (hasDropped) listOf("…") + lines else lines.toList())
    }

    /** Ignores the lines that still arrive, from a reading thread that outlived the write. */
    @Synchronized
    fun close() {
        isClosed = true
    }

    companion object {
        const val MAX_LINES = 500
        private val ESCAPE_SEQUENCE = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")
        private val log = logger<GitWriteOutput>()
    }
}
