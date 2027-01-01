/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import java.awt.Cursor

/** Height of the controls row under the text area. */
internal val CHAT_INPUT_CONTROLS_HEIGHT = 44.dp
private val TEXT_AREA_VERTICAL_PADDING = 36.dp
private val MIN_INPUT_HEIGHT = 104.dp

/**
 * Height of the input container: follows the text until the user drags the resize handle.
 * Between [defaultHeight] and half the available height.
 */
internal class ChatInputSizing(val lineHeight: Dp) {
    val defaultHeight: Dp = (TEXT_AREA_VERTICAL_PADDING + lineHeight + CHAT_INPUT_CONTROLS_HEIGHT).coerceAtLeast(MIN_INPUT_HEIGHT)

    var height by mutableStateOf(defaultHeight)
        private set
    var isManuallyResized by mutableStateOf(false)
        private set

    /** Lines the text area shows before it scrolls. */
    val maxVisibleLines: Int
        get() = ((height - CHAT_INPUT_CONTROLS_HEIGHT - 1.dp - 32.dp) / lineHeight).toInt().coerceAtLeast(1)

    fun maxHeight(availableHeight: Dp): Dp = (availableHeight * 0.5f).coerceAtLeast(defaultHeight)

    /** Fits the container to [textHeight] unless the user resized it. */
    fun fitText(textHeight: Dp, maxHeight: Dp) {
        if (!isManuallyResized) {
            height = (textHeight + TEXT_AREA_VERTICAL_PADDING + CHAT_INPUT_CONTROLS_HEIGHT).coerceIn(defaultHeight, maxHeight)
        }
    }

    /** Dragging up (negative [dragAmount]) grows the container. */
    fun resizeBy(dragAmount: Dp, maxHeight: Dp) {
        height = (height - dragAmount).coerceIn(defaultHeight, maxHeight)
        isManuallyResized = true
    }

    fun reset() {
        height = defaultHeight
        isManuallyResized = false
    }
}

/**
 * Height of [text] laid out in [widthPx], measured with a [androidx.compose.ui.text.TextMeasurer] rather
 * than lineHeight × lineCount to avoid per-line rounding drift; [lineHeight] when empty or not laid out yet.
 */
@Composable
internal fun rememberMeasuredTextHeight(text: String, widthPx: Float, lineHeight: Dp): Dp {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val style = AppTextStyles.input
    return remember(text, widthPx, style) {
        // OutlinedTextField's horizontal content padding (M3 spec) isn't available to the text.
        val horizontalPaddingPx = with(density) { 32.dp.toPx() }
        val availableWidthPx = (widthPx - horizontalPaddingPx).coerceAtLeast(0f).toInt()
        if (text.isEmpty() || availableWidthPx <= 0) {
            lineHeight
        } else {
            val layout = textMeasurer.measure(AnnotatedString(text), style = style, constraints = Constraints(maxWidth = availableWidthPx), softWrap = true)
            with(density) { layout.size.height.toDp() }
        }
    }
}

/** Drag handle above the input container. */
@Composable
internal fun inputResizeHandle(onDrag: (Dp) -> Unit) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(with(density) { dragAmount.toDp() })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.width(40.dp).height(4.dp).background(AppColors.tertiaryIconColor(), RoundedCornerShape(2.dp)))
    }
}

/**
 * The message text area. Tab accepts the inline suggestion, Escape dismisses it, and the new-line and
 * send shortcuts come from [KeyMapManager]. [onSend] runs only when there's text and the AI isn't busy.
 */
@Composable
internal fun chatInputTextArea(
    inputState: TextFieldState,
    suggestion: InlineSuggestionState,
    placeholder: String,
    maxVisibleLines: Int,
    isBusy: Boolean,
    focusRequester: FocusRequester,
    interactionSource: MutableInteractionSource,
    onWidthChange: (Float) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // @Composable, so it can't be resolved inside the OutputTransformation (which runs outside composition).
    val ghostTextColor = AppColors.tertiaryIconColor()
    OutlinedTextField(
        state = inputState,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onGloballyPositioned { onWidthChange(it.size.width.toFloat()) }
            .onImeAwarePreviewKeyEvent(inputState.composition) { keyEvent ->
                val action = chatInputKeyAction(
                    isTab = keyEvent.key == Key.Tab,
                    isEscape = keyEvent.key == Key.Escape,
                    isKeyDown = keyEvent.type == KeyEventType.KeyDown,
                    hasSuggestion = suggestion.suggestion != null,
                    shortcut = KeyMapManager.handleKeyEvent(keyEvent),
                )
                applyKeyAction(action, inputState, suggestion) {
                    if (inputState.text.isNotBlank() && !isBusy) onSend()
                }
            },
        textStyle = AppTextStyles.input,
        placeholder = { Text(placeholder, style = AppTextStyles.input) },
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = maxVisibleLines),
        interactionSource = interactionSource,
        outputTransformation = remember(suggestion.suggestion, ghostTextColor) {
            suggestion.suggestion?.takeIf { it.isNotEmpty() }?.let { ghostSuggestion(it, ghostTextColor) }
        },
        // The outer container draws the border.
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Color.Transparent,
            unfocusedBorderColor = Color.Transparent,
            errorBorderColor = Color.Transparent,
            focusedLabelColor = MaterialTheme.colorScheme.onSurface,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            cursorColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}

/** Returns whether the key event was handled. */
private fun applyKeyAction(action: ChatInputKeyAction, inputState: TextFieldState, suggestion: InlineSuggestionState, onSend: () -> Unit): Boolean {
    when (action) {
        ChatInputKeyAction.ACCEPT_SUGGESTION -> {
            val text = suggestion.suggestion ?: return false
            inputState.edit {
                append(text)
                selection = TextRange(length)
            }
            suggestion.suggestion = null
        }

        // Consumed, so other Escape handlers don't also react.
        ChatInputKeyAction.DISMISS_SUGGESTION -> suggestion.suggestion = null

        ChatInputKeyAction.NEW_LINE -> {
            suggestion.suggestion = null
            inputState.edit {
                val cursorPosition = selection.start
                replace(cursorPosition, cursorPosition, "\n")
                selection = TextRange(cursorPosition + 1)
            }
        }

        ChatInputKeyAction.SEND -> onSend()

        ChatInputKeyAction.NONE -> return false
    }
    return true
}
