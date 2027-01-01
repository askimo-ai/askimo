/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.askimo.ui.common.components.rememberSyncedTextFieldState
import io.askimo.ui.common.i18n.stringResource

private val urlRegex = Regex("""https?://[^\s)]+""")

/**
 * Builds an [AnnotatedString] where any bare URL found in [text] is turned into a
 * clickable, underlined [LinkAnnotation.Url], while the rest of the text is kept as-is.
 *
 * Use this anywhere plain error/notification text may contain a URL (e.g. the forum hint
 * appended by `ExceptionHandler`) that should still be clickable, instead of leaving it as
 * inert text — shared by [io.askimo.ui.common.dialog.errorDialog] and the notification cards.
 */
fun linkifyUrls(
    text: String,
    linkColor: Color,
): AnnotatedString = buildAnnotatedString {
    var lastIndex = 0
    for (match in urlRegex.findAll(text)) {
        append(text.substring(lastIndex, match.range.first))
        withLink(
            LinkAnnotation.Url(
                url = match.value,
                styles = TextLinkStyles(
                    style = SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                    ),
                ),
            ),
        ) {
            append(match.value)
        }
        lastIndex = match.range.last + 1
    }
    append(text.substring(lastIndex))
}

/**
 * Like [Modifier.clickable], but also [clip]s this element to [shape] *first* — fixes a
 * recurring Compose Desktop gotcha: a plain `.clickable(...)` renders its click/focus ripple
 * as a plain rectangle that overflows past rounded corners, because ripple indication only
 * respects a `clip` earlier in the *same* modifier chain — a separately-drawn
 * background/border shape doesn't constrain it.
 *
 * Use this instead of `.clickable(...)` for any rounded chip, pill, card, or list row.
 */
