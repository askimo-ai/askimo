/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.ui.unit.dp
import io.askimo.core.config.AppConfig
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.LogLevel
import io.askimo.core.logging.LoggingService
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.util.AskimoHome
import io.askimo.ui.common.preferences.PropertyFilePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.awt.GraphicsEnvironment
import java.util.Locale

object ThemePreferences {
    private val log = currentFileLogger()

    /**
     * Maximum width for the main content area (chat messages, settings panels, etc.).
     * Keeping this consistent prevents lines from becoming too long on wide displays.
     */
    val CONTENT_MAX_WIDTH = 1200.dp

    private const val THEME_MODE_KEY = "theme_mode"
    private const val LAYOUT_DENSITY_KEY = "layout_density"
    private const val UI_FONT_FAMILY_KEY = "ui_font_family"
    private const val CODE_FONT_FAMILY_KEY = "code_font_family"
    private const val FONT_SIZE_KEY = "font_size"
    private const val CUSTOM_FONT_SCALE_KEY = "custom_font_scale"
    private const val LINE_SPACING_KEY = "line_spacing"
    private const val LOCALE_KEY = "locale"
    private const val LOG_LEVEL_KEY = "log_level"
    private const val WINDOW_WIDTH_KEY = "window_width"
    private const val WINDOW_HEIGHT_KEY = "window_height"
    private const val WINDOW_X_KEY = "window_x"
    private const val WINDOW_Y_KEY = "window_y"
    private const val WINDOW_IS_MAXIMIZED_KEY = "window_is_maximized"
    private const val AI_AVATAR_PATH_KEY = "ai_avatar_path"
    private const val MAIN_SIDEBAR_WIDTH_FRACTION_KEY = "main_sidebar_width_fraction"
    private const val SETTINGS_SIDEBAR_WIDTH_FRACTION_KEY = "settings_sidebar_width_fraction"
    private const val BACKGROUND_IMAGE_KEY = "background_image"
    private const val ACCENT_COLOR_KEY = "accent_color"
    private const val THEME_PALETTE_STYLE_KEY = "theme_palette_style"

    // Device-level, not per-account: the theme and window geometry are needed before login.
    private val prefs: PropertyFilePreferences
        get() = PropertyFilePreferences(AskimoHome.profileBase().resolve("prefs/theme.properties"))

