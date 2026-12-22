/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.onClick
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import java.awt.Cursor

/** A popup that a terminal tab shows above itself. */
internal enum class TerminalTabPopup { Menu, Rename }

/**
 * One terminal tab. Click selects it. Right-click or long-press opens its menu, and double-click
 * or Rename Session in that menu renames it. Popups open above the tab, because the Swing
 * terminal below paints over any Compose popup drawn in its area.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun terminalTab(
    title: String,
    selected: Boolean,
    popup: TerminalTabPopup?,
    onPopupChange: (TerminalTabPopup?) -> Unit,
    onSelect: () -> Unit,
    onRename: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Popups anchor to this Box, so they line up with the whole tab rather than its title.
    Box(modifier = modifier, propagateMinConstraints = true) {
        Tab(
            selected = selected,
            onClick = onSelect,
            modifier = Modifier.onClick(
                matcher = PointerMatcher.mouse(PointerButton.Secondary),
                onClick = { onPopupChange(TerminalTabPopup.Menu) },
            ),
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Text(
                        text = title,
                        style = AppTextStyles.body,
                        modifier = Modifier.combinedClickable(
                            onClick = onSelect,
                            onDoubleClick = { onPopupChange(TerminalTabPopup.Rename) },
                            onLongClick = { onPopupChange(TerminalTabPopup.Menu) },
                        ),
                    )

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(24.dp)
                            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR))),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close tab",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            },
        )

        when (popup) {
            TerminalTabPopup.Menu -> terminalTabMenu(
                onRename = { onPopupChange(TerminalTabPopup.Rename) },
                onClose = {
                    onPopupChange(null)
                    onClose()
                },
                onDismiss = { onPopupChange(null) },
            )

            TerminalTabPopup.Rename -> terminalTabRenamePopup(
                currentTitle = title,
                onRename = { newTitle ->
                    onRename(newTitle)
                    onPopupChange(null)
                },
                onDismiss = { onPopupChange(null) },
            )

            null -> Unit
        }
    }
}

@Composable
private fun terminalTabMenu(
    onRename: () -> Unit,
    onClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppComponents.anchoredPopup(
        positionProvider = rememberAboveAnchorPositionProvider(),
        onDismissRequest = onDismiss,
        modifier = Modifier.width(IntrinsicSize.Max),
        shape = MenuDefaults.shape,
    ) {
        AppComponents.menuItem(
            text = { Text(stringResource("terminal.tab.rename")) },
            onClick = onRename,
            colors = AppColors.menuItemColors(),
        )
        AppComponents.menuItem(
            text = { Text(stringResource("action.close")) },
            onClick = onClose,
            colors = AppColors.menuItemColors(),
        )
    }
}
