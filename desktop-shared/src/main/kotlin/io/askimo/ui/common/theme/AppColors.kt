/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Workspaces
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.NavigationDrawerItemColors
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity

/**
 * Every color token in Askimo — the single place to look when changing "what color is X".
 *
 * ## Component Catalog — "I'm building X, which function do I call?"
 *
 * Look up the UI element you're building here *first*, before reaching for a raw
 * `MaterialTheme.colorScheme.*` or writing a new `.copy(alpha = ...)`. If your element
 * genuinely isn't listed, that's a signal to add a new named token (with a doc comment
 * explaining *why*) rather than hand-rolling a color at the call site.
 *
 * | UI element                                             | Function(s) |
 * |----------------------------------------------------------|-------------|
 * | Main/sidebar background                                   | [Background] |
 * | Main content surface (transparent over a background image) | [contentSurfaceColor] |
 * | Selected item background and content                      | [Selection] |
 * | Sidebar background                                        | [sidebarSurfaceColor] |
 * | Sidebar header row (logo/title bar)                       | [sidebarHeaderColor] + [sidebarHeaderContentColor] |
 * | Card/panel sitting on the sidebar tint (side panels, directive/agent cards) | [sidebarCardColors] |
 * | Settings/search-result card, static pill, table header    | [cardColors] / [surfaceColor] with [Elevation.RAISED] |
 * | Row hover highlight (non-selection)                       | [surfaceColor] with [Elevation.RAISED] |
 * | Selected list/tree row                                    | [surfaceColor] with [Elevation.SELECTED] |
 * | Inline rename field, dropdown pill on an input            | [surfaceColor] with [Elevation.EMPHASIS] |
 * | Headline banner / deliberate call-to-action card          | [cardColors] with [Elevation.ACCENT] |
 * | Recessed panel (viewer, collapsed rail)                   | [surfaceColor] with [Elevation.RECESSED] |
 * | Dialog / dropdown / popup surface                         | [popupContainerColor], [popupBorderStroke], [popupColorScheme] |
 * | Full-screen modal scrim                                   | [scrimColor] |
 * | Any `Card` whose containerColor is [surfaceColor]/[Elevation] (highlighted/toggle state cards, info banners) | [cardColors] — never pass `surfaceColor(tier)` as a raw `containerColor` without it |
 * | Badge distinguishing a category/variant (e.g. built-in vs custom) | [variantBadgeContainerColor] / [variantBadgeContentColor] with [BadgeTone] |
 * | Small numeric count badge (e.g. bookmark count)           | [countBadgeAccentColor] |
 * | Disabled text/icon                                        | [disabledContentColor] |
 * | Delete/remove icon button                                 | [destructiveIconColor] |
 * | Breakpoint dot in the editor gutter                       | [breakpointColor] / [breakpointHoverColor] |
 * | Line a stopped program is on, and its gutter arrow        | [executionLineColor] / [executionArrowColor] |
 * | Stop-process icon button (next to a run/restart [primaryIconButtonColors]) | [stopIconButtonColors] |
 * | Warning icon/accent (non-destructive)                     | [warningColor] |
 * | Draggable resize handle/divider, hovered                  | [resizeHandleHoverColor] |
 * | Tool-call/agent-step status dot or icon                   | [statusAccentColor] / [statusIconColor] with [StatusTone] |
 * | Outlined text field                                       | [outlinedTextFieldColors] |
 * | Dropdown/context menu item                                | [menuItemColors] |
 * | Chat message bubble background                            | [userMessageBackground] / [outdatedUserMessageBackground] |
 * | Outdated message full-bubble scrim                        | [outdatedMessageOverlayColor] |
 * | Background-image / thumbnail picker tile scrim            | [imageThumbnailScrimColor] |
 * | Code block background                                     | [codeBlockBackground] / [codeBlockContentColor] |
 * | Secondary/tertiary icon or text (non-interactive)         | [secondaryIconColor] / [tertiaryIconColor] |
 * | Color telling peers apart (agent, workspace, chart series, tool category) | [categoricalColors] with [CategoricalHue.at] (enum ordinal / rank) or [CategoricalHue.forKey] (open-ended id); for filter chips pass the hue to `AppComponents.filterChip(hue = ...)` |
 * | Uncolored tag chip beside a categorical chip              | [surfaceColor] with [Elevation.RAISED] + [neutralChipBorderColor] |
 * | Inline bar-chart track / value label (pass the bar's series color, e.g. `categoricalColors(...).fill`) | [chartBarTrackColor] / [chartValueLabelColor] |
 * | Loading-skeleton placeholder box                          | [skeletonPlaceholderColor] |
 * | Text/badge tint derived from a card's own contentColor (pass the card's `contentColor`) | [cardBadgeContainerColor] / [cardSecondaryContentColor] / [cardMonospaceDetailColor] |
 */
object AppColors {
    private const val EVENT_SEVERITY_TINT_ALPHA = 0.07f
    private const val CATEGORICAL_SOFT_ALPHA = 0.16f
    private val CATEGORICAL_DARK_CONTENT = Color(0xFF111111)

    /** Contrast measurements and foreground-color selection shared by color roles. */
    object Contrast {
        fun ratio(background: Color, foreground: Color): Float {
            val backgroundLuminance = background.luminance()
            val foregroundLuminance = foreground.luminance()
            val lighter = maxOf(backgroundLuminance, foregroundLuminance)
            val darker = minOf(backgroundLuminance, foregroundLuminance)
            return (lighter + 0.05f) / (darker + 0.05f)
        }

        fun contentColor(
            background: Color,
            candidates: List<Color>,
            minimumRatio: Float = 4.5f,
        ): Color = candidates.firstOrNull { ratio(background, it) >= minimumRatio }
            ?: listOf(Color.Black, Color.White).maxBy { ratio(background, it) }
    }

