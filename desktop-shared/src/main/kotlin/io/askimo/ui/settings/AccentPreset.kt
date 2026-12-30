/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.ui.graphics.Color

internal data class AccentPreset(
    val label: String,
    val hex: String,
    val color: Color,
)

internal val accentPresets = listOf(
    AccentPreset(label = "White", hex = "#FFFFFF", color = Color(0xFFFFFFFF)),
    AccentPreset(label = "Blue", hex = "#0284C7", color = Color(0xFF0284C7)),
    AccentPreset(label = "Emerald", hex = "#10B981", color = Color(0xFF10B981)),
    AccentPreset(label = "Violet", hex = "#8B5CF6", color = Color(0xFF8B5CF6)),
    AccentPreset(label = "Rose", hex = "#E11D48", color = Color(0xFFE11D48)),
    AccentPreset(label = "Amber", hex = "#F59E0B", color = Color(0xFFF59E0B)),
    AccentPreset(label = "Gray", hex = "#707070", color = Color(0xFF707070)),
    // Legacy curated theme primaries (kept as quick accent presets)
    AccentPreset(label = "Sepia", hex = "#6B4226", color = Color(0xFF6B4226)),
    AccentPreset(label = "Ocean", hex = "#0284C7", color = Color(0xFF0284C7)),
    AccentPreset(label = "Nord", hex = "#88C0D0", color = Color(0xFF88C0D0)),
    AccentPreset(label = "Sage", hex = "#4A7C59", color = Color(0xFF4A7C59)),
    AccentPreset(label = "Indigo", hex = "#818CF8", color = Color(0xFF818CF8)),
)
