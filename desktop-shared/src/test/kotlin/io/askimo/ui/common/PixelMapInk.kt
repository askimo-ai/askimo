/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import kotlin.math.abs

/**
 * Whether some pixel is an icon's color [ink] over the background (the corner pixel): its offset from the background
 * points the way [ink] does, however much the edge anti-aliasing fades it.
 */
internal fun PixelMap.hasInkOf(ink: Color): Boolean {
    val background = this[0, 0]
    val target = floatArrayOf(ink.red - background.red, ink.green - background.green, ink.blue - background.blue)
    val targetLength = target.sumOf { (it * it).toDouble() }.toFloat()
    return (0 until height).any { y ->
        (0 until width).any { x ->
            val pixel = this[x, y]
            val offset = floatArrayOf(pixel.red - background.red, pixel.green - background.green, pixel.blue - background.blue)
            val strength = offset.indices.sumOf { (offset[it] * target[it]).toDouble() }.toFloat() / targetLength
            val residual = offset.indices.maxOf { abs(offset[it] - strength * target[it]) }
            strength > 0.5f && residual < 0.03f
        }
    }
}