    /** Main content, navigation, and white-preset backgrounds. */
    object Background {
        fun applyTo(scheme: ColorScheme, seedColor: Color, isDark: Boolean): ColorScheme = if (!isDark && seedColor == Color.White) {
            scheme.copy(
                background = Color.White,
                surface = Color.White,
            )
        } else {
            scheme
        }

        fun navigation(scheme: ColorScheme, headerStrength: Boolean = false): Color {
            val surfaceColor = scheme.surface
            val primaryColor = scheme.primary
            val isLight = surfaceColor.luminance() > 0.5f
            val tintAmount = when {
                surfaceColor == Color.White -> 0f
                headerStrength && isLight -> 0.12f
                headerStrength -> 0.16f
                isLight -> 0.08f
                else -> 0.12f
            }
            return Color(
                red = surfaceColor.red + (primaryColor.red - surfaceColor.red) * tintAmount,
                green = surfaceColor.green + (primaryColor.green - surfaceColor.green) * tintAmount,
                blue = surfaceColor.blue + (primaryColor.blue - surfaceColor.blue) * tintAmount,
                alpha = surfaceColor.alpha,
            )
        }
    }

    /** Shared colors for selected rows, navigation items, and option cards. */
    object Selection {
        const val MINIMUM_CONTENT_CONTRAST = 7f
        private val lightLuminanceRange = 0.55f..0.79f
        private val darkLuminanceRange = 0.025f..0.09f

        fun applyTo(scheme: ColorScheme, isDark: Boolean): ColorScheme {
            val luminanceRange = if (isDark) darkLuminanceRange else lightLuminanceRange
            val containerColor = scheme.primaryContainer.withLuminance(
                scheme.primaryContainer.luminance().coerceIn(luminanceRange.start, luminanceRange.endInclusive),
            )
            val contentColor = Contrast.contentColor(
                background = containerColor,
                candidates = listOf(scheme.onPrimaryContainer, scheme.onSurface, scheme.inverseOnSurface),
                minimumRatio = MINIMUM_CONTENT_CONTRAST,
            )
            return scheme.copy(
                primaryContainer = containerColor,
                onPrimaryContainer = contentColor,
            )
        }

        @Composable
        fun background(): Color = MaterialTheme.colorScheme.primaryContainer

        @Composable
        fun content(): Color = Contrast.contentColor(
            background = background(),
            candidates = listOf(
                MaterialTheme.colorScheme.onPrimaryContainer,
                MaterialTheme.colorScheme.onSurface,
                MaterialTheme.colorScheme.inverseOnSurface,
            ),
            minimumRatio = MINIMUM_CONTENT_CONTRAST,
        )

        @Composable
        fun secondaryContent(): Color = secondaryContentColorFor(Elevation.ACCENT)
    }

    // ── Elevation Scale ────────────────────────────────────────────────────────
    // The single source of truth for every "surface sitting above its background"
    // in the app: cards, pills, rows, hover/selection states.

    enum class Elevation {
        /** Recedes into the background — content viewers, expanded "raw output" panels,
         *  a collapsed side rail. */
        RECESSED,

        /** The standard "card/pill/row at rest" background — settings option cards,
         *  search-result cards, static info pills, table header rows. Also the right
         *  choice for a plain (non-selection) hover highlight on a list row, since the
         *  same subtle lift reads correctly in both cases. */
        RAISED,

        /** A stronger lift for elements that must stand out even against an already
         *  [RAISED] container — an inline rename field sitting on a raised tree row, a
         *  dropdown/selector pill sitting on an input field, a callout box. */
        EMPHASIS,

        /** True selection/active state — the one tier that shifts hue (toward
         *  [MaterialTheme.colorScheme.primaryContainer]) rather than just opacity, so a
         *  selected item is never confused with a merely-hovered or merely-raised one. */
        SELECTED,

        /** Full-strength accent container — a deliberate call-to-action or headline banner.
         *  Rare; prefer [RAISED]/[EMPHASIS] unless the surface truly needs to read as
         *  "primary." */
        ACCENT,
    }

    /** Background [Color] for [tier] — the one place every elevation color is defined. */
    @Composable
    fun surfaceColor(tier: Elevation): Color = when (tier) {
        Elevation.RECESSED -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        Elevation.RAISED -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        Elevation.EMPHASIS -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        Elevation.SELECTED -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        Elevation.ACCENT -> MaterialTheme.colorScheme.primaryContainer
    }

    /**
     * [tier]'s [surfaceColor] as actually rendered — alpha-blended onto the base
     * [MaterialTheme.colorScheme.surface]. Needed since [surfaceColor] is translucent for
     * every tier but [Elevation.ACCENT], so contrast checks need the *composited* color.
     */
    @Composable
    private fun compositedSurfaceColor(tier: Elevation): Color {
        val base = MaterialTheme.colorScheme.surface
        val tint = surfaceColor(tier)
        val a = tint.alpha
        return Color(
            red = tint.red * a + base.red * (1f - a),
            green = tint.green * a + base.green * (1f - a),
            blue = tint.blue * a + base.blue * (1f - a),
            alpha = 1f,
        )
    }

    /**
     * Matching content (text/icon) [Color] for [tier] — always paired with [surfaceColor].
     *
     * [Elevation.SELECTED]/[Elevation.ACCENT] use [Contrast.contentColor] because
     * [Elevation.SELECTED]'s background is a 30%-alpha tint and generated palettes can vary.
     */
    @Composable
    fun contentColorFor(tier: Elevation): Color = when (tier) {
        Elevation.SELECTED, Elevation.ACCENT -> Contrast.contentColor(
            background = compositedSurfaceColor(tier),
            candidates = listOf(
                MaterialTheme.colorScheme.onPrimaryContainer,
                MaterialTheme.colorScheme.onSurface,
                MaterialTheme.colorScheme.inverseOnSurface,
            ),
            minimumRatio = if (tier == Elevation.ACCENT) Selection.MINIMUM_CONTENT_CONTRAST else 4.5f,
        )

        Elevation.RECESSED, Elevation.RAISED, Elevation.EMPHASIS -> MaterialTheme.colorScheme.onSurface
    }

