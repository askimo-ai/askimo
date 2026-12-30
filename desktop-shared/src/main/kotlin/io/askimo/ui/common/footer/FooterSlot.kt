/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.footer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

@Immutable
class FooterContent(
    val start: @Composable () -> Unit = {},
    val center: @Composable () -> Unit = {},
    val end: @Composable () -> Unit = {},
)

@Stable
class FooterSlot {
    var content: FooterContent? by mutableStateOf(null)
        private set

    internal fun show(content: FooterContent) {
        this.content = content
    }

    internal fun hide(content: FooterContent) {
        if (this.content === content) this.content = null
    }
}

val LocalFooterSlot = staticCompositionLocalOf<FooterSlot?> { null }

@Composable
fun rememberFooterSlot(): FooterSlot = remember { FooterSlot() }

@Composable
internal fun provideFooterContent(
    start: @Composable () -> Unit = {},
    center: @Composable () -> Unit = {},
    end: @Composable () -> Unit = {},
) {
    val slot = LocalFooterSlot.current ?: return
    val currentStart by rememberUpdatedState(start)
    val currentCenter by rememberUpdatedState(center)
    val currentEnd by rememberUpdatedState(end)
    val content = remember {
        FooterContent(
            start = { currentStart() },
            center = { currentCenter() },
            end = { currentEnd() },
        )
    }

    DisposableEffect(slot, content) {
        slot.show(content)
        onDispose { slot.hide(content) }
    }
}
