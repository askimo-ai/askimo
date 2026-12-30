/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.DefaultThemeSeed
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePaletteStyle
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.detectMacOSDarkMode
import io.askimo.ui.common.theme.parseAccentColor
import io.askimo.ui.common.theme.toAccentHex
import io.askimo.ui.common.ui.clickableCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.swing.JColorChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private data class PaletteStyleOption(
    val style: ThemePaletteStyle,
    val titleKey: String,
    val descriptionKey: String,
)

private val paletteStyleOptions = listOf(
    PaletteStyleOption(
        style = ThemePaletteStyle.BALANCED,
        titleKey = "settings.appearance.palette.balanced",
        descriptionKey = "settings.appearance.palette.balanced.description",
    ),
    PaletteStyleOption(
        style = ThemePaletteStyle.VIBRANT,
        titleKey = "settings.appearance.palette.vibrant",
        descriptionKey = "settings.appearance.palette.vibrant.description",
    ),
    PaletteStyleOption(
        style = ThemePaletteStyle.LITERAL,
        titleKey = "settings.appearance.palette.literal",
        descriptionKey = "settings.appearance.palette.literal.description",
    ),
    PaletteStyleOption(
        style = ThemePaletteStyle.SOFT,
        titleKey = "settings.appearance.palette.soft",
        descriptionKey = "settings.appearance.palette.soft.description",
    ),
)

/** The input is flagged as invalid only once the user has typed something that is not a hex color. */
internal fun isAccentInputInvalid(input: String, parsed: Color?): Boolean = input.isNotBlank() && parsed == null

/**
 * A preset is marked when the typed (or saved) hex matches it. With no accent at all, the preset
 * equal to the default theme seed is marked instead.
 */
internal fun isAccentPresetSelected(
    preset: AccentPreset,
    normalizedInput: String?,
    savedAccentHex: String?,
    accentInput: String,
): Boolean = normalizedInput == preset.hex ||
    (savedAccentHex == null && accentInput.isBlank() && preset.color == DefaultThemeSeed)

internal fun isDarkAccentPreview(mode: ThemeMode, systemIsDark: () -> Boolean = ::detectMacOSDarkMode): Boolean = when (mode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> systemIsDark()
}

@Composable
internal fun accentColorSection() {
    val savedAccentHex by ThemePreferences.accentColorHex.collectAsState()
    val selectedPaletteStyle by ThemePreferences.themePaletteStyle.collectAsState()
    val currentThemeMode by ThemePreferences.themeMode.collectAsState()
    var accentInput by remember(savedAccentHex) { mutableStateOf(savedAccentHex.orEmpty()) }
    val parsedAccent = remember(accentInput) { parseAccentColor(accentInput) }
    val normalizedInput = remember(accentInput) { parseAccentColor(accentInput)?.let(::toAccentHex) }

    accentDebouncedApply(accentInput, parsedAccent, normalizedInput, savedAccentHex)

    Text(
        text = stringResource("settings.appearance.accent"),
        style = AppTextStyles.sectionTitle,
    )
    Text(
        text = stringResource("settings.appearance.accent.description"),
        style = AppTextStyles.caption,
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            accentInputRow(
                accentInput = accentInput,
                parsedAccent = parsedAccent,
                canReset = savedAccentHex != null,
                onInputChange = { accentInput = it.trim() },
                onAccentPicked = { hex ->
                    accentInput = hex
                    ThemePreferences.setAccentColorHex(hex)
                },
                onReset = {
                    ThemePreferences.setAccentColorHex(null)
                    accentInput = ""
                },
            )

            Text(
                text = stringResource("settings.appearance.accent.presets"),
                style = AppTextStyles.groupTitle,
            )

            // Preset tiles — apply immediately on click
            accentPresetGrid(
                normalizedInput = normalizedInput,
                savedAccentHex = savedAccentHex,
                accentInput = accentInput,
                onSelect = { preset ->
                    accentInput = preset.hex
                    ThemePreferences.setAccentColorHex(preset.hex)
                },
            )

            // Preview swatches — always reflect what would be applied
            accentPreviewSwatches(
                parsedAccent = parsedAccent,
                isDark = isDarkAccentPreview(currentThemeMode),
                paletteStyle = selectedPaletteStyle,
            )
        }
    }

    accentPaletteStyleSection(selectedPaletteStyle)
}

/**
 * Applies a valid hex 300 ms after the user stops typing. Presets and the color picker bypass
 * this and apply immediately.
 */
@Composable
private fun accentDebouncedApply(
    accentInput: String,
    parsedAccent: Color?,
    normalizedInput: String?,
    savedAccentHex: String?,
) {
    LaunchedEffect(accentInput) {
        if (parsedAccent != null && normalizedInput != savedAccentHex) {
            delay(300.milliseconds)
            ThemePreferences.setAccentColorHex(normalizedInput)
        }
    }
}

@Composable
internal fun accentInputRow(
    accentInput: String,
    parsedAccent: Color?,
    canReset: Boolean,
    onInputChange: (String) -> Unit,
    onAccentPicked: (String) -> Unit,
    onReset: () -> Unit,
    pickColor: suspend (initial: Color?, title: String) -> Color? = ::pickAccentColor,
) {
    val pickerTitle = stringResource("settings.appearance.accent.pick.title")
    val scope = rememberCoroutineScope()

    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        accentHexField(accentInput, parsedAccent, onInputChange)

        secondaryButton(
            onClick = {
                scope.launch {
                    pickColor(parsedAccent, pickerTitle)?.let { onAccentPicked(toAccentHex(it)) }
                }
            },
        ) {
            Text(stringResource("settings.appearance.accent.pick"))
        }

        if (canReset) {
            secondaryButton(onClick = onReset) {
                Text(stringResource("settings.appearance.accent.reset"))
            }
        }
    }
}

