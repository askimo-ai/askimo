/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidedValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import io.askimo.ui.common.footer.LocalFooterSlot
import io.askimo.ui.common.footer.rememberFooterSlot
import io.askimo.ui.common.i18n.provideLocalization
import io.askimo.ui.common.theme.AppContextMenuRepresentation
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.LayoutDensity
import io.askimo.ui.common.theme.LocalLayoutDensity
import io.askimo.ui.common.theme.LocalSpacing
import io.askimo.ui.common.theme.SpacingValues
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId
import java.util.Locale

/**
 * The per-window composition root shared by the main window and Agent windows: localization, density,
 * spacing, its own footer slot, the window ID and the theme. Each window gets its own footer slot, so a
 * view in one window never fills another window's footer.
 */
@Composable
fun askimoWindowContent(
    windowId: AskimoWindowId,
    locale: Locale,
    colorScheme: ColorScheme,
    fontSettings: FontSettings,
    layoutDensity: LayoutDensity,
    uriHandler: UriHandler? = null,
    useAppContextMenu: Boolean = true,
    content: @Composable () -> Unit,
) {
    provideLocalization(locale = locale) {
        val values = buildList<ProvidedValue<*>> {
            if (useAppContextMenu) add(LocalContextMenuRepresentation provides AppContextMenuRepresentation)
            add(LocalLayoutDensity provides layoutDensity)
            add(LocalSpacing provides SpacingValues(scale = layoutDensity.scale))
            add(LocalFooterSlot provides rememberFooterSlot())
            add(LocalAskimoWindowId provides windowId)
            if (uriHandler != null) add(LocalUriHandler provides uriHandler)
        }
        CompositionLocalProvider(*values.toTypedArray()) {
            askimoTheme(colorScheme = colorScheme, fontSettings = fontSettings, content = content)
        }
    }
}
