/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.focusRequesterAutoFocus

/**
 * Input for renaming a terminal tab, shown just above the composable that hosts it.
 *
 * It opens upward because the terminal below is a Swing component, which paints over any Compose
 * popup or dialog drawn in its area. Enter saves a non-blank name; Esc or a click outside cancels.
 */
@Composable
internal fun terminalTabRenamePopup(
    currentTitle: String,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember(currentTitle) {
        mutableStateOf(TextFieldValue(currentTitle, selection = TextRange(0, currentTitle.length)))
    }
    val focusRequester = remember { FocusRequester() }

    AppComponents.anchoredPopup(
        positionProvider = rememberAboveAnchorPositionProvider(),
        onDismissRequest = onDismiss,
        modifier = Modifier.width(260.dp),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.small)
                .focusRequesterAutoFocus(focusRequester)
                .onPreviewKeyEvent { event ->
                    val isEscape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                    if (isEscape) onDismiss()
                    isEscape
                },
            textStyle = AppTextStyles.body,
            singleLine = true,
            isError = value.text.isBlank(),
            colors = AppColors.outlinedTextFieldColors(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = { value.text.trim().takeIf(String::isNotEmpty)?.let(onRename) },
            ),
        )
    }
}

/** Places a popup just above the composable that hosts it, clear of the Swing terminal below. */
@Composable
internal fun rememberAboveAnchorPositionProvider(): PopupPositionProvider {
    val gap = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
    return remember(gap) { AboveAnchorPositionProvider(gap) }
}

/** Places a popup just above its anchor, kept inside the window. */
private class AboveAnchorPositionProvider(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.left
        } else {
            anchorBounds.right - popupContentSize.width
        }
        val y = anchorBounds.top - popupContentSize.height - gap
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}