    private val _themeMode = MutableStateFlow(loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _fontSettings = MutableStateFlow(loadFontSettings())
    val fontSettings: StateFlow<FontSettings> = _fontSettings.asStateFlow()

    private val _layoutDensity = MutableStateFlow(loadLayoutDensity())
    val layoutDensity: StateFlow<LayoutDensity> = _layoutDensity.asStateFlow()

    private val _locale = MutableStateFlow(loadLocale())
    val locale: StateFlow<Locale> = _locale.asStateFlow()

    private val _logLevel = MutableStateFlow(loadLogLevel())
    val logLevel: StateFlow<LogLevel> = _logLevel.asStateFlow()

    private val _backgroundImage = MutableStateFlow(loadBackgroundImage())
    val backgroundImage: StateFlow<BackgroundImage> = _backgroundImage.asStateFlow()

    private val _accentColorHex = MutableStateFlow(loadAccentColorHex())
    val accentColorHex: StateFlow<String?> = _accentColorHex.asStateFlow()

    private val _themePaletteStyle = MutableStateFlow(loadThemePaletteStyle())
    val themePaletteStyle: StateFlow<ThemePaletteStyle> = _themePaletteStyle.asStateFlow()

    private fun loadThemeMode(): ThemeMode {
        val themeName = prefs.getString(THEME_MODE_KEY, ThemeMode.SYSTEM.name)
        return try {
            ThemeMode.valueOf(themeName)
        } catch (_: IllegalArgumentException) {
            // Migrate old palette-style values that used to be persisted in theme_mode
            ThemeMode.SYSTEM
        }
    }

    private fun loadFontSettings(): FontSettings {
        val uiFontFamily = prefs.getString(UI_FONT_FAMILY_KEY, FontSettings.SYSTEM_DEFAULT)
        val codeFontFamily = prefs.getString(CODE_FONT_FAMILY_KEY, FontSettings.SYSTEM_MONOSPACE)
        val fontSizeName = prefs.getString(FONT_SIZE_KEY, FontSize.MEDIUM.name)
        val fontSize = try {
            FontSize.valueOf(fontSizeName)
        } catch (e: IllegalArgumentException) {
            log.debug("Unknown FontSize '{}', falling back to MEDIUM", fontSizeName, e)
            FontSize.MEDIUM
        }
        val lineSpacingName = prefs.getString(LINE_SPACING_KEY, LineSpacing.NORMAL.name)
        val lineSpacing = try {
            LineSpacing.valueOf(lineSpacingName)
        } catch (e: IllegalArgumentException) {
            log.debug("Unknown LineSpacing '{}', falling back to NORMAL", lineSpacingName, e)
            LineSpacing.NORMAL
        }
        val customFontScale = prefs.get(CUSTOM_FONT_SCALE_KEY, null)?.toFloatOrNull()?.coerceIn(
            FontSettings.MIN_CUSTOM_FONT_SCALE,
            FontSettings.MAX_CUSTOM_FONT_SCALE,
        )
        return FontSettings(
            uiFontFamily = uiFontFamily,
            codeFontFamily = codeFontFamily,
            fontSize = fontSize,
            customFontScale = customFontScale,
            lineSpacing = lineSpacing,
        )
    }

    private fun loadLayoutDensity(): LayoutDensity {
        val densityName = prefs.getString(LAYOUT_DENSITY_KEY, LayoutDensity.COMFORTABLE.name)
        return LayoutDensity.fromPreference(densityName)
    }

    private fun loadLocale(): Locale {
        // AppConfig is the canonical store for the UI locale (shared, YAML-persisted)
        val savedTag = runCatching { AppConfig.currentLocale }.getOrNull()
        if (!savedTag.isNullOrBlank()) {
            val locale = normalizeLocale(
                runCatching { Locale.forLanguageTag(savedTag) }.getOrDefault(Locale.ENGLISH),
            )
            val normalizedTag = locale.toLanguageTag()
            if (normalizedTag != savedTag) {
                // Self-heal legacy persisted tags like "vi-Latn-VN" -> "vi-VN"
                AppConfig.updateField("currentLocale", normalizedTag)
            }
            LocalizationManager.setLocale(locale)
            return locale
        }
        // No preference saved — default to English
        return Locale.ENGLISH
    }

    /**
     * Strips any script/variant subtag (e.g. "Latn") from a [Locale] so persisted
     * and in-memory tags stay consistent (e.g. "en", "vi-VN") instead of forms
     * like "vi-Latn-VN" that the JVM's CLDR locale data can produce.
     */
    private fun normalizeLocale(locale: Locale): Locale {
        val language = locale.language
        val country = locale.country
        if (language.isBlank()) return locale
        return if (country.isNotEmpty()) {
            Locale.Builder().setLanguage(language).setRegion(country).build()
        } else {
            Locale.Builder().setLanguage(language).build()
        }
    }

    private fun loadLogLevel(): LogLevel {
        val levelName = prefs.getString(LOG_LEVEL_KEY, LogLevel.INFO.name)
        val level = try {
            LogLevel.valueOf(levelName)
        } catch (e: IllegalArgumentException) {
            log.debug("Unknown LogLevel '{}', falling back to INFO", levelName, e)
            LogLevel.INFO
        }

        // Apply saved log level on startup
        LoggingService.updateLogLevel(level)

        return level
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.put(THEME_MODE_KEY, mode.name)
    }

    /**
     * Dev-only: flips the *effective* appearance between light and dark — a quick way to
     * visually audit a screen in both themes.
     */
    fun toggleDarkLightMode() {
        val isEffectivelyDark = when (_themeMode.value) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> detectMacOSDarkMode()
        }
        setThemeMode(if (isEffectivelyDark) ThemeMode.LIGHT else ThemeMode.DARK)
    }

    fun setFontSettings(settings: FontSettings) {
        _fontSettings.value = settings
        prefs.put(UI_FONT_FAMILY_KEY, settings.uiFontFamily)
        prefs.put(CODE_FONT_FAMILY_KEY, settings.codeFontFamily)
        prefs.put(FONT_SIZE_KEY, settings.fontSize.name)
        if (settings.customFontScale == null) {
            prefs.remove(CUSTOM_FONT_SCALE_KEY)
        } else {
            prefs.put(
                CUSTOM_FONT_SCALE_KEY,
                settings.customFontScale
                    .coerceIn(FontSettings.MIN_CUSTOM_FONT_SCALE, FontSettings.MAX_CUSTOM_FONT_SCALE)
                    .toString(),
            )
        }
        prefs.put(LINE_SPACING_KEY, settings.lineSpacing.name)
    }

    fun setLayoutDensity(density: LayoutDensity) {
        _layoutDensity.value = density
        prefs.put(LAYOUT_DENSITY_KEY, density.name)
    }

    fun setLocale(locale: Locale) {
        val normalized = normalizeLocale(locale)
        _locale.value = normalized
        prefs.put(LOCALE_KEY, normalized.toLanguageTag())
        AppConfig.updateField("currentLocale", normalized.toLanguageTag())
        LocalizationManager.setLocale(normalized)
    }

    fun setLogLevel(level: LogLevel) {
        _logLevel.value = level
        prefs.put(LOG_LEVEL_KEY, level.name)

        // Apply log level change immediately using shared LoggingService
        LoggingService.updateLogLevel(level)
    }

