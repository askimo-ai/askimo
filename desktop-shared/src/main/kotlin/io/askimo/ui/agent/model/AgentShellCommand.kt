/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

/**
 * Commands that the app shell (menu bar and global shortcuts) sends to the Agent workspace.
 *
 * A shortcut press reaches the shell once: a Compose key handler that returns true consumes the
 * AWT event, and only an unconsumed event (e.g. focus in the Swing terminal) falls through to the
 * AWT menu accelerator. On macOS the native NSMenu ignores key equivalents while an AWT window is
 * key, leaving dispatch to Java.
 */
enum class AgentShellCommand {
    /** Find in the file open in the editor. */
    FIND,

    /** Replace in the file open in the editor. */
    REPLACE,
    FIND_IN_FILES,
    REPLACE_IN_FILES,
    GO_TO_FILE,

    /** Go to the declaration of the symbol at the editor caret. */
    GO_TO_DEFINITION,

    /** List the usages of the symbol at the editor caret. */
    FIND_USAGES,
}

/** [id] increases with every request, so a repeated command is delivered again. */
data class AgentShellCommandRequest(
    val id: Int,
    val command: AgentShellCommand,
)
