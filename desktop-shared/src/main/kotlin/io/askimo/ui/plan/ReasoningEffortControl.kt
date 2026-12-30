/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.core.providers.ReasoningEffort
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip

internal fun reasoningLabelKey(effort: ReasoningEffort): String = when (effort) {
    ReasoningEffort.OFF -> "chat.reasoning.effort.off"
    ReasoningEffort.LOW -> "chat.reasoning.effort.low"
    ReasoningEffort.MEDIUM -> "chat.reasoning.effort.medium"
    ReasoningEffort.HIGH -> "chat.reasoning.effort.high"
}

internal fun reasoningDescriptionKey(effort: ReasoningEffort): String = "${reasoningLabelKey(effort)}.description"

/** The chip showing the current effort and the menu that changes it; nothing for a model without thinking support. */
@Composable
internal fun reasoningEffortControl(state: ReasoningEffortState, enabled: Boolean, isLoading: Boolean) {
    var isMenuVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (!state.isSupported) return

    Box {
        reasoningEffortChip(
            effort = state.effort,
            isClickable = enabled && !isLoading,
            onClick = { isMenuVisible = true },
        )
        reasoningEffortMenu(
            expanded = isMenuVisible,
            selected = state.effort,
            onDismiss = { isMenuVisible = false },
            onSelect = { effort ->
                state.select(effort, scope)
                isMenuVisible = false
            },
        )
    }
}

@Composable
private fun reasoningEffortChip(effort: ReasoningEffort, isClickable: Boolean, onClick: () -> Unit) {
    themedTooltip(text = stringResource("chat.reasoning.effort.tooltip")) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.secondaryContainer,
            tonalElevation = 2.dp,
            modifier = Modifier
                .clickable(
                    enabled = isClickable,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                )
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Row(
                modifier = Modifier.padding(
                    start = Spacing.small,
                    end = Spacing.small,
                    top = 3.dp,
                    bottom = 3.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("chat.reasoning.effort.label") + ":",
                    style = AppTextStyles.hint,
                    color = AppColors.secondaryIconColor(),
                )
                Text(
                    text = effort.value.replaceFirstChar { it.uppercase() },
                    style = AppTextStyles.hint,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun reasoningEffortMenu(
    expanded: Boolean,
    selected: ReasoningEffort,
    onDismiss: () -> Unit,
    onSelect: (ReasoningEffort) -> Unit,
) {
    dropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        ReasoningEffort.entries.forEach { effort ->
            themedTooltip(text = stringResource(reasoningDescriptionKey(effort))) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(reasoningLabelKey(effort)),
                            fontWeight = if (effort == selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = null,
                    onClick = { onSelect(effort) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    colors = AppColors.menuItemColors(),
                )
            }
        }
    }
}
