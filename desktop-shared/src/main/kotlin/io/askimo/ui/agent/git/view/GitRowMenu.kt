/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppContextMenuRepresentation
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip

/**
 * A row's context menu (R20), which opens at a right-click on the row, or below the row's ⋮ button
 * ([gitRowMenuButton]). Neither changes the selection.
 */
internal class GitRowMenu {
    val state = ContextMenuState()
    var row: LayoutCoordinates? = null
    var button: LayoutCoordinates? = null

    val isOpen: Boolean get() = state.status is ContextMenuState.Status.Open

    fun openAt(position: Offset) {
        state.status = ContextMenuState.Status.Open(Rect(position, 0f))
    }

    /** Opens the menu at the ⋮ button's bottom-left corner. */
    fun openAtButton() {
        val row = row?.takeIf { it.isAttached } ?: return
        val button = button?.takeIf { it.isAttached } ?: return
        openAt(row.localBoundingBoxOf(button, clipBounds = false).bottomLeft)
    }
}

/**
 * Wraps a row in [content] with the context menu of [menu]: a right-click opens it there, before the row sees the
 * press, so the row is not selected. [entries] builds the items while the menu is open; an empty list shows no menu.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun gitRowWithMenu(
    menu: GitRowMenu?,
    entries: @Composable () -> List<AppContextMenuItem>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (menu == null) {
        Box(modifier = modifier) { content() }
        return
    }
    Box(
        modifier = modifier
            .onGloballyPositioned { menu.row = it }
            .onPointerEvent(PointerEventType.Press, pass = PointerEventPass.Initial) { event ->
                val change = event.changes.firstOrNull()
                if (change != null && event.buttons.isSecondaryPressed) {
                    change.consume()
                    menu.openAt(change.position)
                }
            },
    ) {
        content()
        if (menu.isOpen) {
            val items = entries()
            AppContextMenuRepresentation.Representation(menu.state) { items }
        }
    }
}

/** The ⋮ button of a row with a [menu]; it opens the menu below itself, labeled [label]. */
@Composable
internal fun gitRowMenuButton(menu: GitRowMenu, label: String = stringResource("agents.workspace.gitRepo.menu.more"), testTag: String? = null) {
    val modifier = remember(menu) { Modifier.onGloballyPositioned { menu.button = it } }
    themedTooltip(text = label, placement = TooltipPlacement.RIGHT) {
        IconButton(
            onClick = menu::openAtButton,
            modifier = modifier
                .size(24.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
