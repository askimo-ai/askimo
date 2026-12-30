/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.ui.common.components.actionInputField

/**
 * Plan-specific input field.
 *
 * Keeps the reusable send/input behavior, but also exposes the reasoning dropdown
 * when the active provider/model supports thinking.
 */
@Composable
fun planInputField(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    isLoading: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = 5,
    error: String? = null,
    sendContentDescription: String = "Send",
) {
    val tfv = TextFieldValue(text = value, selection = TextRange(value.length))
    planInputField(
        value = tfv,
        onValueChange = { onValueChange(it.text) },
        onSend = onSend,
        modifier = modifier,
        placeholder = placeholder,
        enabled = enabled,
        isLoading = isLoading,
        minLines = minLines,
        maxLines = maxLines,
        error = error,
        sendContentDescription = sendContentDescription,
    )
}

/**
 * Overload that works with [TextFieldValue] directly, giving the caller cursor control.
 */
@Composable
fun planInputField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    isLoading: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = 5,
    error: String? = null,
    sendContentDescription: String = "Send",
) {
    planInputFieldWithGateway(
        gateway = CorePlanReasoningGateway,
        value = value,
        onValueChange = onValueChange,
        onSend = onSend,
        modifier = modifier,
        placeholder = placeholder,
        enabled = enabled,
        isLoading = isLoading,
        minLines = minLines,
        maxLines = maxLines,
        error = error,
        sendContentDescription = sendContentDescription,
    )
}

@Composable
internal fun planInputFieldWithGateway(
    gateway: PlanReasoningGateway,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    isLoading: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = 5,
    error: String? = null,
    sendContentDescription: String = "Send",
) {
    val reasoning = rememberReasoningEffortState(gateway)

    actionInputField(
        value = value,
        onValueChange = onValueChange,
        onSend = onSend,
        modifier = modifier,
        placeholder = placeholder,
        enabled = enabled,
        isLoading = isLoading,
        minLines = minLines,
        maxLines = maxLines,
        error = error,
        sendContentDescription = sendContentDescription,
        inlineControls = { reasoningEffortControl(reasoning, enabled, isLoading) },
    )
}
