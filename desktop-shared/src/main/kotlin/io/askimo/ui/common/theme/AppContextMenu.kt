/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.rememberPopupPositionProviderAtPosition
import io.askimo.ui.common.terminal.freezeTerminalWhileShown

/**
 * A context menu item with an optional [icon], [shortcut] and [group] (a divider separates groups). [description] is a
 * second, dimmer line under the label; a disabled item uses it for its reason, since a menu has no tooltips.
 */
open class AppContextMenuItem(
    label: String,
    val icon: ImageVector? = null,
    val shortcut: String? = null,
    val group: String? = null,
    enabled: Boolean = true,
    val description: String? = null,
    onClick: () -> Unit,
) : ContextMenuItem(label, enabled, onClick)

/** How much a description dims the label's color, which is itself dimmer when the item is disabled. */
private const val DESCRIPTION_ALPHA = 0.7f

class AppContextSubmenuItem(
    label: String,
    val items: List<AppContextMenuItem>,
    icon: ImageVector? = null,
    group: String? = null,
) : AppContextMenuItem(
    label = label,
    icon = icon,
    group = group,
    enabled = items.isNotEmpty(),
    onClick = {},
)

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
        freezeTerminalWhileShown()

        val keyNavigation = remember { MenuKeyNavigation() }
        Popup(
            popupPositionProvider = rememberPopupPositionProviderAtPosition(status.rect.center),
            onDismissRequest = close,
            properties = PopupProperties(focusable = true),
            onKeyEvent = keyNavigation::onKeyEvent,
        ) {
            keyNavigation.focusManager = LocalFocusManager.current
            keyNavigation.inputModeManager = LocalInputModeManager.current
            appPopupTheme {
                menuSurface {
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
private fun menuSurface(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = AppColors.popupContainerColor(),
        tonalElevation = AppColors.popupSurfaceTonalElevation,
        shadowElevation = MenuDefaults.ShadowElevation,
        border = AppColors.popupBorderStroke(),
        content = content,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun contextMenuEntries(
    entries: List<ContextMenuItem>,
    onItemClick: (ContextMenuItem) -> Unit,
) {
    val hasIcons = entries.any { (it as? AppContextMenuItem)?.icon != null }
    var openSubmenuIndex by remember { mutableStateOf<Int?>(null) }
    Column(modifier = Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState())) {
        entries.forEachIndexed { index, item ->
            val appItem = item as? AppContextMenuItem
            val submenu = item as? AppContextSubmenuItem
            if (index > 0 && appItem?.group != (entries[index - 1] as? AppContextMenuItem)?.group) {
                HorizontalDivider()
            }
            val shortcut = appItem?.shortcut
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onPointerEvent(PointerEventType.Enter) {
                        openSubmenuIndex = index.takeIf { submenu?.enabled == true }
                    },
            ) {
                val description = appItem?.description
                AppComponents.menuItem(
                    text = {
                        if (description == null) {
                            AppComponents.menuItemLabel(item.label)
                        } else {
                            Column {
                                AppComponents.menuItemLabel(item.label)
                                Text(
                                    text = description,
                                    color = LocalContentColor.current.copy(alpha = DESCRIPTION_ALPHA),
                                )
                            }
                        }
                    },
                    onClick = {
                        if (submenu != null) {
                            openSubmenuIndex = index
                        } else {
                            onItemClick(item)
                        }
                    },
                    leadingIcon = if (hasIcons) {
                        { menuItemIcon(appItem?.icon) }
                    } else {
                        null
                    },
                    trailingIcon = when {
                        submenu != null -> {
                            { Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        }

                        shortcut != null -> {
                            { Text(shortcut, style = AppTextStyles.hint, maxLines = 1, softWrap = false) }
                        }

                        else -> null
                    },
                    enabled = item.enabled,
                    colors = AppColors.menuItemColors(),
                )
                if (submenu != null && openSubmenuIndex == index) {
                    Popup(
                        popupPositionProvider = SubmenuPositionProvider,
                        properties = PopupProperties(focusable = false),
                    ) {
                        menuSurface {
                            contextMenuEntries(submenu.items, onItemClick)
                        }
                    }
                }
            }
        }
    }
}

private object SubmenuPositionProvider : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (anchorBounds.right + popupContentSize.width <= windowSize.width) {
            anchorBounds.right
        } else {
            (anchorBounds.left - popupContentSize.width).coerceAtLeast(0)
        }
        val y = anchorBounds.top.coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0))
        return IntOffset(x, y)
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