fun Modifier.clickableRounded(
    shape: Shape,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier = this.clip(shape).clickable(enabled = enabled, onClickLabel = onClickLabel, onClick = onClick)

/**
 * Composable widgets and layout tokens shared across the app — dialogs, dropdown menus,
 * form fields, cards, spinners, popups. For color tokens (backgrounds, borders, content
 * colors), see [AppColors]; this object consumes those tokens but doesn't define new ones.
 */
object AppComponents {

    // Shared spacing/tokens for scaffold-style dialogs.
    val dialogContentPadding: Dp = 24.dp
    val dialogSectionSpacing: Dp = 16.dp
    val dialogActionBarMinHeight: Dp = 56.dp
    val dialogScrollbarPadding: Dp = 12.dp

    /** Test tag of the close button that [alertDialog] shows at its top right. */
    const val DIALOG_CLOSE_TEST_TAG = "dialog-close"

    // ── Navigation ───────────────────────────────────────────────────────────

    /** Corner radius for the selected-item background in all navigation components. */
    val navigationItemShape: Shape = RoundedCornerShape(8.dp)

    // ── Cards ─────────────────────────────────────────────────────────────────

    /**
     * A card with standardized hover behavior across all themes.
     *
     * Bakes in:
     * - `.clip(shape)` before `hoverable`/`clickable` so the ripple/hover highlight is always
     *   clipped to rounded corners.
     * - Default: [AppColors.Elevation.RAISED] + [AppColors.codeBlockBorderColor] border.
     * - Hover: [AppColors.Elevation.SELECTED] + `primary.copy(alpha = 0.4f)` border — same
     *   tier used for an actually-selected item, so hover and selection never look different.
     *
     * [content] receives the card's own `isHovered` state — use this (instead of attaching a
     * second, separate `hoverable`/`MutableInteractionSource` inside the card body) whenever an
     * icon or detail inside the card needs to react to hover. Reusing the single interaction
     * source the card itself uses to drive its background keeps both in perfect sync and avoids
     * stacking multiple `hoverable` modifiers on the same node.
     *
     * Use this instead of bare [Card] whenever the card is clickable.
     */
    @Composable
    fun clickableCard(
        onClick: (() -> Unit)?,
        modifier: Modifier = Modifier,
        shape: Shape = MaterialTheme.shapes.medium,
        colors: CardColors = AppColors.cardColors(AppColors.Elevation.RAISED),
        content: @Composable ColumnScope.(isHovered: Boolean) -> Unit,
    ) {
        AppSelectableSurfaces.clickableCard(onClick, modifier, shape, colors, content)
    }

    // ── Chips ─────────────────────────────────────────────────────────────────

    /**
     * A selectable filter chip with standardized hover behavior.
     *
     * Material3's [androidx.compose.material3.FilterChip] draws its own hover/focus ring
     * *in addition to* any explicit `border`, causing a visible double border on desktop hover.
     * We avoid that by disabling the built-in indication (`indication = null`) and drawing a
     * single border ourselves — same approach as [clickableCard]. [Modifier.selectable] (not
     * plain `clickable`) preserves selected-state semantics for accessibility, and the border
     * widens on keyboard focus to replace the suppressed default focus ring.
     *
     * @param label Text shown in the chip.
     * @param selected Whether the chip is selected.
     * @param onClick Called when the chip is clicked.
     * @param modifier Modifier applied to the chip.
     * @param enabled When false, the chip ignores clicks and hover, and its label is dimmed.
     * @param hue Optional identity color for chips that stand for distinct peers (e.g. catalog
     *            categories). Unselected chips use the hue's soft style and the selected chip its
     *            solid style. Leave `null` for neutral filters such as "All" or "Pinned".
     * @param shape Shape of the chip and its border.
     */
    @Composable
    fun filterChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        hue: AppColors.CategoricalHue? = null,
        shape: Shape = RoundedCornerShape(8.dp),
    ) {
        AppSelectableSurfaces.filterChip(label, selected, onClick, modifier, enabled, hue, shape)
    }

    // ── Inputs ────────────────────────────────────────────────────────────────

    /**
     * Themed [OutlinedTextField] with default colors from [AppColors.outlinedTextFieldColors].
     */
    @Composable
    fun appOutlinedTextField(
        value: String,
        onValueChange: (String) -> Unit,
        modifier: Modifier = Modifier,
        label: (@Composable () -> Unit)? = null,
        placeholder: (@Composable () -> Unit)? = null,
        leadingIcon: (@Composable () -> Unit)? = null,
        trailingIcon: (@Composable () -> Unit)? = null,
        supportingText: (@Composable () -> Unit)? = null,
        isError: Boolean = false,
        enabled: Boolean = true,
        readOnly: Boolean = false,
        singleLine: Boolean = false,
        maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
        keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
        keyboardActions: KeyboardActions = KeyboardActions.Default,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            label = label,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            supportingText = supportingText,
            isError = isError,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            maxLines = maxLines,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            colors = AppColors.outlinedTextFieldColors(),
        )
    }

    /**
     * A themed [OutlinedSecureTextField] for secret values (API keys, passwords).
     *
     * Fully masked by default, with an inline eye-icon toggle to reveal the value. Visibility state is local to
     * each call site and resets when it leaves composition. Secure fields are always single-line.
     */
    @Composable
    fun appSecretTextField(
        value: String,
        onValueChange: (String) -> Unit,
        modifier: Modifier = Modifier,
        label: (@Composable () -> Unit)? = null,
        placeholder: (@Composable () -> Unit)? = null,
        supportingText: (@Composable () -> Unit)? = null,
        isError: Boolean = false,
        enabled: Boolean = true,
        colors: TextFieldColors = AppColors.outlinedTextFieldColors(),
    ) {
        var isSecretVisible by remember { mutableStateOf(false) }

        OutlinedSecureTextField(
            state = rememberSyncedTextFieldState(value, onValueChange),
            modifier = modifier,
            label = label?.let { content -> { content() } },
            placeholder = placeholder,
            supportingText = supportingText,
            isError = isError,
            enabled = enabled,
            textObfuscationMode = if (isSecretVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            trailingIcon = {
                IconButton(
                    onClick = { isSecretVisible = !isSecretVisible },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        imageVector = if (isSecretVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = stringResource(
                            if (isSecretVisible) "mcp.instance.password.hide" else "mcp.instance.password.show",
                        ),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            colors = colors,
        )
    }

    // ── Form Fields ───────────────────────────────────────────────────────────

    /**
     * Standardised form-field layout with consistent vertical rhythm:
     *
     * ```
     * [Label]           ┐
     * [Description]     ┘ extraSmall gap — label and description belong together
     *                     small gap — breath before the interactive control
     * [content slot]    ← text field, secret field, button row, etc.
     * [hint slot]         extraSmall gap — hint is a sub-annotation of the input
     * ```
     *
     * @param label       Field label rendered in [AppTextStyles.groupTitle].
     * @param description One-line helper text rendered in [AppTextStyles.caption].
     * @param modifier    Modifier applied to the field's column.
     * @param required    When `true`, appends " *" to the label.
     * @param hint        Optional composable rendered below [content] (e.g. the currently
     *                    selected option description for a SelectField).
     * @param content     The interactive control (text field, button row, etc.).
     */
    @Composable
    fun formField(
        label: String,
        description: String,
        modifier: Modifier = Modifier,
        required: Boolean = false,
        hint: (@Composable () -> Unit)? = null,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        Column(modifier = modifier.fillMaxWidth()) {
            Text(
                text = if (required) "$label *" else label,
                style = AppTextStyles.groupTitle,
            )
            Spacer(Modifier.height(Spacing.extraSmall))
            Text(text = description, style = AppTextStyles.caption)
            Spacer(Modifier.height(Spacing.small))
            content()
            if (hint != null) {
                Spacer(Modifier.height(Spacing.extraSmall))
                hint()
            }
        }
    }

    /**
     * A themed [DropdownMenuItem] with consistent UX across the app:
     * - Always reserves leading-icon space for a [Check] mark, rendered transparently when
     *   not selected — keeps item texts left-aligned regardless of selection.
     * - Shows a hand [PointerIcon] on hover.
     * - Optionally renders a subtle [HorizontalDivider] below the item — pass
     *   `showDivider = false` for the last item in a list.
     */
    @Composable
    fun themedDropdownMenuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        isSelected: Boolean = false,
        showDivider: Boolean = false,
        enabled: Boolean = true,
        trailingIcon: (@Composable () -> Unit)? = null,
        contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        AppMenuLayouts.themedDropdownMenuItem(
            text = text,
            onClick = onClick,
            modifier = modifier,
            isSelected = isSelected,
            showDivider = showDivider,
            enabled = enabled,
            trailingIcon = trailingIcon,
            contentPadding = contentPadding,
        )
    }

    /**
     * Density-scaled minimum height for dropdown/menu items: a compact desktop row (28.dp at the comfortable density)
     * that grows and shrinks with [LocalLayoutDensity], instead of Material3's fixed 48.dp touch target.
     */
    val menuItemMinHeight: Dp
        @Composable get() = 28.dp * LocalLayoutDensity.current.scale

    /** Density-aware content padding for dropdown/menu items, scaling with [LocalLayoutDensity]. */
    val menuItemContentPadding: PaddingValues
        @Composable get() = PaddingValues(horizontal = Spacing.medium, vertical = Spacing.extraSmall)

    /**
     * Narrowest a menu row gets, scaled with the user's font size. A menu is as wide as its widest row, between this
     * and [menuItemMaxWidth].
     */
    val menuItemMinWidth: Dp
        @Composable get() = 240.dp * LocalFontScale.current

    /**
     * Widest a menu row gets, scaled with the user's font size. A longer label is cut with "…" (see [menuItemLabel]),
     * and the shortcut or submenu arrow stays visible on the right.
     */
    val menuItemMaxWidth: Dp
        @Composable get() = 360.dp * LocalFontScale.current

    /**
     * The standard menu row for this app: [AppTextStyles.menuItem] text, density-aware via
     * [menuItemMinHeight]/[menuItemContentPadding], between [menuItemMinWidth] and [menuItemMaxWidth] wide, and a hand
     * [PointerIcon] on hover.
     *
     * The label takes the space left after [leadingIcon] and [trailingIcon], so a shortcut or submenu arrow in
     * [trailingIcon] always stays visible on the right; render the label with [menuItemLabel] to keep it on one line.
     * [trailingIcon] lays out its content in a row, so it can hold a count next to an arrow.
     *
     * Use this instead of a raw [DropdownMenuItem] anywhere in the app that renders items inside a dropdown or context
     * menu. Material3's [DropdownMenuItem] can't do it: it uses `labelLarge`, a 48.dp minimum height and a 280.dp
     * maximum width.
     */
    @Composable
    fun menuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        leadingIcon: (@Composable () -> Unit)? = null,
        trailingIcon: (@Composable () -> Unit)? = null,
        enabled: Boolean = true,
        colors: MenuItemColors = MenuDefaults.itemColors(),
        contentPadding: PaddingValues = menuItemContentPadding,
    ) {
        AppMenuLayouts.menuItem(
            text = text,
            onClick = onClick,
            modifier = modifier,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            enabled = enabled,
            colors = colors,
            contentPadding = contentPadding,
        )
    }

    /**
     * A one-line label for [menuItem], cut with "…" when the menu reaches [menuItemMaxWidth].
     *
     * @param text The label.
     * @param color The label color, e.g. the error color of a delete action; by default the menu's text color.
     */
    @Composable
    fun menuItemLabel(
        text: String,
        color: Color = Color.Unspecified,
    ) {
        Text(text = text, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

    /** The app's dropdown menu: popup colors, a border, and items in the compact [appMenuTheme] text. */
    @Composable
    fun dropdownMenu(
        expanded: Boolean,
        onDismissRequest: () -> Unit,
        modifier: Modifier = Modifier,
        offset: DpOffset = DpOffset.Zero,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        AppMenuLayouts.dropdownMenu(expanded, onDismissRequest, modifier, offset, content)
    }

    /**
     * Material 3 alert dialog in the app's popup theme, with a close (✕) button at its top right.
     *
     * The [title] slot gets [AppTextStyles.dialogTitle], so pass a plain `Text(title)` without a
     * `style` or `color`.
     *
     * The close button keeps every dialog dismissible even when its action buttons cannot be
     * reached (for example, when a Swing component paints over them). It calls [onCloseRequest],
     * which defaults to [onDismissRequest]; pass `null` to hide the button. A dialog whose
     * [onDismissRequest] only steps back inside a multi-step flow should pass an
     * [onCloseRequest] that closes the whole dialog.
     *
     * The layout mirrors Material 3's `AlertDialog`, which cannot host the button itself because
     * its content container is internal. Like the other shared dialogs, menus and popups, it
     * freezes the Swing terminal while shown so the terminal doesn't paint over it.
     */
    @Composable
    fun alertDialog(
        onDismissRequest: () -> Unit,
        confirmButton: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        dismissButton: @Composable (() -> Unit)? = null,
        icon: @Composable (() -> Unit)? = null,
        title: @Composable (() -> Unit)? = null,
        text: @Composable (() -> Unit)? = null,
        shape: Shape = AlertDialogDefaults.shape,
        containerColor: Color = MaterialTheme.colorScheme.surface,
        iconContentColor: Color = AlertDialogDefaults.iconContentColor,
        titleContentColor: Color = AlertDialogDefaults.titleContentColor,
        textContentColor: Color = AlertDialogDefaults.textContentColor,
        tonalElevation: Dp = AppColors.popupSurfaceTonalElevation,
        properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        onCloseRequest: (() -> Unit)? = onDismissRequest,
    ) {
        AppDialogLayouts.alertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = confirmButton,
            modifier = modifier,
            dismissButton = dismissButton,
            icon = icon,
            title = title,
            text = text,
            shape = shape,
            containerColor = containerColor,
            iconContentColor = iconContentColor,
            titleContentColor = titleContentColor,
            textContentColor = textContentColor,
            tonalElevation = tonalElevation,
            properties = properties,
            onCloseRequest = onCloseRequest,
        )
    }

    /**
     * A scaffold-style dialog with a scrollable content area, sticky title bar, and action bar.
     *
     * **Scroll contract** — this composable internally wraps its content in a `verticalScroll`.
     * Do **not** apply [androidx.compose.foundation.verticalScroll] or
     * [androidx.compose.foundation.horizontalScroll] directly inside [content] without a
     * bounded `heightIn`/`height` constraint, or it throws an [IllegalStateException] at
     * runtime ("Vertically scrollable component was measured with infinity maximum height").
     *
     * ℹ️ The `NestedScrollInScrollingWrapper` Detekt rule enforces this automatically.
     *
     * For an independently scrollable sub-list, give the inner container an explicit
     * max-height constraint first:
     * ```kotlin
     * Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())
     * ```
     *
     * @param onDismissRequest Called when the dialog is dismissed (e.g. back press or click outside).
     * @param actions Optional action bar content shown below the scrollable area.
     * @param modifier Modifier applied to the dialog surface.
     * @param width Width of the dialog.
     * @param maxHeightFraction Maximum height as a fraction of the window height (clamped to 0.35–1).
     * @param properties Dialog properties; only the dismiss behaviours are honoured.
     * @param shape Shape of the dialog surface.
     * @param containerColor Background color of the dialog surface.
     * @param tonalElevation Tonal elevation of the dialog surface.
     * @param contentPadding Padding around the dialog content.
     * @param sectionSpacing Spacing between the title bar, content children, and action bar.
     * @param onCloseRequest Action for the title-bar ✕; defaults to [onDismissRequest], or pass
     *   `null` to hide it.
     * @param title Optional title shown in the title bar.
     * @param stickyHeader Optional composable rendered between the title bar and the
     *   scrollable content area, outside the scroll viewport — for controls that must stay
     *   visible regardless of scroll position (e.g. a search field above a long model list).
     *   Each child is separated by [sectionSpacing].
     * @param showSectionDividers Whether to draw dividers above and below the scrollable content.
     * @param content The scrollable dialog content.
     */
    @Composable
    fun scaffoldDialog(
        onDismissRequest: () -> Unit,
        actions: (@Composable RowScope.() -> Unit)? = null,
        modifier: Modifier = Modifier,
        width: Dp = 650.dp,
        maxHeightFraction: Float = 0.85f,
        properties: DialogProperties = DialogProperties(dismissOnClickOutside = false),
        shape: Shape = MaterialTheme.shapes.large,
        containerColor: Color = MaterialTheme.colorScheme.surface,
        tonalElevation: Dp = AppColors.popupSurfaceTonalElevation,
        contentPadding: Dp = dialogContentPadding,
        sectionSpacing: Dp = dialogSectionSpacing,
        onCloseRequest: (() -> Unit)? = onDismissRequest,
        title: @Composable (() -> Unit)? = null,
        stickyHeader: (@Composable ColumnScope.() -> Unit)? = null,
        showSectionDividers: Boolean = false,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        AppDialogLayouts.scaffoldDialog(
            onDismissRequest = onDismissRequest,
            actions = actions,
            modifier = modifier,
            width = width,
            maxHeightFraction = maxHeightFraction,
            properties = properties,
            shape = shape,
            containerColor = containerColor,
            tonalElevation = tonalElevation,
            contentPadding = contentPadding,
            sectionSpacing = sectionSpacing,
            onCloseRequest = onCloseRequest,
            title = title,
            stickyHeader = stickyHeader,
            showSectionDividers = showSectionDividers,
            content = content,
        )
    }

    /** Like [scaffoldDialog], with a lazy list body. Pass no [actions] to drop the bottom action bar. */
    @Composable
    fun scaffoldDialogLazyColumn(
        onDismissRequest: () -> Unit,
        actions: (@Composable RowScope.() -> Unit)? = null,
        modifier: Modifier = Modifier,
        width: Dp = 650.dp,
        maxHeightFraction: Float = 0.85f,
        properties: DialogProperties = DialogProperties(dismissOnClickOutside = false),
        shape: Shape = MaterialTheme.shapes.large,
        containerColor: Color = MaterialTheme.colorScheme.surface,
        tonalElevation: Dp = AppColors.popupSurfaceTonalElevation,
        contentPadding: Dp = dialogContentPadding,
        sectionSpacing: Dp = dialogSectionSpacing,
        onCloseRequest: (() -> Unit)? = onDismissRequest,
        listState: LazyListState = rememberLazyListState(),
        itemSpacing: Dp = sectionSpacing,
        title: @Composable (() -> Unit)? = null,
        stickyHeader: (@Composable ColumnScope.() -> Unit)? = null,
        content: LazyListScope.() -> Unit,
    ) {
        AppDialogLayouts.scaffoldDialogLazyColumn(
            onDismissRequest = onDismissRequest,
            actions = actions,
            modifier = modifier,
            width = width,
            maxHeightFraction = maxHeightFraction,
            properties = properties,
            shape = shape,
            containerColor = containerColor,
            tonalElevation = tonalElevation,
            contentPadding = contentPadding,
            sectionSpacing = sectionSpacing,
            onCloseRequest = onCloseRequest,
            listState = listState,
            itemSpacing = itemSpacing,
            title = title,
            stickyHeader = stickyHeader,
            content = content,
        )
    }

    /**
     * Like [scaffoldDialog], with a fixed size taken from the window and a body that does not
     * scroll. The body fills the rest of the dialog, so its own lazy lists can scroll. Small windows
     * get [widthFraction] and [heightFraction]; large ones stop at [maxWidthCap] and [maxHeightCap].
     * [bodyBottomPadding] of 0 lets a body with split panes run its dividers to the dialog's bottom edge, and
     * [bodyHorizontalPadding] of 0 runs its outer panes to the side edges.
     */
    @Composable
    fun scaffoldDialogFixedBody(
        onDismissRequest: () -> Unit,
        modifier: Modifier = Modifier,
        widthFraction: Float = 0.92f,
        minWidth: Dp = 720.dp,
        maxWidthCap: Dp = 1_280.dp,
        heightFraction: Float = 0.9f,
        maxHeightCap: Dp = 860.dp,
        properties: DialogProperties = DialogProperties(dismissOnClickOutside = false),
        shape: Shape = MaterialTheme.shapes.large,
        containerColor: Color = MaterialTheme.colorScheme.surface,
        tonalElevation: Dp = AppColors.popupSurfaceTonalElevation,
        contentPadding: Dp = dialogContentPadding,
        bodyBottomPadding: Dp = contentPadding,
        bodyHorizontalPadding: Dp = contentPadding,
        sectionSpacing: Dp = dialogSectionSpacing,
        onCloseRequest: (() -> Unit)? = onDismissRequest,
        title: @Composable (() -> Unit)? = null,
        stickyHeader: (@Composable ColumnScope.() -> Unit)? = null,
        content: @Composable BoxScope.() -> Unit,
    ) {
        AppDialogLayouts.scaffoldDialogFixedBody(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            widthFraction = widthFraction,
            minWidth = minWidth,
            maxWidthCap = maxWidthCap,
            heightFraction = heightFraction,
            maxHeightCap = maxHeightCap,
            properties = properties,
            shape = shape,
            containerColor = containerColor,
            tonalElevation = tonalElevation,
            contentPadding = contentPadding,
            bodyBottomPadding = bodyBottomPadding,
            bodyHorizontalPadding = bodyHorizontalPadding,
            sectionSpacing = sectionSpacing,
            onCloseRequest = onCloseRequest,
            title = title,
            stickyHeader = stickyHeader,
            content = content,
        )
    }

    /**
     * The size of a [scaffoldDialogFixedBody] in a window of [windowSize]: a fraction of the window,
     * capped on large screens. The width never goes below [minWidth] unless the window is narrower.
     */
    internal fun fixedDialogSize(
        windowSize: DpSize,
        widthFraction: Float = 0.92f,
        minWidth: Dp = 720.dp,
        maxWidthCap: Dp = 1_280.dp,
        heightFraction: Float = 0.9f,
        maxHeightCap: Dp = 860.dp,
    ): DpSize {
        val width = (windowSize.width * widthFraction)
            .coerceIn(minOf(minWidth, windowSize.width), maxWidthCap)
        val height = minOf(windowSize.height * heightFraction, maxHeightCap)
        return DpSize(width, height)
    }

    /**
     * Standardised small loading spinner for all UI contexts.
     *
     * Color defaults to [LocalContentColor] so it automatically matches its container
     * (onPrimary inside a `primaryButton`, onPrimaryContainer on an accent card, onSurface
     * on a plain surface).
     *
     * Bakes in `strokeWidth = 2.dp` (lighter than M3's 4.dp default) for inline use.
     *
     * @param modifier Modifier applied to the spinner.
     * @param size  Spinner diameter. 16.dp when inline in a button, 18.dp standalone (default).
     * @param color Override only when a dynamic/semantic color is needed (e.g. a status color).
     * @param trackColor Optional color of the track behind the arc; the default track is used when null.
     */
    @Composable
    fun loadingSpinner(
        modifier: Modifier = Modifier,
        size: Dp = 18.dp,
        color: Color = LocalContentColor.current,
        trackColor: Color? = null,
    ) {
        if (trackColor != null) {
            CircularProgressIndicator(
                modifier = modifier.size(size),
                strokeWidth = 2.dp,
                color = color,
                trackColor = trackColor,
            )
        } else {
            CircularProgressIndicator(
                modifier = modifier.size(size),
                strokeWidth = 2.dp,
                color = color,
            )
        }
    }

    @Composable
    fun scrollbarStyle(): ScrollbarStyle = ScrollbarStyle(
        minimalHeight = 16.dp,
        thickness = 6.dp,
        shape = MaterialTheme.shapes.small,
        hoverDurationMillis = 300,
        unhoverColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
        hoverColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
    )

    /**
     * A floating popup anchored to any position via [positionProvider], using the same
     * background, border, and elevation tokens as other popup surfaces in the app.
     *
     * Use this instead of a raw [Popup] + [Surface] for a custom-positioned overlay (e.g. an
     * upward-opening chip picker, command palette).
     *
     * The content is in [appMenuTheme], so a `DropdownMenuItem` gets the [AppTextStyles.menuItem] size of
     * [dropdownMenu]. This also changes other `labelLarge` content such as buttons and [AppTextStyles.groupTitle],
     * but not text fields or other typography slots.
     */
    @Composable
    fun anchoredPopup(
        positionProvider: PopupPositionProvider,
        onDismissRequest: () -> Unit,
        modifier: Modifier = Modifier,
        shape: Shape = MaterialTheme.shapes.medium,
        properties: PopupProperties = PopupProperties(focusable = true),
        content: @Composable ColumnScope.() -> Unit,
    ) {
        AppMenuLayouts.anchoredPopup(positionProvider, onDismissRequest, modifier, shape, properties, content)
    }

    /**
     * Single-line text that reveals ellipsis-truncated content when hovered, by scrolling
     * horizontally at a constant speed — the classic "marquee on hover" pattern for long
     * list-item titles (session names, project names, tab titles, etc.).
     *
     * Text that already fits the available width never scrolls.
     *
     * @param text The text to show on a single line.
     * @param isHovered Drives the scroll: `true` starts/holds it, `false` stops it immediately
     *   and the caller's own truncation (`TextOverflow.Ellipsis`) applies.
     * @param modifier Modifier applied to the text.
     * @param style Text style.
     * @param color Text color; [Color.Unspecified] uses the style's color.
     */
    @Composable
    fun marqueeText(
        text: String,
        isHovered: Boolean,
        modifier: Modifier = Modifier,
        style: TextStyle = LocalTextStyle.current,
        color: Color = Color.Unspecified,
    ) {
        val marqueeModifier = if (isHovered) {
            Modifier.basicMarquee(
                iterations = Int.MAX_VALUE,
                animationMode = MarqueeAnimationMode.Immediately,
                velocity = 40.dp,
                initialDelayMillis = 0,
            )
        } else {
            Modifier
        }
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.then(marqueeModifier),
        )
    }

    // ── Settings form fields ─────────────────────────────────────────────────
    //
    // Shared "blur-to-save" editors used across every Settings sub-page (Advanced/RAG/Models,
    // Local LLM launch parameters, Voice TTS cache limits, etc.) — previously duplicated nearly
    // verbatim in each section (e.g. `settingsIntField`/`localLlmIntField`/`voiceIntField` were
    // the same component three times over). All of them: show the raw editable value while
    // focused, reformat on blur, and call `onValueChange` only with an already-validated value.
    // When a minimum is configurable, out-of-range/non-numeric input is *rejected* (flagged via
    // `isError` and reverted to the last valid value) rather than silently clamped, so whatever
    // is shown as "saved" always matches what's actually persisted.

    /**
     * Numeric [Int] launch/config-parameter field with "blur-to-save" UX. See the section doc
     * above for the shared rejection-over-clamping validation contract.
     */
    @Composable
    fun settingsIntField(
        label: String,
        hint: String,
        value: Int,
        onValueChange: (Int) -> Unit,
        minValue: Int = Int.MIN_VALUE,
        labelStyle: TextStyle = AppTextStyles.body,
        hintStyle: TextStyle = AppTextStyles.caption,
        colors: TextFieldColors = AppColors.outlinedTextFieldColors(),
        maxValue: Int = Int.MAX_VALUE,
    ) {
        AppSettingsFields.settingsIntField(label, hint, value, onValueChange, minValue, labelStyle, hintStyle, colors, maxValue)
    }

    /** Numeric [Long] launch/config-parameter field — see [settingsIntField]'s doc. */
    @Composable
    fun settingsLongField(
        label: String,
        hint: String,
        value: Long,
        onValueChange: (Long) -> Unit,
        minValue: Long? = null,
        labelStyle: TextStyle = AppTextStyles.body,
        hintStyle: TextStyle = AppTextStyles.caption,
        colors: TextFieldColors = AppColors.outlinedTextFieldColors(),
    ) {
        AppSettingsFields.settingsLongField(label, hint, value, onValueChange, minValue, labelStyle, hintStyle, colors)
    }

    /**
     * Numeric [Double] launch/config-parameter field (e.g. a similarity threshold, a
     * rope-frequency scale). Unlike [settingsIntField]/[settingsLongField], there is no
     * `minValue` — callers needing a floor should validate in their own `onValueChange`.
     */
    @Composable
    fun settingsDoubleField(
        label: String,
        hint: String,
        value: Double,
        onValueChange: (Double) -> Unit,
        labelStyle: TextStyle = AppTextStyles.body,
        hintStyle: TextStyle = AppTextStyles.caption,
        colors: TextFieldColors = AppColors.outlinedTextFieldColors(),
    ) {
        AppSettingsFields.settingsDoubleField(label, hint, value, onValueChange, labelStyle, hintStyle, colors)
    }

    /**
     * Editable comma-separated [Set<String>] field. Displays items joined by `", "` and
     * re-parses on focus-lost by splitting on commas (trimming whitespace, dropping empties).
     */
    @Composable
    fun settingsStringSetField(
        label: String,
        hint: String,
        value: Set<String>,
        onValueChange: (Set<String>) -> Unit,
        labelStyle: TextStyle = AppTextStyles.body,
        hintStyle: TextStyle = AppTextStyles.caption,
        colors: TextFieldColors = AppColors.outlinedTextFieldColors(),
    ) {
        AppSettingsFields.settingsStringSetField(label, hint, value, onValueChange, labelStyle, hintStyle, colors)
    }

    /**
     * Boolean config-parameter toggle: label + hint on the left, [Switch] on the right,
     * persisted immediately (no blur-to-save debounce needed for a binary value).
     */
    @Composable
    fun settingsBooleanField(
        label: String,
        hint: String,
        value: Boolean,
        onValueChange: (Boolean) -> Unit,
        labelStyle: TextStyle = AppTextStyles.body,
        hintStyle: TextStyle = AppTextStyles.caption,
    ) {
        AppSettingsFields.settingsBooleanField(label, hint, value, onValueChange, labelStyle, hintStyle)
    }

    /**
     * Generic single-select dropdown field for a fixed list of [options] — label on top, a
     * clickable card showing the current selection, and a [dropdownMenu] of choices. Manages
     * its own expanded/collapsed state internally (unlike [dropdownMenu] itself, which the
     * caller must drive explicitly), since every call site needs exactly one `expanded`
     * boolean with no cross-field interaction.
     *
     * [displayName] lets a raw option value (e.g. `""` for "disabled") be shown as a friendlier
     * localized label without changing the persisted [value].
     */
    @Composable
    fun <T : Any> settingsDropdownField(
        label: String,
        hint: String,
        value: T,
        options: List<T>,
        onValueChange: (T) -> Unit,
        displayName: @Composable (T) -> String = { it.toString() },
        labelStyle: TextStyle = AppTextStyles.fieldLabel,
        hintStyle: TextStyle = AppTextStyles.caption,
    ) {
        AppSettingsFields.settingsDropdownField(label, hint, value, options, onValueChange, displayName, labelStyle, hintStyle)
    }
}
