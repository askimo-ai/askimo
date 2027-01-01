/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.ui.themedTooltip

private val MEMORY_CHIP_SIZE = 20.dp
private val MEMORY_CHIP_STROKE = 2.5.dp

/**
 * Circular arc chip showing memory utilisation.
 *
 * - Arc colour: [MemoryPressureLevel.NORMAL] → primary, WARNING → amber, CRITICAL → error.
 * - Clickable at WARNING/CRITICAL (calls [onCompress]).
 * - Replaced by a [CircularProgressIndicator] while [isCompressing].
 */
@Composable
internal fun memoryUsageChip(
    utilization: Float,
    pressureLevel: MemoryPressureLevel,
    isCompressing: Boolean,
    isContextSizeLearned: Boolean,
    onCompress: (() -> Unit)?,
    usedTokens: Int = 0,
    budgetTokens: Int = 0,
) {
    val fillColor = when (pressureLevel) {
        MemoryPressureLevel.NORMAL -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        MemoryPressureLevel.WARNING -> Color(0xFFF59E0B)
        MemoryPressureLevel.CRITICAL -> MaterialTheme.colorScheme.error
    }
    val texts = MemoryChipTexts(
        compressing = stringResource("memory.pressure.compressing"),
        unknownContext = stringResource("memory.pressure.chip.tooltip.unknown"),
        normal = stringResource("memory.pressure.chip.tooltip.normal"),
        warning = stringResource("memory.pressure.chip.tooltip.warning"),
        critical = stringResource("memory.pressure.chip.tooltip.critical"),
    )
    val tooltip = memoryChipTooltip(texts, utilization, pressureLevel, isCompressing, isContextSizeLearned, usedTokens, budgetTokens)
    val compressModifier = if (onCompress != null && isMemoryChipClickable(pressureLevel, isCompressing, isContextSizeLearned, canCompress = true)) {
        Modifier
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCompress)
            .pointerHoverIcon(PointerIcon.Hand)
    } else {
        Modifier
    }

    themedTooltip(text = tooltip) {
        Box(modifier = Modifier.size(MEMORY_CHIP_SIZE).then(compressModifier), contentAlignment = Alignment.Center) {
            when {
                isCompressing -> CircularProgressIndicator(
                    modifier = Modifier.size(MEMORY_CHIP_SIZE),
                    strokeWidth = MEMORY_CHIP_STROKE,
                    color = fillColor,
                )

                !isContextSizeLearned -> unknownContextRing()

                else -> utilizationRing(utilization, fillColor)
            }
        }
    }
}

/** Context size not yet calibrated: a dashed ring with a "?" label. */
@Composable
private fun unknownContextRing() {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier = Modifier.size(MEMORY_CHIP_SIZE)) {
        val dashed = PathEffect.dashPathEffect(floatArrayOf(4f, 3f), 0f)
        drawRing(trackColor, sweepAngle = 360f, Stroke(width = MEMORY_CHIP_STROKE.toPx(), cap = StrokeCap.Round, pathEffect = dashed))
    }
    Text(
        text = "?",
        style = AppTextStyles.badge.copy(color = AppColors.contentColorFor(AppColors.Elevation.ACCENT)),
    )
}

/** A full track with an arc proportional to [utilization]. */
@Composable
private fun utilizationRing(utilization: Float, fillColor: Color) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier = Modifier.size(MEMORY_CHIP_SIZE)) {
        val stroke = Stroke(width = MEMORY_CHIP_STROKE.toPx(), cap = StrokeCap.Round)
        drawRing(trackColor, sweepAngle = 360f, stroke)
        if (utilization > 0f) {
            drawRing(fillColor, sweepAngle = 360f * utilization, stroke)
        }
    }
}

private fun DrawScope.drawRing(color: Color, sweepAngle: Float, stroke: Stroke) {
    drawArc(color = color, startAngle = -90f, sweepAngle = sweepAngle, useCenter = false, style = stroke)
}