    /**
     * Muted secondary-text variant of [contentColorFor] — keeps a primary/secondary text
     * hierarchy even on a colored [Elevation.SELECTED]/[Elevation.ACCENT] container.
     */
    @Composable
    fun secondaryContentColorFor(tier: Elevation): Color = if (tier == Elevation.SELECTED) {
        contentColorFor(tier)
    } else {
        contentColorFor(tier).copy(alpha = 0.82f)
    }

    /** [CardColors] for [tier] — for any `Card` that isn't `AppComponents.clickableCard`. */
    @Composable
    fun cardColors(tier: Elevation): CardColors = CardDefaults.cardColors(
        containerColor = surfaceColor(tier),
        contentColor = contentColorFor(tier),
    )

    // ── Popup / Overlay Surface tokens ────────────────────────────────────────
    // Single source of truth for every floating surface: dialogs, dropdowns,
    // notification panels, popup cards.  Centralised here so the visual language
    // of all overlays can be changed in one place.

    /** Background color for all floating surfaces (dialogs, popups, dropdowns). */
    @Composable
    fun popupContainerColor(): Color = MaterialTheme.colorScheme.surface

    /**
     * Dimming overlay tint for scrims — full-screen modal backdrops and small always-dark
     * badges needing contrast against arbitrary photo content.
     *
     * Built on [MaterialTheme.colorScheme.scrim], which stays black-ish in both light and
     * dark themes, making it the only token-safe base for an overlay that must always read
     * as "dark".
     *
     * @param alpha Strength of the dim — heavier for full-screen backdrops (~0.3-0.35),
     *   lighter or heavier for icon badges depending on desired contrast (~0.4-0.5).
     */
    @Composable
    fun scrimColor(alpha: Float): Color = MaterialTheme.colorScheme.scrim.copy(alpha = alpha)

    /**
     * Consistent 1 dp border for all floating surfaces — subtle depth definition so popups
     * read clearly against any window background.
     */
    @Composable
    fun popupBorderStroke(): BorderStroke = BorderStroke(
        width = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )

    /**
     * Drop-shadow elevation for floating Card surfaces. Shadow only — kept separate from
     * [popupSurfaceTonalElevation] so shadow depth and tonal colour are independently adjustable.
     */
    val popupElevation: Dp = 8.dp

    /**
     * Tonal elevation for dialog/popup Surfaces — intentionally **0.dp**, so every popup
     * background resolves to the same [popupContainerColor] regardless of theme seed colour
     * (M3 tonal elevation would otherwise blend a primary-colour overlay in).
     */
    val popupSurfaceTonalElevation: Dp = 0.dp

    /**
     * Shared MaterialTheme colorScheme override for all popup surfaces — forces every M3
     * surfaceContainer tonal slot to [popupContainerColor] so components rendered inside
     * (DropdownMenu, AlertDialog, etc.) pick up the canonical popup background. Combine with
     * [popupSurfaceTonalElevation] = 0 for a fully consistent look.
     */
    @Composable
    fun popupColorScheme() = MaterialTheme.colorScheme.let { cs ->
        val bg = popupContainerColor()
        cs.copy(
            surfaceContainerLowest = bg,
            surfaceContainerLow = bg,
            surfaceContainer = bg,
            surfaceContainerHigh = bg,
            surfaceContainerHighest = bg,
        )
    }

    // ── Navigation ───────────────────────────────────────────────────────────

    @Composable
    fun navigationDrawerItemColors(): NavigationDrawerItemColors = NavigationDrawerItemDefaults.colors(
        selectedContainerColor = Selection.background(),
        selectedIconColor = Selection.content(),
        selectedTextColor = Selection.content(),
        selectedBadgeColor = Selection.content(),
        unselectedContainerColor = Color.Transparent,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedBadgeColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    @Composable
    fun navigationRailItemColors(
        selectedIconColor: Color = Selection.content(),
        indicatorColor: Color = Selection.background(),
    ): NavigationRailItemColors = NavigationRailItemDefaults.colors(
        selectedIconColor = selectedIconColor,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        indicatorColor = indicatorColor,
    )

    // ── Buttons & Icons ───────────────────────────────────────────────────────

    /**
     * Standard M3 disabled-content opacity (38%) applied to [MaterialTheme.colorScheme.onSurface] —
     * the single source for every "disabled text/icon" tint in the app (icon buttons, menu items,
     * etc), instead of each color-set repeating the same `.copy(alpha = 0.38f)` literal.
     */
    @Composable
    fun disabledContentColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)

    @Composable
    fun primaryIconButtonColors(): IconButtonColors = IconButtonDefaults.iconButtonColors(
        contentColor = MaterialTheme.colorScheme.primary,
        disabledContentColor = disabledContentColor(),
    )

    /**
     * Icon button that stops a running process. [MaterialTheme.colorScheme.error] reads as
     * "stop" at a glance next to a [primaryIconButtonColors] run/restart button, and it turns
     * into the standard disabled tint once there is nothing left to stop.
     */
    @Composable
    fun stopIconButtonColors(): IconButtonColors = IconButtonDefaults.iconButtonColors(
        contentColor = MaterialTheme.colorScheme.error,
        disabledContentColor = disabledContentColor(),
    )

    @Composable
    fun primaryTextButtonColors(): ButtonColors = ButtonDefaults.textButtonColors(
        contentColor = MaterialTheme.colorScheme.primary,
    )

    /**
     * Closed set of badge "variants" for MCP server tool-count badges — built-in reads as a
     * distinct hue from custom/user-added. Kept as an enum (like [StatusTone]) so every badge
     * draws from the same curated palette instead of each call site inventing its own hue.
     */
    enum class BadgeTone {
        /** Built-in / first-party integration. */
        BUILT_IN,

        /** Custom / user-added integration. */
        CUSTOM,
    }

