/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.terminal.freezeTerminalWhileShown

internal object AppDialogLayouts {
    // Metrics of Material 3's alert dialog layout.
    private val alertDialogPadding = 24.dp
    private val alertDialogTitleGap = 16.dp
    private val alertDialogTextGap = 24.dp
    private val alertDialogButtonSpacing = 8.dp

    // The 48.dp close button is centered on the first title line, 12.dp from the right edge.
    private val alertDialogCloseTopPadding = 16.dp
    private val alertDialogCloseEndPadding = 12.dp

    // Width the title keeps free for the close button, which reaches 36.dp into the content area.
    private val alertDialogCloseSpace = 40.dp

    @Composable
    private fun alertDialogContent(
        confirmButton: @Composable () -> Unit,
        dismissButton: @Composable (() -> Unit)?,
        icon: @Composable (() -> Unit)?,
        title: @Composable (() -> Unit)?,
        text: @Composable (() -> Unit)?,
        iconContentColor: Color,
        titleContentColor: Color,
        textContentColor: Color,
        closeSpace: Dp,
    ) {
        Column(modifier = Modifier.padding(alertDialogPadding)) {
            if (icon != null) alertDialogIcon(iconContentColor, icon)
            if (title != null) alertDialogTitle(titleContentColor, centered = icon != null, closeSpace, title)
            if (text != null) {
                // Without a title or icon, the text starts level with the close button.
                alertDialogText(textContentColor, if (title == null && icon == null) closeSpace else 0.dp, text)
            }
            Box(Modifier.align(Alignment.End)) {
                alertDialogSlot(MaterialTheme.colorScheme.primary, MaterialTheme.typography.labelLarge) {
                    alertDialogButtons(confirmButton, dismissButton)
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.alertDialogIcon(contentColor: Color, icon: @Composable () -> Unit) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Box(Modifier.padding(bottom = alertDialogTitleGap).align(Alignment.CenterHorizontally)) {
                icon()
            }
        }
    }

    @Composable
    private fun ColumnScope.alertDialogTitle(
        contentColor: Color,
        centered: Boolean,
        closeSpace: Dp,
        title: @Composable () -> Unit,
    ) {
        alertDialogSlot(contentColor, AppTextStyles.dialogTitle) {
            Box(
                Modifier
                    .padding(bottom = alertDialogTitleGap)
                    .align(if (centered) Alignment.CenterHorizontally else Alignment.Start)
                    // Under an icon the title is centered, so the space is kept on both sides.
                    .padding(start = if (centered) closeSpace else 0.dp, end = closeSpace),
            ) {
                title()
            }
        }
    }

    @Composable
    private fun ColumnScope.alertDialogText(
        contentColor: Color,
        closeSpace: Dp,
        text: @Composable () -> Unit,
    ) {
        alertDialogSlot(contentColor, MaterialTheme.typography.bodyMedium) {
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .padding(bottom = alertDialogTextGap)
                    .align(Alignment.Start)
                    .padding(end = closeSpace),
            ) {
                text()
            }
        }
    }

    /** Gives a dialog slot the content color and text style Material 3 applies to it. */
    @Composable
    private fun alertDialogSlot(
        contentColor: Color,
        textStyle: TextStyle,
        content: @Composable () -> Unit,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides LocalTextStyle.current.merge(textStyle),
            content = content,
        )
    }