    fun getAvailableSystemFonts(): List<String> {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val fonts = ge.availableFontFamilyNames.toList()
        return listOf(FontSettings.SYSTEM_DEFAULT, FontSettings.SYSTEM_MONOSPACE) + fonts.sorted()
    }

    // Window state management
    fun saveWindowState(width: Int, height: Int, x: Int, y: Int, isMaximized: Boolean) {
        prefs.putInt(WINDOW_WIDTH_KEY, width)
        prefs.putInt(WINDOW_HEIGHT_KEY, height)
        prefs.putInt(WINDOW_X_KEY, x)
        prefs.putInt(WINDOW_Y_KEY, y)
        prefs.putBoolean(WINDOW_IS_MAXIMIZED_KEY, isMaximized)
    }

    fun getWindowWidth(): Int = prefs.getInt(WINDOW_WIDTH_KEY, -1)
    fun getWindowHeight(): Int = prefs.getInt(WINDOW_HEIGHT_KEY, -1)
    fun getWindowX(): Int = prefs.getInt(WINDOW_X_KEY, -1)
    fun getWindowY(): Int = prefs.getInt(WINDOW_Y_KEY, -1)
    fun isWindowMaximized(): Boolean = prefs.getBoolean(WINDOW_IS_MAXIMIZED_KEY, true)

    // Avatar management
    fun getAIAvatarPath(): String? = prefs.get(AI_AVATAR_PATH_KEY, null)

    fun setAIAvatarPath(path: String?) {
        if (path != null) {
            prefs.put(AI_AVATAR_PATH_KEY, path)
        } else {
            prefs.remove(AI_AVATAR_PATH_KEY)
        }
    }

    // Sidebar width management
    fun getMainSidebarWidthFraction(): Float = prefs.getFloat(MAIN_SIDEBAR_WIDTH_FRACTION_KEY, 0.20f)
    fun getSettingsSidebarWidthFraction(): Float = prefs.getFloat(SETTINGS_SIDEBAR_WIDTH_FRACTION_KEY, 0.18f)

    fun setMainSidebarWidthFraction(fraction: Float) {
        prefs.putFloat(MAIN_SIDEBAR_WIDTH_FRACTION_KEY, fraction)
    }

    fun setSettingsSidebarWidthFraction(fraction: Float) {
        prefs.putFloat(SETTINGS_SIDEBAR_WIDTH_FRACTION_KEY, fraction)
    }

    // Background image management
    private fun loadBackgroundImage(): BackgroundImage {
        val stored = prefs.get(BACKGROUND_IMAGE_KEY, null)
        return BackgroundImage.fromPrefsString(stored)
    }

    fun setBackgroundImage(image: BackgroundImage) {
        _backgroundImage.value = image
        prefs.put(BACKGROUND_IMAGE_KEY, image.toPrefsString())
    }

    private fun loadAccentColorHex(): String? = normalizeAccentColorHex(
        prefs.get(ACCENT_COLOR_KEY, null),
    )

    private fun loadThemePaletteStyle(): ThemePaletteStyle = ThemePaletteStyle.fromPreference(
        prefs.get(THEME_PALETTE_STYLE_KEY, null),
    )

    private fun normalizeAccentColorHex(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val normalized = value.trim().removePrefix("#").uppercase()
        return if (normalized.length == 6 && normalized.all { it in '0'..'9' || it in 'A'..'F' }) {
            "#$normalized"
        } else {
            null
        }
    }

    fun setAccentColorHex(colorHex: String?) {
        val normalized = normalizeAccentColorHex(colorHex)
        _accentColorHex.value = normalized
        if (normalized == null) {
            prefs.remove(ACCENT_COLOR_KEY)
        } else {
            prefs.put(ACCENT_COLOR_KEY, normalized)
        }
    }

    fun setThemePaletteStyle(style: ThemePaletteStyle) {
        _themePaletteStyle.value = style
        prefs.put(THEME_PALETTE_STYLE_KEY, style.name)
    }
}

private fun PropertyFilePreferences.getString(key: String, default: String): String = get(key, default) ?: default

private fun PropertyFilePreferences.getInt(key: String, default: Int): Int = get(key, null)?.toIntOrNull() ?: default

private fun PropertyFilePreferences.putInt(key: String, value: Int) = put(key, value.toString())

private fun PropertyFilePreferences.getBoolean(key: String, default: Boolean): Boolean = get(key, null)?.toBooleanStrictOrNull() ?: default

private fun PropertyFilePreferences.putBoolean(key: String, value: Boolean) = put(key, value.toString())

private fun PropertyFilePreferences.getFloat(key: String, default: Float): Float = get(key, null)?.toFloatOrNull() ?: default

private fun PropertyFilePreferences.putFloat(key: String, value: Float) = put(key, value.toString())
