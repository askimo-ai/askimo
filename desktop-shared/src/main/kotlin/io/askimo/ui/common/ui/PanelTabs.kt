/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.onClick
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** Height of a Material tab. The strip keeps it with no tabs, so the header does not jump when the last one closes. */
private val PanelTabStripMinHeight = 48.dp

/**
 * Widest a tab's content (leading icon, title and close button) grows before its title is cut off
 * with an ellipsis. Material adds its own label padding around it.
 */
private val PanelTabContentMaxWidth = 180.dp

/**
 * Header strip shared by the bottom-panel views (Terminal, Quick Runs), so their tabs and
 * actions look and line up the same. [tabs] take the free width and [actions] stay at the right edge.
 */
@Composable
internal fun panelHeader(
    modifier: Modifier = Modifier,
    tabs: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f).heightIn(min = PanelTabStripMinHeight)) {
                tabs()
            }
            actions()
        }
    }
}

/** Scrollable row that holds [panelTab]s. Renders nothing while there are no tabs. */
@Composable
internal fun panelTabRow(
    selectedIndex: Int,
    tabCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // The tab row crashes when empty, which happens for a frame before the first tab is created.
    if (tabCount == 0) return

    // Keyed so the row recomposes when tabs are added, removed or reselected.
    key(tabCount, selectedIndex) {
        SecondaryScrollableTabRow(
            selectedTabIndex = selectedIndex.coerceIn(0, tabCount - 1),
            edgePadding = 0.dp,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            divider = {},
            modifier = modifier,
            tabs = content,
        )
    }
}

/**
 * One closable tab for a [panelTabRow]. The tab has a maximum width: a longer [title] is cut off
 * with an ellipsis and a tooltip shows it in full, while the close button always stays visible.
 *
 * Clicking selects the tab. [onSecondaryClick], [onDoubleClick] and [onLongClick] are optional
 * extras, and [popups] is where their menus and dialogs go: it is anchored to the whole tab.
 *
 * @param title Tab title; cut off with an ellipsis when too long.
 * @param selected Whether the tab is selected.
 * @param onSelect Called when the tab is clicked.
 * @param onClose Called when the close button is clicked.
 * @param modifier Applied to the box around the tab, so popups line up with the tab and not its title.
 * @param leading Optional content before the title, such as a status dot.
 * @param closeModifier Applied to the close button.
 * @param closeContentDescription Accessibility label for the close button.
 * @param onSecondaryClick Optional handler for a secondary (right) click on the tab.
 * @param onDoubleClick Optional handler for a double click on the tab title.
 * @param onLongClick Optional handler for a long click on the tab title.
 * @param popups Menus and dialogs opened from the tab, anchored to the whole tab.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun panelTab(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    closeModifier: Modifier = Modifier,
    closeContentDescription: String = stringResource("action.close"),
    onSecondaryClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    popups: @Composable () -> Unit = {},
) {
    var isTruncated by remember(title) { mutableStateOf(false) }
    val titleClick = if (onDoubleClick != null || onLongClick != null) {
        Modifier.combinedClickable(onClick = onSelect, onDoubleClick = onDoubleClick, onLongClick = onLongClick)
    } else {
        Modifier
    }
    val secondaryClick = if (onSecondaryClick != null) {
        Modifier.onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary), onClick = onSecondaryClick)
    } else {
        Modifier
    }

    // The gap between tabs is outside [modifier], so a click at the tab's corner still lands on the tab.
    Box(
        modifier = Modifier.padding(horizontal = Spacing.extraSmall).then(modifier),
        propagateMinConstraints = true,
    ) {
        Tab(
            selected = selected,
            onClick = onSelect,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).then(secondaryClick),
            text = {
                Row(
                    modifier = Modifier.widthIn(max = PanelTabContentMaxWidth),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    // The title shrinks first, because the close button is measured before it.
                    Box(modifier = Modifier.weight(1f, fill = false)) {
                        // A blank tooltip renders the content as is, so only a cut-off title gets one.
                        themedTooltip(
                            text = if (isTruncated) title else "",
                            placement = TooltipPlacement.TOP,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                            ) {
                                leading?.invoke()
                                Text(
                                    text = title,
                                    style = AppTextStyles.body,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { isTruncated = it.hasVisualOverflow },
                                    modifier = Modifier.weight(1f, fill = false).then(titleClick),
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = closeModifier
                            .size(24.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = closeContentDescription,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            },
        )

        popups()
    }
}

/** Icon button at the right edge of a [panelHeader], with a hand cursor while it is enabled. */
@Composable
internal fun panelAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = colors,
        modifier = modifier
            .size(32.dp)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
        )
    }
}
