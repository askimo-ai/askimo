/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation.model

import androidx.compose.ui.unit.IntOffset
import io.askimo.core.navigation.CodeLocation

/**
 * Where the editor asks to navigate from: the caret [offset] in [text], the editor's copy of
 * [path]. [anchorInWindow] is the caret's position in the window, for the definition chooser.
 */
internal data class AgentEditorNavigationTarget(
    val path: String,
    val text: String,
    val offset: Int,
    val anchorInWindow: IntOffset? = null,
)

/** What the editor asks for at the caret: from a shortcut, the context menu, a ⌘/Ctrl-click, or the menu bar. */
internal enum class AgentEditorNavigationAction { GO_TO_DEFINITION, FIND_USAGES }

/** A navigation command from the menu bar for the active editor; [id] lets a repeated command through. */
internal data class AgentEditorNavigationCommand(
    val id: Long,
    val action: AgentEditorNavigationAction,
)

internal enum class UsagesStatus { SEARCHING, COMPLETED, STOPPED, FAILED, UNAVAILABLE }

/** Why Find Usages ran instead of Go to Definition. */
internal sealed interface CodeNavigationNotice {
    val symbol: String

    data class NoDeclaration(override val symbol: String) : CodeNavigationNotice

    data class DefinitionFailed(override val symbol: String, val message: String) : CodeNavigationNotice
}

/** What Go to Definition would find for the hovered symbol, for the ⌘/Ctrl-hover tooltip. */
internal sealed interface DefinitionPreview {
    data object Searching : DefinitionPreview

    /** Declarations, best first; [relativePath] is the first one's path in the workspace. */
    data class Found(val locations: List<CodeLocation>, val relativePath: String) : DefinitionPreview

    /** No declaration, so a click shows usages. */
    data object None : DefinitionPreview

    /** Nothing reliable to show: the lookup failed, no provider could answer, or the symbol is its own declaration. */
    data object Unknown : DefinitionPreview
}

/** Go to Definition found several candidates; the user picks one near [anchorInWindow]. */
internal data class DefinitionChooser(
    val symbol: String,
    val candidates: List<CodeLocation>,
    val anchorInWindow: IntOffset?,
)