    @Composable
    private fun alertDialogButtons(
        confirmButton: @Composable () -> Unit,
        dismissButton: @Composable (() -> Unit)?,
    ) {
        val buttonPaddingFromMinimumSize =
            LocalMinimumInteractiveComponentSize.current.takeOrElse { 0.dp } - ButtonDefaults.MinHeight
        val rowSpacing = (alertDialogButtonSpacing - buttonPaddingFromMinimumSize)
            .coerceIn(0.dp, alertDialogButtonSpacing)
        val layoutDirection = LocalLayoutDirection.current
        val mirroredDirection =
            if (layoutDirection == LayoutDirection.Ltr) LayoutDirection.Rtl else LayoutDirection.Ltr

        // Mirroring the row puts the confirm button at the end, and first when the row wraps.
        CompositionLocalProvider(LocalLayoutDirection provides mirroredDirection) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(alertDialogButtonSpacing),
                verticalArrangement = Arrangement.spacedBy(rowSpacing),
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    confirmButton()
                    dismissButton?.invoke()
                }
            }
        }
    }

    @Composable
    private fun dialogCloseButton(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .then(modifier)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag(AppComponents.DIALOG_CLOSE_TEST_TAG),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource("dialog.close"),
            )
        }
    }

    @Composable
    private fun BoxScope.alertDialogCloseButton(onClick: () -> Unit) {
        dialogCloseButton(
            onClick = onClick,
            modifier = Modifier
                .align(Alignment.TopEnd)
                // Keeps the button from being stretched to the dialog's minimum width.
                .wrapContentSize(Alignment.TopEnd)
                .padding(top = alertDialogCloseTopPadding, end = alertDialogCloseEndPadding),
        )
    }

    /**
     * Shared title-bar + optional sticky-header slot used by all scaffold dialog variants. The
     * title slot gets [AppTextStyles.dialogTitle], like [alertDialog]'s.
     */
    @Composable
    private fun scaffoldDialogHeader(
        title: (@Composable () -> Unit)?,
        onCloseRequest: (() -> Unit)?,
        stickyHeader: (@Composable ColumnScope.() -> Unit)?,
        sectionSpacing: Dp,
    ) {
        if (title != null || onCloseRequest != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (title != null) {
                        CompositionLocalProvider(
                            LocalTextStyle provides LocalTextStyle.current.merge(AppTextStyles.dialogTitle),
                            content = title,
                        )
                    }
                }
                if (onCloseRequest != null) {
                    dialogCloseButton(onClick = onCloseRequest)
                }
            }
        }

        if (stickyHeader != null) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                content = stickyHeader,
            )
        }
    }

    @Composable
    fun alertDialog(
        onDismissRequest: () -> Unit,
        confirmButton: @Composable () -> Unit,
        modifier: Modifier,
        dismissButton: @Composable (() -> Unit)?,
        icon: @Composable (() -> Unit)?,
        title: @Composable (() -> Unit)?,
        text: @Composable (() -> Unit)?,
        shape: Shape,
        containerColor: Color,
        iconContentColor: Color,
        titleContentColor: Color,
        textContentColor: Color,
        tonalElevation: Dp,
        properties: DialogProperties,
        onCloseRequest: (() -> Unit)?,
    ) {
        freezeTerminalWhileShown()
        val border = AppColors.popupBorderStroke()
        appPopupTheme {
            BasicAlertDialog(
                onDismissRequest = onDismissRequest,
                modifier = modifier.border(border.width, border.brush, shape),
                properties = properties,
            ) {
                Surface(shape = shape, color = containerColor, tonalElevation = tonalElevation) {
                    // Propagating the minimum constraints keeps the dialog's minimum width, which
                    // the content needs to push its buttons to the right edge.
                    Box(propagateMinConstraints = true) {
                        alertDialogContent(
                            confirmButton = confirmButton,
                            dismissButton = dismissButton,
                            icon = icon,
                            title = title,
                            text = text,
                            iconContentColor = iconContentColor,
                            titleContentColor = titleContentColor,
                            textContentColor = textContentColor,
                            closeSpace = if (onCloseRequest != null) alertDialogCloseSpace else 0.dp,
                        )
                        if (onCloseRequest != null) alertDialogCloseButton(onCloseRequest)
                    }
                }
            }
        }
    }

    @Composable
    private fun scaffoldDialogActions(
        actions: @Composable RowScope.() -> Unit,
        contentPadding: Dp,
        sectionSpacing: Dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppComponents.dialogActionBarMinHeight)
                .padding(horizontal = contentPadding)
                .padding(top = sectionSpacing),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }

    @Composable
    fun scaffoldDialog(
        onDismissRequest: () -> Unit,
        actions: (@Composable RowScope.() -> Unit)?,
        modifier: Modifier,
        width: Dp,
        maxHeightFraction: Float,
        properties: DialogProperties,
        shape: Shape,
        containerColor: Color,
        tonalElevation: Dp,
        contentPadding: Dp,
        sectionSpacing: Dp,
        onCloseRequest: (() -> Unit)?,
        title: @Composable (() -> Unit)?,
        stickyHeader: (@Composable ColumnScope.() -> Unit)?,
        showSectionDividers: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        freezeTerminalWhileShown()
        val safeMaxHeightFraction = maxHeightFraction.coerceIn(0.35f, 1f)
        val resolvedProperties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        )
        val border = AppColors.popupBorderStroke()
        Dialog(onDismissRequest = onDismissRequest, properties = resolvedProperties) {
            appPopupTheme {
                BoxWithConstraints {
                    Surface(
                        modifier = modifier
                            .width(width)
                            .heightIn(max = maxHeight * safeMaxHeightFraction)
                            .border(border.width, border.brush, shape),
                        shape = shape,
                        color = containerColor,
                        tonalElevation = tonalElevation,
                    ) {
                        val scrollState = rememberScrollState()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = contentPadding),
                            verticalArrangement = Arrangement.Top,
                        ) {
                            // Header/sticky-header carry their own horizontal padding so that
                            // the section dividers can bleed edge-to-edge.
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentPadding)
                                    .padding(bottom = sectionSpacing),
                                verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                            ) {
                                scaffoldDialogHeader(title, onCloseRequest, stickyHeader, sectionSpacing)
                            }

                            if (showSectionDividers) HorizontalDivider()

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = contentPadding)
                                        .padding(top = sectionSpacing, bottom = sectionSpacing)
                                        .padding(end = AppComponents.dialogScrollbarPadding)
                                        .verticalScroll(scrollState),
                                    verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                                    content = content,
                                )

                                if (scrollState.maxValue > 0) {
                                    VerticalScrollbar(
                                        adapter = rememberScrollbarAdapter(scrollState),
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .fillMaxHeight(),
                                        style = AppComponents.scrollbarStyle(),
                                    )
                                }
                            }

                            if (showSectionDividers) HorizontalDivider()

                            actions?.let { scaffoldDialogActions(it, contentPadding, sectionSpacing) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun scaffoldDialogLazyColumn(
        onDismissRequest: () -> Unit,
        actions: (@Composable RowScope.() -> Unit)?,
        modifier: Modifier,
        width: Dp,
        maxHeightFraction: Float,
        properties: DialogProperties,
        shape: Shape,
        containerColor: Color,
        tonalElevation: Dp,
        contentPadding: Dp,
        sectionSpacing: Dp,
        onCloseRequest: (() -> Unit)?,
        listState: LazyListState,
        itemSpacing: Dp,
        title: @Composable (() -> Unit)?,
        stickyHeader: (@Composable ColumnScope.() -> Unit)?,
        content: LazyListScope.() -> Unit,
    ) {
        freezeTerminalWhileShown()
        val safeMaxHeightFraction = maxHeightFraction.coerceIn(0.35f, 1f)
        val resolvedProperties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        )
        val border = AppColors.popupBorderStroke()
        Dialog(onDismissRequest = onDismissRequest, properties = resolvedProperties) {
            appPopupTheme {
                BoxWithConstraints {
                    Surface(
                        modifier = modifier
                            .width(width)
                            .heightIn(max = maxHeight * safeMaxHeightFraction)
                            .border(border.width, border.brush, shape),
                        shape = shape,
                        color = containerColor,
                        tonalElevation = tonalElevation,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = contentPadding),
                            verticalArrangement = Arrangement.Top,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentPadding)
                                    .padding(bottom = sectionSpacing),
                                verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                            ) {
                                scaffoldDialogHeader(title, onCloseRequest, stickyHeader, sectionSpacing)
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false),
                            ) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = contentPadding)
                                        .padding(end = AppComponents.dialogScrollbarPadding)
                                        .padding(vertical = sectionSpacing),
                                    verticalArrangement = Arrangement.spacedBy(itemSpacing),
                                    content = content,
                                )

                                VerticalScrollbar(
                                    adapter = rememberScrollbarAdapter(listState),
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .fillMaxHeight(),
                                    style = AppComponents.scrollbarStyle(),
                                )
                            }

                            actions?.let { scaffoldDialogActions(it, contentPadding, sectionSpacing) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun scaffoldDialogFixedBody(
        onDismissRequest: () -> Unit,
        modifier: Modifier,
        widthFraction: Float,
        minWidth: Dp,
        maxWidthCap: Dp,
        heightFraction: Float,
        maxHeightCap: Dp,
        properties: DialogProperties,
        shape: Shape,
        containerColor: Color,
        tonalElevation: Dp,
        contentPadding: Dp,
        bodyBottomPadding: Dp,
        bodyHorizontalPadding: Dp,
        sectionSpacing: Dp,
        onCloseRequest: (() -> Unit)?,
        title: @Composable (() -> Unit)?,
        stickyHeader: (@Composable ColumnScope.() -> Unit)?,
        content: @Composable BoxScope.() -> Unit,
    ) {
        freezeTerminalWhileShown()
        val resolvedProperties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        )
        val border = AppColors.popupBorderStroke()
        Dialog(onDismissRequest = onDismissRequest, properties = resolvedProperties) {
            appPopupTheme {
                BoxWithConstraints {
                    val size = AppComponents.fixedDialogSize(
                        windowSize = DpSize(maxWidth, maxHeight),
                        widthFraction = widthFraction,
                        minWidth = minWidth,
                        maxWidthCap = maxWidthCap,
                        heightFraction = heightFraction,
                        maxHeightCap = maxHeightCap,
                    )
                    Surface(
                        modifier = modifier
                            .size(size)
                            .border(border.width, border.brush, shape),
                        shape = shape,
                        color = containerColor,
                        tonalElevation = tonalElevation,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = contentPadding, bottom = bodyBottomPadding),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentPadding)
                                    .padding(bottom = sectionSpacing),
                                verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                            ) {
                                scaffoldDialogHeader(title, onCloseRequest, stickyHeader, sectionSpacing)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(horizontal = bodyHorizontalPadding),
                                content = content,
                            )
                        }
                    }
                }
            }
        }
    }
}