    enum class FileTypeTone {
        JAVA,
        KOTLIN,
        TYPESCRIPT,
        JAVASCRIPT,
        PYTHON,
        GO,
        RUST,
        C_FAMILY,
        C_SHARP,
        PHP,
        RUBY,
        SWIFT,
        DART,
        SCALA,
        WEB_FRAMEWORK,
        HTML,
        XML,
        SVG,
        CSS,
        JSON,
        YAML,
        TOML,
        SQL,
        SCRIPT,
        MARKDOWN,
        TEXT,
        CONFIG,
        DOCKER,
        NODE,
        LOCK,
        GIT,
        ENV,
        BUILD,
        PDF,
        WORD,
        SPREADSHEET,
        PRESENTATION,
        IMAGE,
        AUDIO,
        VIDEO,
        ARCHIVE,
    }

    /**
     * Solid, theme-aware file type color. These colors intentionally don't come from the
     * user's accent palette so file badges remain distinct in neutral themes.
     */
    @Composable
    fun fileTypeBadgeColor(tone: FileTypeTone): Color {
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        return when (tone) {
            FileTypeTone.JAVA -> if (isDark) Color(0xFFFFB74D) else Color(0xFFA85D00)
            FileTypeTone.KOTLIN -> if (isDark) Color(0xFFB39DFF) else Color(0xFF6435B8)
            FileTypeTone.TYPESCRIPT -> if (isDark) Color(0xFF75B7FF) else Color(0xFF145DA0)
            FileTypeTone.JAVASCRIPT -> if (isDark) Color(0xFFF5D547) else Color(0xFF8A6A00)
            FileTypeTone.PYTHON -> if (isDark) Color(0xFF7CB9F2) else Color(0xFF1E5B8F)
            FileTypeTone.GO -> if (isDark) Color(0xFF75D9E8) else Color(0xFF00788A)
            FileTypeTone.RUST -> if (isDark) Color(0xFFFF8A65) else Color(0xFFA63820)
            FileTypeTone.C_FAMILY -> if (isDark) Color(0xFF8BC1FF) else Color(0xFF00599C)
            FileTypeTone.C_SHARP -> if (isDark) Color(0xFFBFA7FF) else Color(0xFF5A3D91)
            FileTypeTone.PHP -> if (isDark) Color(0xFFC6A7FF) else Color(0xFF654399)
            FileTypeTone.RUBY -> if (isDark) Color(0xFFFF9AAF) else Color(0xFFA51D38)
            FileTypeTone.SWIFT -> if (isDark) Color(0xFFFFB36B) else Color(0xFFA84C00)
            FileTypeTone.DART -> if (isDark) Color(0xFF77D4FF) else Color(0xFF006B91)
            FileTypeTone.SCALA -> if (isDark) Color(0xFFFF9999) else Color(0xFF9C2424)
            FileTypeTone.WEB_FRAMEWORK -> if (isDark) Color(0xFF73E0C1) else Color(0xFF00796B)
            FileTypeTone.HTML -> if (isDark) Color(0xFFFF9470) else Color(0xFFB6411F)
            FileTypeTone.XML -> if (isDark) Color(0xFFD4ADFF) else Color(0xFF6E4592)
            FileTypeTone.SVG -> if (isDark) Color(0xFFFFD266) else Color(0xFF985E00)
            FileTypeTone.CSS -> if (isDark) Color(0xFF9AA9FF) else Color(0xFF3043A1)
            FileTypeTone.JSON -> if (isDark) Color(0xFF8FE19E) else Color(0xFF2D6A3F)
            FileTypeTone.YAML -> if (isDark) Color(0xFFF4D36D) else Color(0xFF7C5D00)
            FileTypeTone.TOML -> if (isDark) Color(0xFFEDB466) else Color(0xFF7A4E00)
            FileTypeTone.SQL -> if (isDark) Color(0xFF91B9FF) else Color(0xFF285A9E)
            FileTypeTone.SCRIPT -> if (isDark) Color(0xFFFFAE6B) else Color(0xFFA8490C)
            FileTypeTone.MARKDOWN -> if (isDark) Color(0xFFB0C7D6) else Color(0xFF556B7A)
            FileTypeTone.TEXT -> if (isDark) Color(0xFFB6C0C9) else Color(0xFF59636B)
            FileTypeTone.CONFIG -> if (isDark) Color(0xFF80CBC4) else Color(0xFF00695C)
            FileTypeTone.DOCKER -> if (isDark) Color(0xFF78CCF2) else Color(0xFF0B6C9E)
            FileTypeTone.NODE -> if (isDark) Color(0xFF93D889) else Color(0xFF2E7D32)
            FileTypeTone.LOCK -> if (isDark) Color(0xFFE0CC73) else Color(0xFF6B5A1A)
            FileTypeTone.GIT -> if (isDark) Color(0xFFF5A0BC) else Color(0xFFA04A69)
            FileTypeTone.ENV -> if (isDark) Color(0xFFF0D561) else Color(0xFF786000)
            FileTypeTone.BUILD -> if (isDark) Color(0xFFB0BEC5) else Color(0xFF455A64)
            FileTypeTone.PDF -> if (isDark) Color(0xFFFF8A80) else Color(0xFFB3261E)
            FileTypeTone.WORD -> if (isDark) Color(0xFF82B1FF) else Color(0xFF185ABD)
            FileTypeTone.SPREADSHEET -> if (isDark) Color(0xFF81C784) else Color(0xFF217346)
            FileTypeTone.PRESENTATION -> if (isDark) Color(0xFFFFAB91) else Color(0xFFC43E1C)
            FileTypeTone.IMAGE -> if (isDark) Color(0xFFE1BEE7) else Color(0xFF7B1FA2)
            FileTypeTone.AUDIO -> if (isDark) Color(0xFFFFCC80) else Color(0xFF9A5B00)
            FileTypeTone.VIDEO -> if (isDark) Color(0xFF80DEEA) else Color(0xFF006874)
            FileTypeTone.ARCHIVE -> if (isDark) Color(0xFFBCAAA4) else Color(0xFF5D4037)
        }
    }

