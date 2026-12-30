/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Semantic text-style tokens for Askimo.
 *
 * ## Design intent
 *
 * Instead of pairing a raw `MaterialTheme.typography.*` slot with a raw
 * `MaterialTheme.colorScheme.*` color at every call site, this object provides
 * **named tokens** whose names describe *what the text is for*.
 *
 * ## Typography and color are deliberately decoupled
 *
 * Every token carries **typography only** — no fixed color. `Text`/`Icon` already
 * fall back to the ambient [androidx.compose.material3.LocalContentColor] when
 * unspecified, and every `Card`/`Surface`/`AlertDialog`/`Button` in this app sets
 * that ambient color correctly for its background (see [AppColors.cardColors],
 * [AppColors.sidebarCardColors], [AppComponents.alertDialog]). Baking a fixed color
 * into these tokens would break the moment the token is used inside a
 * differently-colored container — exactly the "tinted background, low-contrast
 * text" bug this design avoids.
 *
 * **The rule:** pick a background/content-color pair *once*, at the container
 * boundary (a `Card`, a dialog, a button). Text inside it just works — no
 * `color = ...` override needed.
 *
 * The "secondary/muted" tokens ([bodySecondary], [caption], [hint],
 * [sectionDescription], [codeSecondary], [emptyStateEmoji]) are the one place color still shows
 * up — as a partial-opacity tint of the *ambient* content color, so "more muted
 * than the primary text around it" holds true in any container.
 *
 * [errorText] is the deliberate exception: its color **is** its meaning, so it
 * stays a fixed `MaterialTheme.colorScheme.error`.
 *
 * ## Token hierarchy  (analogous to HTML headings)
 *
 * ```
 * token                ← typography     base sp  modifiers              role
 * pageTitle            ← headlineSmall  24       + Bold                 (H1 — top of a settings page or full-page view)
 * dialogTitle          ← titleLarge     22       + SemiBold             (dialog headline — applied by the shared dialogs)
 * viewTitle            ← titleMedium    16                              (chat / agent run header above the transcript)
 * sectionTitle         ← titleMedium    16       + SemiBold             (H2 — named group within a page)
 * sectionDescription   ← bodySmall      12       + ambient @ 70 %       (one-liner below a sectionTitle)
 * groupTitle           ← labelLarge     14                              (H3 — sub-group inside a section)
 * itemTitle            ← titleSmall     14       + SemiBold             (H3 — card heading)
 * sidebarSectionHeader ← labelSmall     11       + SemiBold             (collapsible sidebar group label)
 * fieldLabel           ← labelMedium    12                              (H4 — label above a single control)
 * body                 ← bodyMedium     14                              (primary readable text and row names)
 * input                ← bodyMedium     14       in [transcriptTheme]   (text typed into the chat / agent input)
 * menuItem             ← bodySmall      custom   11sp at Medium         (dropdown and context menu labels)
 * bodySecondary        ← bodyMedium     14       + ambient @ 70 %       (supporting / description)
 * caption              ← bodySmall      12       + ambient @ 70 %       (helper text below a field)
 * hint                 ← labelSmall     11       + ambient @ 60 %       (empty-state, metadata, micro-text)
 * errorText            ← bodySmall      12       + error (fixed)        (validation error)
 * emptyStateEmoji      ← displayMedium  45       + ambient @ 70 %       (large emoji in empty screens)
 * avatarLetter         ← displayLarge   57                              (initial letter inside avatar circles)
 * code                 ← labelSmall     11       + code font            (inline path / key snippet)
 * codeSecondary        ← bodySmall      12       + code, ambient @ 70 % (code blocks, stack traces)
 * editor               ← bodyMedium     14       + code font            (editable code / text-file body)
 * editorGutter         ← bodySmall      12       + code font            (line numbers, git blame)
 * heading(level)       ← headlineMedium 28 … 14  … titleSmall           (markdown h1–h6)
 * ```
 *
 * Base sizes are Material's at [FontSize.LARGE] (1.0). [FontSize.MEDIUM], the default, scales them by 12/14:
 * `bodyMedium` and `labelLarge` both render at 12sp, `bodySmall` at about 10.3sp. [menuItem] scales relative
 * to Medium via [LocalFontScale]. [input] follows the transcript body size.
 * `heading(level)` runs from 28 (h1) through 24, 22 and 16 to 14 (h5 and h6).
 *
 * ## Which token for which element
 *
 * Start here when you add a component. Find the element, use the token. Where the "How" column says
 * automatic, the shared component already applies the style: write a plain `Text(...)` and do not pass `style`.
 *
 * ```
 * element                                          token                  how
 * Page heading (settings page, gallery screen)     pageTitle              style =
 * Dialog title                                     dialogTitle            automatic in the shared dialogs' title slot
 * Chat / agent header above the transcript         viewTitle              style =
 * Named group in a page, and its one-liner         sectionTitle           style =  (+ sectionDescription)
 * Sub-group inside a section                       groupTitle             style =
 * Card heading                                     itemTitle              style =
 * Collapsible sidebar group label                  sidebarSectionHeader   style =
 * Label above a single control                     fieldLabel             style =
 * Sentence, field value, dialog text               body                   automatic: the ambient default
 * Name or title in a list, tree, table or picker   body                   automatic: the ambient default
 * Second line of a row, helper text under a field  caption                style =
 * Metadata, counter, path, empty-state text        hint                   style =
 * Label in a chip or compact toggle                chipLabel              style =
 * Digit or glyph in a tiny counter                 badge                  style =
 * Menu item (dropdown, context, popup menu)        menuItem               automatic in the menu components (below)
 * Button label                                     labelLarge             automatic in TextButton and the shared buttons
 * Validation error                                 errorText              style =
 * Text typed into the chat or agent input          input                  style =
 * Code, log, diff, editor                          code, codeSecondary, editor, editorGutter, or codeStyle(base)
 * Markdown heading in rendered content             heading(level)         style =
 * ```
 *
 * **Menus.** The menu text size comes from the container, never from the item. Use [AppComponents.dropdownMenu] for a
 * dropdown, [AppContextMenuItem]s for a context menu, [AppComponents.menuItem] for a row of your own, and
 * `anchoredPopup` for a popup of `DropdownMenuItem`s; `anchoredPopup` applies the menu size to the whole popup, so a
 * Material button or `groupTitle` in it uses [menuItem] too. The `UnthemedMenuItems` detekt rule flags
 * `DropdownMenuItem`s in raw `DropdownMenu` or `Popup` containers without a menu theme.
 *
 * **No token fits.** Do not write a `.sp` size or pick a `MaterialTheme.typography` slot at the call site (the
 * `HardcodedTypography` detekt rule fails the build on it). Add a token here, put it in the table above and pin its
 * size in `TypographyContractTest`.
 *
 * ## Typography contract
 *
 * 1. **Row content.** Use [body] for the primary name or title in every list, tree, table
 *    and picker row. Let `Text` and `overflowTooltipText` inherit it. Set it explicitly
 *    for controls that do not inherit it, such as `BasicTextField` for inline renames.
 *    Use [caption] for supporting text. [hint] is only for non-essential decoration
 *    (badges, counters, paths), never for content the user reads to identify an item.
 * 2. **Input equals the messages it produces.** Chat and agent messages render inside
 *    [transcriptTheme], which scales every token by [TRANSCRIPT_TEXT_SCALE]. That is 1, so
 *    conversation text is the same size as the UI (12sp body at the default size). Typed text
 *    ([input]) uses that same transcript body size, whatever the scale.
 *    Popups, dialogs and tooltips opened from a message return to the app size.
 * 3. **Ambient default is [body].** [askimoTheme], [transcriptTheme] and [appPopupTheme]
 *    provide it, and [createCustomTypography] sizes `bodyLarge` like `bodyMedium`. Plain text,
 *    text fields, placeholders and standard button labels match in size without per-call overrides.
 * 4. **One font authority.** Only this package names a `FontFamily`, a `.sp` size or a
 *    `MaterialTheme.typography` slot. The code font comes from [LocalCodeFontFamily] via
 *    [codeStyle]. The `HardcodedTypography` detekt rule enforces this.
 * 5. **Dialogs own their title style.** [AppComponents.alertDialog], [AppComponents.scaffoldDialog],
 *    [AppComponents.scaffoldDialogLazyColumn] and [AppComponents.scaffoldDialogFixedBody] provide
 *    [dialogTitle]. Pass plain `Text(title)` without `style`, `fontSize` or `color`. A subtitle
 *    following the headline can use [caption], [hint] or [bodySecondary]. `DialogTitleTypography`
 *    checks for size and style overrides.
 * 6. **Buttons own their label style.** Use `Text(label)` in Material buttons and `primaryButton`,
 *    `secondaryButton` and `dangerButton`. `ButtonLabelTypography` rejects `style` and `fontSize`.
 *    Inline `linkButton` text can match the surrounding text. For a deliberately compact control
 *    such as a chip toggle, suppress the rule only on that label or control and explain why.
 *
 * ## Color tokens
 *
 * All relative to the ambient content color, not fixed `onSurface`/`onSurfaceVariant`:
 *
 * ```
 * primaryContent   = ambient content color        (all main text and primary icons)
 * secondaryContent = ambient content color @ 70 %  (supporting text and secondary icons)
 * disabledContent  = ambient content color @ 38 %  (disabled / ghost elements)
 * ```
 *
 * ## Usage
 *
 * ```kotlin
 * // Text composable — use style= to apply typography; color follows the container:
 * Text("Appearance", style = AppTextStyles.pageTitle)
 * Text("Choose a theme", style = AppTextStyles.caption)
 *
 * // Icon tint — use the color token directly:
 * Icon(icon, tint = AppTextStyles.secondaryContent)
 *
 * // Only override color when semantics truly demand one independent of the
 * // container (e.g. a clickable link, or a persistent brand accent):
 * Text(name, style = AppTextStyles.body, color = MaterialTheme.colorScheme.primary)
 * ```
 *
 * ## Extending
 *
 * Add new tokens here — don't scatter raw typography+color pairs across screens.
 * Only bake in a fixed color when the color itself is the semantic meaning (like
 * [errorText]) — everything else should stay ambient.
 */
