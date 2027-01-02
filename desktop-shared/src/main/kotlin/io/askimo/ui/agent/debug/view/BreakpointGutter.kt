/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.view

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.ui.agent.common.view.awaitPrimaryClickPosition
import io.askimo.ui.agent.debug.model.BREAKPOINT_MAX_COUNT
import io.askimo.ui.agent.debug.model.BreakpointMarker
import io.askimo.ui.agent.debug.state.BreakpointGutterState
import io.askimo.ui.agent.debug.state.BreakpointNotice
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val DOT_RADIUS = 4.dp
private val DOT_OUTLINE = 1.5.dp
private const val TOOLTIP_DELAY_MILLIS = 400L
private const val NOTICE_MILLIS = 3_000L

/** Tags the area of the gutter that shows the hand pointer, present only while the pointer is over a line there. */
internal const val BREAKPOINT_GUTTER_HAND_TEST_TAG = "breakpoint-gutter-hand"

/** How a dot looks: set, set but not active in the running program, turned off, or only where a click would set one. */
internal enum class BreakpointDot { SET, UNVERIFIED, DISABLED, HOVER }

internal class BreakpointDotColors(val set: Color, val hover: Color, val disabled: Color)

@Composable
internal fun rememberBreakpointDotColors(): BreakpointDotColors {
    val set = AppColors.breakpointColor()
    val hover = AppColors.breakpointHoverColor()
    val disabled = AppColors.breakpointDisabledColor()
    return remember(set, hover, disabled) { BreakpointDotColors(set, hover, disabled) }
}

/** The dot for [marker], or null when the line has no breakpoint. */
internal fun BreakpointMarker?.dot(): BreakpointDot? = when (this) {
    null -> null
    BreakpointMarker.ACTIVE -> BreakpointDot.SET
    BreakpointMarker.UNVERIFIED -> BreakpointDot.UNVERIFIED
    BreakpointMarker.DISABLED -> BreakpointDot.DISABLED
}

/** Draws a breakpoint dot of [dot] with its left edge [left] pixels from the gutter's left and centered on [centerY]. */
internal fun DrawScope.drawBreakpointDot(left: Float, centerY: Float, dot: BreakpointDot, colors: BreakpointDotColors) {
    val radius = DOT_RADIUS.toPx()
    val center = Offset(left + radius, centerY)
    when (dot) {
        BreakpointDot.SET -> drawCircle(colors.set, radius, center)

        BreakpointDot.HOVER -> drawCircle(colors.hover, radius, center)

        BreakpointDot.DISABLED -> drawCircle(colors.disabled, radius, center)

        BreakpointDot.UNVERIFIED -> {
            val outline = DOT_OUTLINE.toPx()
            drawCircle(colors.set, radius - outline / 2, center, style = Stroke(outline))
        }
    }
}

/**
 * Toggles a breakpoint when the gutter's line-number area is clicked, and tracks the line under the pointer for the
 * hover dot. [lineAt] gives the 0-based line that starts at a y position, or null where none does (a wrapped or folded
 * line). Only a click from [numberAreaStart] to [numberAreaEnd] counts, so the fold arrows, the Git blame column and the
 * agent change markers keep theirs.
 * Does nothing when [state] is null.
 */
@Composable
internal fun Modifier.breakpointGutterInput(
    state: BreakpointGutterState?,
    numberAreaStart: Float,
    numberAreaEnd: Float = Float.POSITIVE_INFINITY,
    lineAt: (y: Float) -> Int?,
): Modifier {
    if (state == null) return this
    val currentLineAt by rememberUpdatedState(lineAt)
    val currentStart by rememberUpdatedState(numberAreaStart)
    val currentEnd by rememberUpdatedState(numberAreaEnd)
    return this
        .pointerInput(state) {
            awaitEachGesture {
                val click = awaitPrimaryClickPosition()
                val line = click?.takeIf { it.x >= currentStart && it.x < currentEnd }?.let { currentLineAt(it.y) }
                if (click != null && line != null) {
                    state.toggle(line + 1, IntOffset(click.x.roundToInt(), click.y.roundToInt()))
                }
            }
        }
        .pointerInput(state) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val position = event.changes.firstOrNull()?.position
                    if (position != null) {
                        val isOver = event.type != PointerEventType.Exit && position.x >= currentStart && position.x < currentEnd
                        state.hover(
                            line = if (isOver) currentLineAt(position.y)?.plus(1) else null,
                            position = IntOffset(position.x.roundToInt(), position.y.roundToInt()),
                        )
                    }
                }
            }
        }
}

/**
 * Shows the hand pointer over the line numbers where a click toggles a breakpoint: right of [numberAreaStart] pixels,
 * on a line where the hover dot shows. Place it first in the gutter, so the fold arrows above it keep their own pointer.
 */
@Composable
internal fun BoxScope.breakpointGutterCursor(state: BreakpointGutterState, numberAreaStart: Float) {
    if (state.hoveredLine == null) return
    val start = with(LocalDensity.current) { numberAreaStart.toDp() }
    Box(
        Modifier
            .matchParentSize()
            .padding(start = start)
            .testTag(BREAKPOINT_GUTTER_HAND_TEST_TAG)
            .pointerHoverIcon(PointerIcon.Hand),
    )
}

/**
 * The gutter's tooltips: why a hollow or gray dot doesn't stop the program, after the pointer rests on it, and the
 * notice about a click that could not add a breakpoint. Place it inside the gutter, where the pointer's position is
 * measured. [markers] are the file's breakpoints by 1-based line.
 */
@Composable
internal fun breakpointGutterTooltips(state: BreakpointGutterState, markers: Map<Int, BreakpointMarker>) {
    val hovered = state.hoveredLine
    val explained = when (hovered?.let(markers::get)) {
        BreakpointMarker.UNVERIFIED -> "debug.breakpoint.unverified"
        BreakpointMarker.DISABLED -> "debug.breakpoint.disabled"
        BreakpointMarker.ACTIVE, null -> null
    }
    var isMarkerTooltipVisible by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, explained) {
        isMarkerTooltipVisible = false
        if (explained != null) {
            delay(TOOLTIP_DELAY_MILLIS.milliseconds)
            isMarkerTooltipVisible = true
        }
    }
    if (isMarkerTooltipVisible && explained != null) tooltip(stringResource(explained), state.pointer)

    val notice = state.notice
    if (notice != null) {
        LaunchedEffect(notice) {
            delay(NOTICE_MILLIS.milliseconds)
            state.dismissNotice()
        }
        val text = when (notice) {
            BreakpointNotice.LIMIT_REACHED -> stringResource("debug.breakpoint.limit", BREAKPOINT_MAX_COUNT)
        }
        tooltip(text, state.pointer)
    }
}

@Composable
private fun tooltip(text: String, position: IntOffset) {
    val gap = with(LocalDensity.current) { 16.dp.roundToPx() }
    Popup(
        offset = position + IntOffset(gap, gap),
        properties = PopupProperties(focusable = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.small,
            shadowElevation = 4.dp,
        ) {
            Text(
                text = text,
                style = AppTextStyles.caption,
                modifier = Modifier.widthIn(max = 320.dp).padding(Spacing.small),
            )
        }
    }
}