    private fun contrastRatio(first: Color, second: Color): Float {
        val lighter = maxOf(first.luminance(), second.luminance())
        val darker = minOf(first.luminance(), second.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /** High-contrast foreground color paired with [fileTypeBadgeColor]. */
    @Composable
    fun fileTypeBadgeContentColor(tone: FileTypeTone): Color {
        val background = fileTypeBadgeColor(tone)
        return listOf(Color.White, Color(0xFF111111)).maxBy { contrastRatio(background, it) }
    }

    // ── Categorical (identity) colors ─────────────────────────────────────────

    /**
     * Ordered, accent-independent hues for telling peers apart when the color carries no
     * meaning of its own — agent badges, workspace avatars, chart series, MCP tool categories.
     * Every hue keeps at least 4.5:1 contrast on light and dark surfaces, so peers stay distinct
     * in neutral/white accent themes where Material container roles collapse to grey.
     *
     * The first 8 hues are the most distinct; prefer them for short lists. Append only, never
     * reorder: callers map ordinals, ranks, and hashes onto this order.
     */
    enum class CategoricalHue(internal val light: Color, internal val dark: Color) {
        BLUE(Color(0xFF145DA0), Color(0xFF75B7FF)),
        AMBER(Color(0xFF8F5200), Color(0xFFFFB74D)),
        GREEN(Color(0xFF2D6A3F), Color(0xFF8FE19E)),
        VIOLET(Color(0xFF6435B8), Color(0xFFB39DFF)),
        ROSE(Color(0xFFA51D38), Color(0xFFFF9AAF)),
        TEAL(Color(0xFF006B7A), Color(0xFF75D9E8)),
        MAGENTA(Color(0xFF9A2C8E), Color(0xFFF29AE6)),
        OLIVE(Color(0xFF556300), Color(0xFFC8DD6A)),
        INDIGO(Color(0xFF3043A1), Color(0xFF9AA9FF)),
        RUST(Color(0xFFA63820), Color(0xFFFF8A65)),
        LIME(Color(0xFF3A6800), Color(0xFFA8E06B)),
        PINK(Color(0xFFA82D64), Color(0xFFFF8FC8)),
        BROWN(Color(0xFF7A4A2A), Color(0xFFD9A07A)),
        GOLD(Color(0xFF735600), Color(0xFFF4D36D)),
        SAND(Color(0xFF6E6040), Color(0xFFD8C9A0)),
        SLATE(Color(0xFF4A5A6A), Color(0xFFAEBFCF)),
        ;

        /** Resolved colors for this hue on a light ([isDark] = false) or dark surface. */
        fun colors(isDark: Boolean): CategoricalColors {
            val fill = if (isDark) dark else light
            return CategoricalColors(
                fill = fill,
                onFill = Contrast.contentColor(fill, listOf(Color.White, CATEGORICAL_DARK_CONTENT)),
                softContainer = fill.copy(alpha = CATEGORICAL_SOFT_ALPHA),
                onSoftContainer = fill,
            )
        }

        companion object {
            /** Hue for an enum ordinal or a rank; wraps past the palette size (negative-safe). */
            fun at(index: Int): CategoricalHue = entries[Math.floorMod(index, entries.size)]

            /** Hue for an open-ended identity; the same key always gets the same hue. */
            fun forKey(key: String): CategoricalHue = at(key.hashCode())
        }
    }

    /**
     * Two styles derived from one [CategoricalHue]: solid ([fill] + [onFill]) for letter badges,
     * avatars, bars, and legend dots; soft ([softContainer] + [onSoftContainer]) for text chips,
     * where many solid colored chips in a list would be loud.
     */
    @Immutable
    data class CategoricalColors(
        val fill: Color,
        val onFill: Color,
        val softContainer: Color,
        val onSoftContainer: Color,
    )

    /** [CategoricalHue.colors] resolved for the current theme's surface. */
    @Composable
    fun categoricalColors(hue: CategoricalHue): CategoricalColors = hue.colors(isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f)

    /**
     * The kinds of content that the app lists, each with the [icon] and the [hue] that stand for it. This is the one
     * place that decides how a kind looks: the sidebar, the start page, the page headers and any other screen that
     * draws a kind take both from here (through [contentTypeIcon][io.askimo.ui.common.components.contentTypeIcon]), so
     * a kind never changes icon or color from one screen to the next. Each kind has an icon and a hue of its own, so
     * two kinds are never confused; give a new kind ones that are not used yet.
     */
    enum class ContentType(val icon: ImageVector, val hue: CategoricalHue) {
        CHAT(Icons.AutoMirrored.Filled.Chat, CategoricalHue.BLUE),
        PROJECT(Icons.Default.Workspaces, CategoricalHue.GREEN),
        RESOURCE_COLLECTION(Icons.AutoMirrored.Filled.LibraryBooks, CategoricalHue.TEAL),
        PLAN(Icons.Default.PlayCircle, CategoricalHue.AMBER),
        AGENT(Icons.Default.SmartToy, CategoricalHue.VIOLET),
        MCP(Icons.Default.Extension, CategoricalHue.ROSE),
    }

    /** The colors of [type]'s icon and chip, resolved for the current theme's surface. */
    @Composable
    fun contentTypeColors(type: ContentType): CategoricalColors = categoricalColors(type.hue)

    /** Border for an uncolored tag chip sitting beside a categorical chip. */
    @Composable
    fun neutralChipBorderColor(): Color = MaterialTheme.colorScheme.outlineVariant

    /**
     * Background tint for a small colored badge/chip distinguishing a category or variant
     * (e.g. built-in vs custom), scaled by [contentAlpha] so a disabled badge fades with the
     * rest of its row. Distinct from [countBadgeAccentColor] — this answers "which variant,"
     * not "how many."
     */
    @Composable
    fun variantBadgeContainerColor(tone: BadgeTone, contentAlpha: Float = 1f): Color {
        val hue = when (tone) {
            BadgeTone.BUILT_IN -> MaterialTheme.colorScheme.tertiary
            BadgeTone.CUSTOM -> MaterialTheme.colorScheme.primary
        }
        return hue.copy(alpha = 0.2f * contentAlpha)
    }

    /**
     * Content tint paired with [variantBadgeContainerColor]. [isEnabled] mutes a
     * [BadgeTone.CUSTOM] badge to [tertiaryIconColor] when its row is disabled.
     */
    @Composable
    fun variantBadgeContentColor(tone: BadgeTone, contentAlpha: Float = 1f, isEnabled: Boolean = true): Color = when (tone) {
        BadgeTone.BUILT_IN -> MaterialTheme.colorScheme.tertiary.copy(alpha = contentAlpha)
        BadgeTone.CUSTOM -> if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else tertiaryIconColor()
    }

    /**
     * Accent tint for a small numeric count badge (e.g. bookmark count on a sidebar session
     * row) — primary at reduced strength, reading as a subtle inline indicator rather than a
     * call to action. Every count badge in the app uses this same tint.
     */
    @Composable
    fun countBadgeAccentColor(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)

    /**
     * Track color for [AppComponents.loadingSpinner] on top of a filled/primary button —
     * a translucent [MaterialTheme.colorScheme.onPrimary] since a neutral track wouldn't
     * read against a primary fill.
     */
    @Composable
    fun onPrimaryTrackColor(): Color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.3f)

    /**
     * Warning tint — [MaterialTheme.colorScheme.error] at reduced opacity, for non-destructive
     * but important alerts/status that should be distinct without being as alarming as a
     * full-strength error.
     */
    @Composable
    fun warningColor(): Color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)

