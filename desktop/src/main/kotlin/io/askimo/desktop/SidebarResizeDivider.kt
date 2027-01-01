/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.shell.navigationSidebarFractionAfterDrag
import java.awt.Cursor

internal const val SIDEBAR_RESIZE_DIVIDER_TAG = "sidebarResizeDivider"

/**
 * Draggable divider between the navigation sidebar and the main content.
 *
 * The drag handler outlives recompositions, so it reads the shell width and the current
 * fraction through getters: consecutive drag events must build on the latest fraction even
 * before the parent recomposes.
 */
@Composable
internal fun sidebarResizeDivider(
    shellWidthPx: () -> Int,
    widthFraction: () -> Float,
    onWidthFractionChange: (Float) -> Unit,
) {
    val currentShellWidthPx by rememberUpdatedState(shellWidthPx)
    val currentWidthFraction by rememberUpdatedState(widthFraction)
    val currentOnWidthFractionChange by rememberUpdatedState(onWidthFractionChange)
    Box(
        modifier = Modifier
            .testTag(SIDEBAR_RESIZE_DIVIDER_TAG)
            .width(8.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    val shellWidth = currentShellWidthPx().toDp()
                    if (shellWidth > 0.dp) {
                        currentOnWidthFractionChange(
                            navigationSidebarFractionAfterDrag(
                                shellWidth = shellWidth,
                                fraction = currentWidthFraction(),
                                delta = dragAmount.x.toDp(),
                            ),
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight(0.1f),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .size(2.dp)
                        .background(
                            AppColors.tertiaryIconColor(),
                            shape = CircleShape,
                        ),
                )
            }
        }
    }
}
