/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.rememberPopupPositionProviderAtPosition

class AppContextMenuItem(
    label: String,
    val icon: ImageVector? = null,
    val shortcut: String? = null,
    val group: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) : ContextMenuItem(label, enabled, onClick)

@OptIn(ExperimentalComposeUiApi::class)
object AppContextMenuRepresentation : ContextMenuRepresentation {
    @Composable
    override fun Representation(state: ContextMenuState, items: () -> List<ContextMenuItem>) {
        val status = state.status as? ContextMenuState.Status.Open ?: return
        val close = { state.status = ContextMenuState.Status.Closed }
        val entries = items()
        if (entries.isEmpty()) {
            SideEffect(close)
            return
        }

        val keyNavigation = remember { MenuKeyNavigation() }
        Popup(
            popupPositionProvider = rememberPopupPositionProviderAtPosition(status.rect.center),
            onDismissRequest = close,
            properties = PopupProperties(focusable = true),
            onKeyEvent = keyNavigation::onKeyEvent,
        ) {
            keyNavigation.focusManager = LocalFocusManager.current
            keyNavigation.inputModeManager = LocalInputModeManager.current
            MaterialTheme(colorScheme = AppColors.popupColorScheme()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = AppColors.popupContainerColor(),
                    tonalElevation = AppColors.popupSurfaceTonalElevation,
                    shadowElevation = MenuDefaults.ShadowElevation,
                    border = AppColors.popupBorderStroke(),
                ) {
                    contextMenuEntries(entries) { item ->
                        close()
                        item.onClick()
                    }
                }
            }
        }
    }
}

@Composable
private fun contextMenuEntries(
    entries: List<ContextMenuItem>,
    onItemClick: (ContextMenuItem) -> Unit,
) {
    val hasIcons = entries.any { (it as? AppContextMenuItem)?.icon != null }
    Column(modifier = Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState())) {
        entries.forEachIndexed { index, item ->
            val appItem = item as? AppContextMenuItem
            if (index > 0 && appItem?.group != (entries[index - 1] as? AppContextMenuItem)?.group) {
                HorizontalDivider()
            }
            val shortcut = appItem?.shortcut
            AppComponents.menuItem(
                text = { Text(item.label) },
                onClick = { onItemClick(item) },
                leadingIcon = if (hasIcons) {
                    { menuItemIcon(appItem?.icon) }
                } else {
                    null
                },
                trailingIcon = if (shortcut != null) {
                    { Text(shortcut, style = AppTextStyles.hint) }
                } else {
                    null
                },
                enabled = item.enabled,
                colors = AppColors.menuItemColors(),
            )
        }
    }
}

@Composable
private fun menuItemIcon(icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
    } else {
        Spacer(Modifier.size(16.dp))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private class MenuKeyNavigation {
    var focusManager: FocusManager? = null
    var inputModeManager: InputModeManager? = null

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val direction = when (event.key) {
            Key.DirectionDown -> FocusDirection.Next
            Key.DirectionUp -> FocusDirection.Previous
            else -> return false
        }
        inputModeManager?.requestInputMode(InputMode.Keyboard)
        focusManager?.moveFocus(direction)
        return true
    }
}