    /** Consistent semantic accent used by notification cards and toast cards. */
    @Composable
    fun eventSeverityAccentColor(severity: EventSeverity): Color {
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        return when (severity) {
            EventSeverity.INFO -> MaterialTheme.colorScheme.primary
            EventSeverity.SUCCESS -> if (isDark) Color(0xFF72D6A0) else Color(0xFF16834A)
            EventSeverity.WARNING -> if (isDark) Color(0xFFFFC857) else Color(0xFF9A5B00)
            EventSeverity.ERROR -> MaterialTheme.colorScheme.error
        }
    }

    /**
     * Background for a search match. Always amber so a match looks the same in every theme;
     * only the shade and opacity adapt to light or dark so the text on top stays readable.
     */
    @Composable
    fun searchMatchHighlightColor(): Color = if (isDarkSurface()) Color(0xFFFFB300).copy(alpha = 0.35f) else Color(0xFFFFD54F).copy(alpha = 0.6f)

    /**
     * Background for the current search match (e.g. the one Enter jumps to). Same amber family as
     * [searchMatchHighlightColor], stronger so it stands out among the other matches.
     */
    @Composable
    fun searchActiveMatchHighlightColor(): Color = if (isDarkSurface()) Color(0xFFFF8F00).copy(alpha = 0.6f) else Color(0xFFFF8F00).copy(alpha = 0.5f)

    /** Background for removed text in a replace preview or diff. Always red, adapted to light or dark. */
    @Composable
    fun diffRemovedColor(): Color = if (isDarkSurface()) Color(0xFFE57373).copy(alpha = 0.35f) else Color(0xFFE53935).copy(alpha = 0.22f)

    /** Background for added text in a replace preview or diff. Always green, adapted to light or dark. */
    @Composable
    fun diffAddedColor(): Color = if (isDarkSurface()) Color(0xFF81C784).copy(alpha = 0.35f) else Color(0xFF43A047).copy(alpha = 0.25f)

    /** Whole-line tint for a line containing removed text; fainter than [diffRemovedColor]. */
    @Composable
    fun diffRemovedLineColor(): Color = diffRemovedColor().let { it.copy(alpha = it.alpha * 0.4f) }

    /** Whole-line tint for a line containing added text; fainter than [diffAddedColor]. */
    @Composable
    fun diffAddedLineColor(): Color = diffAddedColor().let { it.copy(alpha = it.alpha * 0.4f) }

    /** Solid red for the `-` marker of a removed diff line; dark enough to read on [diffRemovedColor]. */
    @Composable
    fun diffRemovedMarkerColor(): Color = if (isDarkSurface()) Color(0xFFE57373) else Color(0xFFC62828)

    /** Solid green for the `+` marker of an added diff line; dark enough to read on [diffAddedColor]. */
    @Composable
    fun diffAddedMarkerColor(): Color = if (isDarkSurface()) Color(0xFF81C784) else Color(0xFF2E7D32)

    /** Faint tint for a diff hunk header (`@@ … @@`) row so hunks stand apart from code. */
    @Composable
    fun diffHunkHeaderColor(): Color = MaterialTheme.colorScheme.primary.copy(alpha = if (isDarkSurface()) 0.14f else 0.08f)

    @Composable
    private fun isDarkSurface(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    /** Softly tinted raised surface for an event severity card. */
    @Composable
    fun eventSeverityContainerColor(severity: EventSeverity): Color {
        val surface = surfaceColor(Elevation.RAISED).compositeOver(MaterialTheme.colorScheme.surface)
        return eventSeverityAccentColor(severity).copy(alpha = EVENT_SEVERITY_TINT_ALPHA).compositeOver(surface)
    }

    /**
     * Muted destructive-action tint — the standard tint for delete/remove icon buttons
     * across the app, slightly softer than [warningColor] since it's an available action
     * rather than a status that must stay maximally legible.
     */
    @Composable
    fun destructiveIconColor(): Color = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)

    /** The dot of a line breakpoint in the editor gutter: solid when active, an outline when it isn't, faint on hover. */
    @Composable
    fun breakpointColor(): Color = MaterialTheme.colorScheme.error