object AppTextStyles {
    private val MENU_ITEM_FONT_SIZE = 11.sp

    // ── Semantic color tokens — relative to the ambient content color ─────────

    /**
     * Primary content color — main text and icon tints. Just the ambient content color set
     * by the nearest `Card`/`Surface`/`Dialog` (defaults to `onSurface` on a plain page).
     */
    val primaryContent: Color
        @Composable get() = LocalContentColor.current

    /**
     * Secondary content color — supporting text and icon tints. 70% of the ambient content
     * color, so it reads as "muted" relative to whatever is active in the current container.
     */
    val secondaryContent: Color
        @Composable get() = LocalContentColor.current.copy(alpha = 0.7f)

    /**
     * Disabled / ghost content color. 38% opacity follows the Material 3 disabled-state spec,
     * applied to the ambient content color rather than a fixed `onSurface`.
     */
    val disabledContent: Color
        @Composable get() = LocalContentColor.current.copy(alpha = 0.38f)

    // ── Text styles — TYPOGRAPHY ONLY (see class doc for why color isn't baked in) ──

    /**
     * Page-level heading — the top title of a settings screen or full page. Not for dialogs,
     * which get [dialogTitle] from the shared dialog components.
     *
     * **H1 analog.** Typography: `headlineSmall` · Weight: `Bold`
     *
     * Weight is baked in because `headlineSmall` defaults to `Regular`, too light for a
     * top-of-page heading. Bold gives clear hierarchy over [sectionTitle] (SemiBold).
     */
    val pageTitle: TextStyle
        @Composable get() = MaterialTheme.typography.headlineSmall.copy(
            fontWeight = FontWeight.Bold,
        )