@Composable
private fun accentHexField(
    accentInput: String,
    parsedAccent: Color?,
    onInputChange: (String) -> Unit,
) {
    val isInvalid = isAccentInputInvalid(accentInput, parsedAccent)

    OutlinedTextField(
        value = accentInput,
        onValueChange = onInputChange,
        modifier = Modifier.widthIn(max = 300.dp),
        label = { Text(stringResource("settings.appearance.accent.label")) },
        placeholder = { Text("#0284C7") },
        singleLine = true,
        isError = isInvalid,
        supportingText = {
            if (isInvalid) {
                Text(
                    text = stringResource("settings.appearance.accent.invalid"),
                    style = AppTextStyles.caption,
                )
            }
        },
        colors = AppColors.outlinedTextFieldColors(),
    )
}

@Composable
private fun accentPresetGrid(
    normalizedInput: String?,
    savedAccentHex: String?,
    accentInput: String,
    onSelect: (AccentPreset) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        accentPresets.forEach { preset ->
            accentPresetTile(
                preset = preset,
                selected = isAccentPresetSelected(preset, normalizedInput, savedAccentHex, accentInput),
                onClick = { onSelect(preset) },
            )
        }
    }
}

@Composable
private fun accentPreviewSwatches(
    parsedAccent: Color?,
    isDark: Boolean,
    paletteStyle: ThemePaletteStyle,
) {
    val previewScheme = if (parsedAccent != null) {
        applyAccentToColorScheme(
            accent = parsedAccent,
            isDark = isDark,
            paletteStyle = paletteStyle,
        )
    } else {
        MaterialTheme.colorScheme
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        accentColorSwatch(
            AppColors.Background.navigation(previewScheme),
            stringResource("settings.appearance.accent.swatch.navigation"),
        )
        accentColorSwatch(
            previewScheme.background,
            stringResource("settings.appearance.accent.swatch.background"),
        )
        accentColorSwatch(previewScheme.primary, stringResource("settings.appearance.accent.swatch.primary"))
        accentColorSwatch(previewScheme.primaryContainer, stringResource("settings.appearance.accent.swatch.primary.container"))
        accentColorSwatch(previewScheme.onPrimaryContainer, stringResource("settings.appearance.accent.swatch.on.primary.container"))
    }
}

@Composable
private fun accentPaletteStyleSection(selectedPaletteStyle: ThemePaletteStyle) {
    Text(
        text = stringResource("settings.appearance.palette"),
        style = AppTextStyles.groupTitle,
    )
    Text(
        text = stringResource("settings.appearance.palette.description"),
        style = AppTextStyles.caption,
    )

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        paletteStyleOptions.forEach { option ->
            themeOption(
                title = stringResource(option.titleKey),
                description = stringResource(option.descriptionKey),
                icon = { },
                selected = selectedPaletteStyle == option.style,
                onClick = { ThemePreferences.setThemePaletteStyle(option.style) },
            )
        }
    }
}

@Composable
private fun accentColorSwatch(color: Color, label: String) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(color, RoundedCornerShape(6.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
        )
        Text(
            text = label,
            style = AppTextStyles.hint,
        )
    }
}

@Composable
private fun accentPresetTile(
    preset: AccentPreset,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val selectedTextColor = AppColors.Selection.content()
    Card(
        modifier = Modifier
            .width(92.dp)
            .heightIn(min = 72.dp)
            .clickableCard(cornerRadius = 12.dp, onClick = onClick),
        colors = if (selected) AppColors.cardColors(AppColors.Elevation.ACCENT) else AppColors.cardColors(AppColors.Elevation.RAISED),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            horizontalAlignment = Alignment.Start,
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .background(preset.color, CircleShape)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) selectedTextColor else MaterialTheme.colorScheme.outlineVariant,
                        shape = CircleShape,
                    ),
            )

            Column(verticalArrangement = Arrangement.spacedBy(Spacing.micro)) {
                Text(
                    text = preset.label,
                    style = AppTextStyles.fieldLabel,
                    color = if (selected) selectedTextColor else AppTextStyles.primaryContent,
                )
                Text(
                    text = preset.hex,
                    style = AppTextStyles.hint,
                    color = if (selected) AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT) else AppTextStyles.secondaryContent,
                )
            }
        }
    }
}

/**
 * Shows the native color-chooser dialog and returns the picked [Color], or null if cancelled.
 */
private suspend fun pickAccentColor(initial: Color?, title: String): Color? = suspendCancellableCoroutine { continuation ->
    SwingUtilities.invokeLater {
        val initialAwt = initial?.toAwtColor() ?: UIManager.getColor("ColorChooser.swatchesDefaultRecentColor")
        val picked = JColorChooser.showDialog(
            null,
            title,
            initialAwt,
        )
        val result = picked?.let { color ->
            Color(
                red = color.red / 255f,
                green = color.green / 255f,
                blue = color.blue / 255f,
            )
        }
        if (continuation.isActive) {
            continuation.resume(result)
        }
    }
}

private fun Color.toAwtColor(): java.awt.Color {
    val r = (red * 255f).roundToInt().coerceIn(0, 255)
    val g = (green * 255f).roundToInt().coerceIn(0, 255)
    val b = (blue * 255f).roundToInt().coerceIn(0, 255)
    return java.awt.Color(r, g, b)
}
