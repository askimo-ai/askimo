/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.NumberFormatUtil
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

internal object AppSettingsFields {
    private const val SAVED_INDICATOR_VISIBLE_MS = 2000

    /** Shared trailing "✓ Saved" indicator shown briefly after a field persists a new value. */
    @Composable
    private fun savedIndicator(visible: Boolean) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            Icon(
                Icons.Default.Check,
                contentDescription = "Saved",
                tint = AppTextStyles.primaryContent,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    @Composable
    fun settingsIntField(
        label: String,
        hint: String,
        value: Int,
        onValueChange: (Int) -> Unit,
        minValue: Int,
        labelStyle: TextStyle,
        hintStyle: TextStyle,
        colors: TextFieldColors,
        maxValue: Int,
    ) {
        var lastValidValue by remember { mutableStateOf(value) }
        var textValue by remember { mutableStateOf(LocalizationManager.formatNumber(value)) }
        var isEditing by remember { mutableStateOf(false) }
        var isSavedIndicatorVisible by remember { mutableStateOf(false) }

        LaunchedEffect(value) {
            if (value != lastValidValue) {
                lastValidValue = value
                if (!isEditing) textValue = LocalizationManager.formatNumber(value)
            }
        }

        LaunchedEffect(isSavedIndicatorVisible) {
            if (isSavedIndicatorVisible) {
                delay(SAVED_INDICATOR_VISIBLE_MS.milliseconds)
                isSavedIndicatorVisible = false
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text = label, style = labelStyle)
            val parsedValue = textValue.toIntOrNull()
            OutlinedTextField(
                value = textValue,
                onValueChange = { textValue = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            isEditing = true
                            textValue = lastValidValue.toString()
                        } else {
                            isEditing = false
                            textValue.toIntOrNull()?.takeIf { it in minValue..maxValue }?.let { validInt ->
                                if (validInt != lastValidValue) {
                                    lastValidValue = validInt
                                    onValueChange(validInt)
                                    isSavedIndicatorVisible = true
                                }
                            }
                            // Reject non-numeric / below-minimum input by reverting instead of
                            // persisting an unintended value (see section doc above).
                            textValue = LocalizationManager.formatNumber(lastValidValue)
                        }
                    },
                textStyle = AppTextStyles.body,
                singleLine = true,
                isError = isEditing && (parsedValue == null || parsedValue !in minValue..maxValue),
                trailingIcon = { savedIndicator(isSavedIndicatorVisible) },
                colors = colors,
            )
            Text(text = hint, style = hintStyle)
        }
    }

