/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import com.materialkolor.PaletteStyle

enum class ThemePaletteStyle(val materialStyle: PaletteStyle) {
    BALANCED(PaletteStyle.TonalSpot),
    VIBRANT(PaletteStyle.Vibrant),
    LITERAL(PaletteStyle.Fidelity),
    SOFT(PaletteStyle.Neutral),
    ;

    companion object {
        fun fromPreference(value: String?): ThemePaletteStyle = entries.firstOrNull { it.name == value } ?: DefaultThemePaletteStyle
    }
}