    /**
     * Section title — names a major group of controls within a page.
     *
     * **H2 analog.** Typography: `titleMedium` · Weight: `SemiBold`
     *
     * Weight is baked in because `titleMedium` defaults to `Medium`, too light for a named
     * section heading. Consistent with [pageTitle].
     */
    val sectionTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.SemiBold,
        )

    /**
     * Dialog title — the headline of a dialog. The shared dialogs apply it to their `title`
     * slot, so pass it explicitly only in a dialog those components can't host.
     *
     * Typography: `titleLarge` · Weight: `SemiBold`
     *
     * One step below [pageTitle] in size and weight: a dialog sits on top of a page and
     * shouldn't outrank it.
     */
    val dialogTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.SemiBold,
        )

    /**
     * View title — the conversation title in the chat and agent run header, directly above
     * the transcript. Sized to sit with the header's 28dp controls and the transcript's
     * smaller text rather than to outrank a page.
     *
     * Typography: `titleMedium` (Medium weight, lighter than [sectionTitle]'s SemiBold)
     */
    val viewTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleMedium

    /**
     * Section description — a one-liner describing what a section does, placed directly
     * below a [sectionTitle].
     *
     * Typography: `bodySmall` · Color: ambient @ 70 %
     */
    val sectionDescription: TextStyle
        @Composable get() = MaterialTheme.typography.bodySmall.copy(
            color = secondaryContent,
        )

    /**
     * Group title — labels a named sub-group inside a section (e.g. "Accent color").
     *
     * **H3 analog.** Typography: `labelLarge`
     */
    val groupTitle: TextStyle
        @Composable get() = MaterialTheme.typography.labelLarge

    /**
     * Item title — a card heading (e.g. a session card title). Use [body] for row names.
     *
     * **H3 analog.** Typography: `titleSmall` · Weight: `SemiBold`
     *
     * Override `color` at the call site for navigation links (e.g. `MaterialTheme.colorScheme.primary`).
     */
    val itemTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleSmall.copy(
            fontWeight = FontWeight.SemiBold,
        )

    /**
     * Sidebar section header — labels a collapsible group of navigation items in a
     * drawer/sidebar (e.g. "PINNED", "CONVERSATIONS").
     *
     * Set apart from the items it groups by size, weight, and an uppercase label — not by a
     * dimmed color, since small text on the tinted sidebar needs full-strength contrast.
     *
     * Typography: `labelSmall` · Weight: `SemiBold` · Color: ambient
     */
    val sidebarSectionHeader: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.5.sp,
        )

    /**
     * Field label — shown directly above or beside a single control (slider, dropdown, text
     * field, toggle).
     *
     * **H4 analog.** Typography: `labelMedium`
     */
    val fieldLabel: TextStyle
        @Composable get() = MaterialTheme.typography.labelMedium

    /**
     * Body text — primary. Use for row names and titles, selected values, descriptive
     * sentences and dialog text.
     *
     * Typography: `bodyMedium`
     */
    val body: TextStyle
        @Composable get() = MaterialTheme.typography.bodyMedium

    /**
     * Text typed into the chat and agent input boxes. Same size as [body] inside
     * [transcriptTheme], so a message keeps its size once sent, even though the input box
     * itself sits outside the transcript.
     */
    val input: TextStyle
        @Composable get() = transcriptTypography.bodyMedium

    /**
     * Label of a dropdown or context menu row. Compact like a desktop IDE's menus, so a menu opened over the editor or
     * the file tree doesn't outsize the text around it. [AppComponents.menuItem] provides it; a shortcut uses [hint].
     *
     * Typography: `bodySmall` with a custom size (11sp on Medium) that scales with the user's font size.
     */
    val menuItem: TextStyle
        @Composable get() = MaterialTheme.typography.bodySmall.copy(fontSize = MENU_ITEM_FONT_SIZE * LocalFontScale.current)

    /**
     * Body text — secondary. Use for supporting descriptions or subtitles below a primary
     * body line.
     *
     * Typography: `bodyMedium` · Color: ambient @ 70 %
     */
    val bodySecondary: TextStyle
        @Composable get() = MaterialTheme.typography.bodyMedium.copy(
            color = secondaryContent,
        )

    /**
     * Caption / supporting text. Use for helper text below an input field, or a brief
     * explanation beneath a control group.
     *
     * Typography: `bodySmall` · Color: ambient @ 70 %
     */
    val caption: TextStyle
        @Composable get() = MaterialTheme.typography.bodySmall.copy(
            color = secondaryContent,
        )

    /**
     * Hint / micro text. Use for empty-state messages, metadata badges, subtle timestamps,
     * and other low-priority information.
     *
     * Typography: `labelSmall` · Color: ambient @ 60 %
     */
    val hint: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.copy(
            color = LocalContentColor.current.copy(alpha = 0.6f),
        )

    /**
     * Label inside chips and compact toggles. Unlike [hint] it keeps the ambient color,
     * so it stays readable on filled backgrounds.
     *
     * Typography: `labelSmall`
     */
    val chipLabel: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall

    /**
     * Digits or glyphs inside tiny counters and chips (unread count, "?" marker). Never use for
     * words or sentences.
     *
     * Typography: `labelSmall` at 80 % size
     */
    val badge: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall.let { it.copy(fontSize = it.fontSize * 0.8f) }

    /**
     * Error text. Use exclusively for validation errors and destructive warnings — the one
     * deliberate exception to "don't bake in color", since the color itself is the meaning.
     *
     * Typography: `bodySmall` · Color: `error` (fixed)
     */
    val errorText: TextStyle
        @Composable get() = MaterialTheme.typography.bodySmall.copy(
            color = MaterialTheme.colorScheme.error,
        )

    /**
     * Empty-state illustration emoji. Use for the large emoji/illustration shown in empty
     * screens and placeholder states.
     *
     * Typography: `displayMedium` · Color: ambient @ 70 %
     */
    val emptyStateEmoji: TextStyle
        @Composable get() = MaterialTheme.typography.displayMedium.copy(
            color = secondaryContent,
        )

    /**
     * Avatar initial letter. Use for the large letter shown inside avatar circles and
     * identity displays.
     *
     * Typography: `displayLarge`
     */
    val avatarLetter: TextStyle
        @Composable get() = MaterialTheme.typography.displayLarge

    /** Initials in a standard avatar circle (sidebar, lists). Typography: `titleMedium` */
    val avatarInitials: TextStyle
        @Composable get() = MaterialTheme.typography.titleMedium

    /** Initials in a compact avatar circle (collapsed sidebar rail). Typography: `labelSmall` */
    val avatarInitialsSmall: TextStyle
        @Composable get() = MaterialTheme.typography.labelSmall

    /** Initials in a large avatar circle (profile dialog). Typography: `headlineLarge` */
    val avatarInitialsLarge: TextStyle
        @Composable get() = MaterialTheme.typography.headlineLarge

    // ── Code / monospace styles ───────────────────────────────────────────────

    /**
     * Secondary code / technical output text. Use for stack traces, error details, log
     * excerpts, and any multi-line technical output that is supporting rather than primary.
     *
     * Typography: `bodySmall` + current code font · Color: ambient @ 70 %
     */
    val codeSecondary: TextStyle
        @Composable get() = codeStyle(MaterialTheme.typography.bodySmall).copy(
            color = secondaryContent,
        )

    /**
     * Inline code / monospace snippet. Use for short values rendered inline: file paths,
     * API key previews, shell commands embedded in a sentence.
     *
     * Typography: `labelSmall` + current code font
     */
    val code: TextStyle
        @Composable get() = codeStyle(MaterialTheme.typography.labelSmall)

    /**
     * Editable code or text-file body (agent editor, file viewer, prompt editors). Same size
     * as [body] so editing and reading feel alike.
     *
     * Typography: `bodyMedium` + current code font
     */
    val editor: TextStyle
        @Composable get() = codeStyle(body)

    /**
     * Editor gutter annotations (line numbers, git blame). One size for every gutter column so
     * they read as a single quiet strip beside [editor] text. Color is left to the caller.
     *
     * Typography: `bodySmall` + current code font
     */
    val editorGutter: TextStyle
        @Composable get() = codeStyle(MaterialTheme.typography.bodySmall)

    /**
     * Applies the user's code font to [base]. Use for any code text that needs a size other
     * than the code tokens (for example `codeStyle(caption)` for search result previews).
     */
    @Composable
    fun codeStyle(base: TextStyle): TextStyle = base.copy(fontFamily = LocalCodeFontFamily.current)

    /** Face for inline LaTeX math. Deliberately serif so formulas read apart from prose. */
    val mathFontFamily: FontFamily
        get() = FontFamily.Serif

    /**
     * Markdown heading style for [level] 1–6. Levels 5 and 6 share `titleSmall` so a deeper
     * heading is never larger than a shallower one.
     */
    @Composable
    fun heading(level: Int): TextStyle = with(MaterialTheme.typography) {
        when (level) {
            1 -> headlineMedium
            2 -> headlineSmall
            3 -> titleLarge
            4 -> titleMedium
            else -> titleSmall
        }
    }
}
