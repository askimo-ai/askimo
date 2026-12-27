/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.footer

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import io.askimo.ui.common.theme.Spacing

/**
 * Footer row with a start slot pinned left, a center slot centered in the row, and an end slot
 * pinned right. The end slot is measured first; the center slot shifts left rather than overlap
 * it, and the start slot only gets the width left before the center (or end) slot, so long start
 * content (e.g. a breadcrumb) truncates instead of drawing underneath the other slots.
 */
@Composable
fun footerContentLayout(
    start: @Composable () -> Unit,
    center: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = Spacing.medium,
) {
    Layout(
        content = {
            Box(contentAlignment = Alignment.CenterStart) { start() }
            Box(contentAlignment = Alignment.Center) { center() }
            Box(contentAlignment = Alignment.CenterEnd) { end() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)

        if (!constraints.hasBoundedWidth) {
            val placeables = measurables.map { it.measure(loose) }
            val height = placeables.maxOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(placeables.sumOf { it.width } + gap * placeables.lastIndex, height) {
                var x = 0
                placeables.forEach { placeable ->
                    placeable.place(x, (height - placeable.height) / 2)
                    x += placeable.width + gap
                }
            }
        } else {
            val (startMeasurable, centerMeasurable, endMeasurable) = measurables
            val width = constraints.maxWidth

            val endPlaceable = endMeasurable.measure(loose)
            val endX = width - endPlaceable.width
            val beforeEnd = endX - if (endPlaceable.width > 0) gap else 0

            val centerPlaceable = centerMeasurable.measure(loose.copy(maxWidth = beforeEnd.coerceAtLeast(0)))
            val centerX = ((width - centerPlaceable.width) / 2)
                .coerceAtMost(beforeEnd - centerPlaceable.width)
                .coerceAtLeast(0)

            val startLimit = if (centerPlaceable.width > 0) centerX - gap else beforeEnd
            val startPlaceable = startMeasurable.measure(loose.copy(maxWidth = startLimit.coerceAtLeast(0)))

            val height = maxOf(startPlaceable.height, centerPlaceable.height, endPlaceable.height)
                .coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) {
                startPlaceable.place(0, (height - startPlaceable.height) / 2)
                centerPlaceable.place(centerX, (height - centerPlaceable.height) / 2)
                endPlaceable.place(endX, (height - endPlaceable.height) / 2)
            }
        }
    }
}
