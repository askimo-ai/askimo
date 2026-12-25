/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.awt.image.BufferedImage
import javax.swing.JComponent
import kotlin.math.ceil

/**
 * The terminal is a Swing component, which always paints over Compose content, popups included.
 * While any dialog, menu or popup is shown, the terminal panel shows a still snapshot in place of
 * the live view so the popup stays visible. The shell keeps running meanwhile.
 *
 * The shared `AppComponents` dialogs, menus and popups and the app context menu freeze it
 * themselves; a raw `Dialog` or `Popup` must call [freezeTerminalWhileShown].
 */
internal object TerminalFreeze {
    private var holders by mutableIntStateOf(0)

    val isActive: Boolean get() = holders > 0

    fun hold() {
        holders++
    }

    fun release() {
        holders--
    }
}

/**
 * Keeps the terminal frozen for as long as the caller stays in the composition. Call it from a
 * raw `Dialog` or `Popup`; the shared `AppComponents` ones already do.
 */
@Composable
fun freezeTerminalWhileShown() {
    DisposableEffect(Unit) {
        TerminalFreeze.hold()
        onDispose(TerminalFreeze::release)
    }
}

/** Shows [live], or while [frozen], a still image of it taken by [snapshot] when the freeze began. */
@Composable
internal fun freezableContent(
    frozen: Boolean,
    snapshot: () -> ImageBitmap?,
    modifier: Modifier = Modifier,
    live: @Composable () -> Unit,
) {
    Box(modifier) {
        if (frozen) {
            // Taken during composition, before the live view is removed from the window.
            val image = remember { snapshot() }
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds,
                )
            }
        } else {
            live()
        }
    }
}

/** Paints the component into an image at its screen's scale, or returns null if it has no size. */
internal fun JComponent.snapshot(): ImageBitmap? {
    if (width <= 0 || height <= 0) return null
    val scale = graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    val image = BufferedImage(ceil(width * scale).toInt(), ceil(height * scale).toInt(), BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.scale(scale, scale)
        paint(graphics)
    } finally {
        graphics.dispose()
    }
    return image.toComposeImageBitmap()
}