    /** The faint dot that shows where a click on the gutter would set a breakpoint. */
    @Composable
    fun breakpointHoverColor(): Color = MaterialTheme.colorScheme.error.copy(alpha = 0.35f)

    /** The dot of a breakpoint that is turned off: kept in the gutter, but gray, as no program stops there. */
    @Composable
    fun breakpointDisabledColor(): Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)

    /** The background of the editor line a stopped program is on. */
    @Composable
    fun executionLineColor(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)

    /** The gutter arrow beside the line a stopped program is on. */
    @Composable
    fun executionArrowColor(): Color = MaterialTheme.colorScheme.primary

    /**
     * Accent tint for a draggable resize handle/divider while hovered — signals
     * "interactive" without a full-strength primary fill. Pair with [codeBlockBorderColor]
     * for the at-rest state.
     */
    @Composable
    fun resizeHandleHoverColor(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)

    // ── Status Tones ───────────────────────────────────────────────────────────
    // Shared "running / succeeded / failed" outcome coloring for any inline status
    // indicator — accent bars, dots, and icon tints (tool-call rows, agent run steps,
    // background job chips, etc). Centralised so every "is this still going / did it
    // work / did it fail" signal in the app uses the same three colors.

    enum class StatusTone {
        /** In progress, or no outcome yet — reads as inert/neutral, not colored. */
        NEUTRAL,

        /** Completed successfully. */
        SUCCESS,

        /** Failed / errored. */
        FAILURE,
    }

    /** Color for a status accent bar / dot (e.g. the left accent bar on a tool-call row). */
    @Composable
    fun statusAccentColor(tone: StatusTone): Color = when (tone) {
        StatusTone.NEUTRAL -> MaterialTheme.colorScheme.outlineVariant
        StatusTone.SUCCESS -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        StatusTone.FAILURE -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
    }

    /** Color for a status icon/label — stronger than [statusAccentColor] since icons/text
     *  need to read clearly rather than just hint at the outcome. */
    @Composable
    fun statusIconColor(tone: StatusTone): Color = when (tone) {
        StatusTone.NEUTRAL -> secondaryIconColor()
        StatusTone.SUCCESS -> MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
        StatusTone.FAILURE -> warningColor()
    }

    // ── Inputs ────────────────────────────────────────────────────────────────
    @Composable
    fun outlinedTextFieldColors(
        focusedBorderColor: Color = MaterialTheme.colorScheme.onSurface,
        unfocusedBorderColor: Color = MaterialTheme.colorScheme.outlineVariant,
        focusedLabelColor: Color = MaterialTheme.colorScheme.onSurface,
        unfocusedLabelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedTextColor: Color = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor: Color = MaterialTheme.colorScheme.onSurface,
        cursorColor: Color = MaterialTheme.colorScheme.onSurface,
        containerColor: Color = Color.Transparent,
    ): TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = focusedBorderColor,
        unfocusedBorderColor = unfocusedBorderColor,
        focusedLabelColor = focusedLabelColor,
        unfocusedLabelColor = unfocusedLabelColor,
        focusedTextColor = focusedTextColor,
        unfocusedTextColor = unfocusedTextColor,
        cursorColor = cursorColor,
        focusedContainerColor = containerColor,
        unfocusedContainerColor = containerColor,
        disabledContainerColor = containerColor,
    )

    @Composable
    fun menuItemColors(): MenuItemColors = MenuDefaults.itemColors(
        textColor = MaterialTheme.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.colorScheme.onSurface,
        trailingIconColor = MaterialTheme.colorScheme.onSurface,
        disabledTextColor = disabledContentColor(),
        disabledLeadingIconColor = disabledContentColor(),
        disabledTrailingIconColor = disabledContentColor(),
    )

    @Composable
    fun contentSurfaceColor(): Color = if (LocalBackgroundActive.current) Color.Transparent else MaterialTheme.colorScheme.surface

    // ── Sidebar Colors ────────────────────────────────────────────────────────

    @Composable
    private fun sidebarTint(headerStrength: Boolean): Color {
        val base = Background.navigation(MaterialTheme.colorScheme, headerStrength)
        // When a background image is active, let it show through the sidebar
        return if (LocalBackgroundActive.current) base.copy(alpha = 0.82f) else base
    }

    @Composable
    fun sidebarSurfaceColor(): Color = sidebarTint(headerStrength = false)

    @Composable
    fun sidebarHeaderColor(): Color = sidebarTint(headerStrength = true)

    /**
     * [CardColors] for any `Card` whose background is [sidebarSurfaceColor] (side panels,
     * directive/agent cards on the sidebar tint, etc).
     *
     * **Always use this instead of** `CardDefaults.cardColors(containerColor = AppColors.sidebarSurfaceColor())`
     * alone: [sidebarSurfaceColor] is a custom-blended color, not an exact
     * [MaterialTheme.colorScheme] slot, so Material3 can't auto-resolve a matching content
     * color for it and silently falls back to whatever is ambient — causing low-contrast
     * text. Pairing the two here prevents that at new call sites.
     */
    @Composable
    fun sidebarCardColors(): CardColors = CardDefaults.cardColors(
        containerColor = sidebarSurfaceColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    )

    /**
     * Contrast-safe text/icon color for content painted directly on [sidebarHeaderColor] —
     * e.g. the logo, app title, and collapse/expand icon in the sidebar header row.
     */
    @Composable
    fun sidebarHeaderContentColor(): Color = Contrast.contentColor(
        background = sidebarHeaderColor(),
        candidates = listOf(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.inverseOnSurface),
    )

    // ── Chat / Content Shading ────────────────────────────────────────────────

    /**
     * Shifts [MaterialTheme.colorScheme.surface] toward black/white by [amount] — the one
     * primitive behind every "surface, but slightly shaded" background in the app.
     */
    @Composable
    private fun shadedSurface(amount: Float): Color {
        val surface = MaterialTheme.colorScheme.surface
        val isLight = surface.luminance() > 0.5
        return if (isLight) {
            Color(
                red = (surface.red * (1f - amount)).coerceIn(0f, 1f),
                green = (surface.green * (1f - amount)).coerceIn(0f, 1f),
                blue = (surface.blue * (1f - amount)).coerceIn(0f, 1f),
                alpha = surface.alpha,
            )
        } else {
            Color(
                red = (surface.red + amount).coerceIn(0f, 1f),
                green = (surface.green + amount).coerceIn(0f, 1f),
                blue = (surface.blue + amount).coerceIn(0f, 1f),
                alpha = surface.alpha,
            )
        }
    }

    /** Subtle shade — message bubbles. */
    @Composable
    fun userMessageBackground(): Color = shadedSurface(if (MaterialTheme.colorScheme.surface.luminance() > 0.5) 0.08f else 0.10f)

    /** Faded variant of [userMessageBackground] — outdated/superseded messages that are still
     *  visible for context but shouldn't read as fully "current". */
    @Composable
    fun outdatedUserMessageBackground(): Color = userMessageBackground().copy(alpha = 0.5f)

    /**
     * Translucent scrim painted over a full outdated message bubble (any role) to mute it —
     * pairs with [outdatedUserMessageBackground] but applies to the whole bubble rather than
     * just the user-bubble shade.
     */
    @Composable
    fun outdatedMessageOverlayColor(): Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f)

    /**
     * Dim scrim painted over a background/thumbnail image tile so overlaid label text stays
     * readable regardless of the image's own colors.
     */
    @Composable
    fun imageThumbnailScrimColor(): Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)

    @Composable
    fun userMessageContentColor(): Color = MaterialTheme.colorScheme.onSurface

    /** Stronger shade than [userMessageBackground] — code blocks need to read as clearly
     *  distinct from surrounding prose. */
    @Composable
    fun codeBlockBackground(): Color = shadedSurface(if (MaterialTheme.colorScheme.surface.luminance() > 0.5) 0.15f else 0.25f)

    @Composable
    fun codeBlockContentColor(): Color = MaterialTheme.colorScheme.onSurface

    @Composable
    fun codeBlockBorderColor(): Color = MaterialTheme.colorScheme.outlineVariant

    @Composable
    fun isCodeBlockDark(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5

    // ── Icon & Text Tints ─────────────────────────────────────────────────────
    // Prefer AppTextStyles.primaryContent / secondaryContent over these helpers.
    // These are kept for call sites that haven't been migrated yet.

    /** @see AppTextStyles.secondaryContent */
    @Composable
    fun secondaryIconColor(): Color = MaterialTheme.colorScheme.onSurfaceVariant

    /** Subtle decorative icon tint — half-opacity secondary. */
    @Composable
    fun tertiaryIconColor(): Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)

    // ── Charts ────────────────────────────────────────────────────────────────
    // Shared tints for simple inline bar/line charts whose bars are colored per-series
    // rather than always primary — centralised so every chart derives its "track" and
    // "value label" shades from the same two fixed opacities.

    /**
     * Faint backdrop tint for a colored chart bar/segment — [hue] at low opacity, giving a
     * "full range" track without needing a separate neutral track color.
     */
    fun chartBarTrackColor(hue: Color): Color = hue.copy(alpha = 0.2f)

    /**
     * Value-label tint paired with a chart bar's [hue] — dimmed slightly so the label reads
     * as secondary to the bar itself.
     */
    fun chartValueLabelColor(hue: Color): Color = hue.copy(alpha = 0.85f)

    /** Placeholder background for a loading skeleton row/box — same neutral tier used for
     *  progress-bar tracks, so skeletons read as "not yet data". */
    @Composable
    fun skeletonPlaceholderColor(): Color = surfaceColor(Elevation.RECESSED)

    // ── Card Content Tints ────────────────────────────────────────────────────
    // A notification/status card's `contentColor` varies by card type — these derive
    // consistent "badge / secondary / monospace-detail" shades from whatever [contentColor]
    // the card is using, so every card type gets the same visual hierarchy.

    /** Small pill/badge background derived from a card's own [contentColor]. */
    fun cardBadgeContainerColor(contentColor: Color): Color = contentColor.copy(alpha = 0.15f)

    /** De-emphasized secondary text/caption tint on a colored card, dimmed from the card's
     *  own [contentColor]. */
    fun cardSecondaryContentColor(contentColor: Color): Color = contentColor.copy(alpha = 0.7f)

    /** Expandable monospace detail text (stack trace / error message) on a colored card —
     *  dimmed less than [cardSecondaryContentColor] since code needs to stay legible. */
    fun cardMonospaceDetailColor(contentColor: Color): Color = contentColor.copy(alpha = 0.85f)

    /**
     * Muted variant of a card's own ambient content color for a decorative/action icon that
     * intensifies to full [contentColor] when hovered/active (e.g. a play button). Dimmer than
     * [cardSecondaryContentColor] (70%) since icons stay legible at lower opacity than text.
     */
    fun cardMutedIconColor(contentColor: Color): Color = contentColor.copy(alpha = 0.5f)
}

private fun Color.withLuminance(target: Float): Color {
    val current = luminance()
    if (current == target) return this

    val endpoint = if (target > current) Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(24) {
        val fraction = (low + high) / 2f
        val candidate = mixWith(endpoint, fraction)
        val candidateLuminance = candidate.luminance()
        if ((target > current && candidateLuminance < target) ||
            (target < current && candidateLuminance > target)
        ) {
            low = fraction
        } else {
            high = fraction
        }
    }
    return mixWith(endpoint, (low + high) / 2f)
}

private fun Color.mixWith(other: Color, fraction: Float): Color = Color(
    red = red + (other.red - red) * fraction,
    green = green + (other.green - green) * fraction,
    blue = blue + (other.blue - blue) * fraction,
    alpha = alpha + (other.alpha - alpha) * fraction,
)