    @Composable
    fun settingsLongField(
        label: String,
        hint: String,
        value: Long,
        onValueChange: (Long) -> Unit,
        minValue: Long?,
        labelStyle: TextStyle,
        hintStyle: TextStyle,
        colors: TextFieldColors,
    ) {
        var lastValidValue by remember { mutableStateOf(value) }
        var textValue by remember { mutableStateOf(LocalizationManager.formatNumber(value)) }
        var isEditing by remember { mutableStateOf(false) }
        var isSavedIndicatorVisible by remember { mutableStateOf(false) }

        LaunchedEffect(value) {
            if (value != lastValidValue) {
                lastValidValue = value
                if (!isEditing) textValue = LocalizationManager.formatNumber(value)
            }
        }

        LaunchedEffect(isSavedIndicatorVisible) {
            if (isSavedIndicatorVisible) {
                delay(SAVED_INDICATOR_VISIBLE_MS.milliseconds)
                isSavedIndicatorVisible = false
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text = label, style = labelStyle)
            val parsedValue = textValue.toLongOrNull()
            OutlinedTextField(
                value = textValue,
                onValueChange = { textValue = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            isEditing = true
                            textValue = lastValidValue.toString()
                        } else {
                            isEditing = false
                            textValue.toLongOrNull()?.takeIf { minValue == null || it >= minValue }?.let { validLong ->
                                if (validLong != lastValidValue) {
                                    lastValidValue = validLong
                                    onValueChange(validLong)
                                    isSavedIndicatorVisible = true
                                }
                            }
                            textValue = LocalizationManager.formatNumber(lastValidValue)
                        }
                    },
                textStyle = AppTextStyles.body,
                singleLine = true,
                isError = isEditing && (parsedValue == null || (minValue != null && parsedValue < minValue)),
                trailingIcon = { savedIndicator(isSavedIndicatorVisible) },
                colors = colors,
            )
            Text(text = hint, style = hintStyle)
        }
    }

    @Composable
    fun settingsDoubleField(
        label: String,
        hint: String,
        value: Double,
        onValueChange: (Double) -> Unit,
        labelStyle: TextStyle,
        hintStyle: TextStyle,
        colors: TextFieldColors,
    ) {
        var lastValidValue by remember { mutableStateOf(value) }
        var textValue by remember { mutableStateOf(NumberFormatUtil.formatDecimal(value)) }
        var isEditing by remember { mutableStateOf(false) }
        var isSavedIndicatorVisible by remember { mutableStateOf(false) }

        LaunchedEffect(value) {
            if (value != lastValidValue) {
                lastValidValue = value
                if (!isEditing) textValue = NumberFormatUtil.formatDecimal(value)
            }
        }

        LaunchedEffect(isSavedIndicatorVisible) {
            if (isSavedIndicatorVisible) {
                delay(SAVED_INDICATOR_VISIBLE_MS.milliseconds)
                isSavedIndicatorVisible = false
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text = label, style = labelStyle)
            OutlinedTextField(
                value = textValue,
                onValueChange = { textValue = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            isEditing = true
                            textValue = lastValidValue.toString()
                        } else {
                            isEditing = false
                            textValue.toDoubleOrNull()?.let { validDouble ->
                                if (validDouble != lastValidValue) {
                                    lastValidValue = validDouble
                                    onValueChange(validDouble)
                                    isSavedIndicatorVisible = true
                                }
                            }
                            textValue = NumberFormatUtil.formatDecimal(lastValidValue)
                        }
                    },
                textStyle = AppTextStyles.body,
                singleLine = true,
                isError = isEditing && textValue.toDoubleOrNull() == null,
                trailingIcon = { savedIndicator(isSavedIndicatorVisible) },
                colors = colors,
            )
            Text(text = hint, style = hintStyle)
        }
    }

    @Composable
    fun settingsStringSetField(
        label: String,
        hint: String,
        value: Set<String>,
        onValueChange: (Set<String>) -> Unit,
        labelStyle: TextStyle,
        hintStyle: TextStyle,
        colors: TextFieldColors,
    ) {
        var textValue by remember(value) { mutableStateOf(value.joinToString(", ")) }
        var isSavedIndicatorVisible by remember { mutableStateOf(false) }

        LaunchedEffect(isSavedIndicatorVisible) {
            if (isSavedIndicatorVisible) {
                delay(SAVED_INDICATOR_VISIBLE_MS.milliseconds)
                isSavedIndicatorVisible = false
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text = label, style = labelStyle)
            OutlinedTextField(
                value = textValue,
                onValueChange = { textValue = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        if (!focusState.isFocused) {
                            val parsed = textValue
                                .split(",")
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .toSet()
                            if (parsed != value) {
                                onValueChange(parsed)
                                isSavedIndicatorVisible = true
                            }
                        }
                    },
                textStyle = AppTextStyles.body,
                minLines = 2,
                maxLines = 5,
                trailingIcon = { savedIndicator(isSavedIndicatorVisible) },
                colors = colors,
            )
            Text(text = hint, style = hintStyle)
        }
    }

    @Composable
    fun settingsBooleanField(
        label: String,
        hint: String,
        value: Boolean,
        onValueChange: (Boolean) -> Unit,
        labelStyle: TextStyle,
        hintStyle: TextStyle,
    ) {
        var isDisplayedChecked by remember(value) { mutableStateOf(value) }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = Spacing.large),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                Text(text = label, style = labelStyle)
                Text(text = hint, style = hintStyle)
            }
            Switch(
                checked = isDisplayedChecked,
                onCheckedChange = { checked ->
                    isDisplayedChecked = checked
                    onValueChange(checked)
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
        }
    }

    @Composable
    fun <T : Any> settingsDropdownField(
        label: String,
        hint: String,
        value: T,
        options: List<T>,
        onValueChange: (T) -> Unit,
        displayName: @Composable (T) -> String,
        labelStyle: TextStyle,
        hintStyle: TextStyle,
    ) {
        var isDropdownExpanded by remember { mutableStateOf(false) }

        var displayedValue by remember(value) { mutableStateOf(value) }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text = label, style = labelStyle)
            Box(modifier = Modifier.widthIn(min = 160.dp, max = 240.dp)) {
                AppComponents.clickableCard(
                    onClick = { isDropdownExpanded = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = displayName(displayedValue),
                            style = AppTextStyles.menuItem,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = Spacing.small),
                        )
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Change $label",
                            tint = AppTextStyles.primaryContent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                AppComponents.dropdownMenu(
                    expanded = isDropdownExpanded,
                    onDismissRequest = { isDropdownExpanded = false },
                ) {
                    options.forEachIndexed { index, option ->
                        AppComponents.themedDropdownMenuItem(
                            text = { Text(text = displayName(option)) },
                            onClick = {
                                displayedValue = option
                                onValueChange(option)
                                isDropdownExpanded = false
                            },
                            isSelected = option == displayedValue,
                            showDivider = index < options.lastIndex,
                        )
                    }
                }
            }
            Text(text = hint, style = hintStyle)
        }
    }
}
