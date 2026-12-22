/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.ui.panelTab

/** A popup that a terminal tab shows above itself. */
internal enum class TerminalTabPopup { Menu, Rename }

/**
 * One terminal tab, built on the shared [panelTab] so it looks like every other panel tab. Click
 * selects it. Right-click or long-press opens its menu, and double-click or Rename Session in that
 * menu renames it. Popups open above the tab, because the Swing terminal below paints over any
 * Compose popup drawn in its area.
 */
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
    panelTab(
        title = title,
        selected = selected,
        onSelect = onSelect,
        onClose = onClose,
        modifier = modifier,
        onSecondaryClick = { onPopupChange(TerminalTabPopup.Menu) },
        onDoubleClick = { onPopupChange(TerminalTabPopup.Rename) },
        onLongClick = { onPopupChange(TerminalTabPopup.Menu) },
    ) {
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
