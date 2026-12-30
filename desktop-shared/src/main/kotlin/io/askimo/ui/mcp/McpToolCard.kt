/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.requiresApproval
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

private const val DISABLED_TOOL_ALPHA = 0.5f

/** One tool: its name, enable switch, description, category and strategy chips and approval choice. */
@Composable
internal fun mcpToolCard(
    tool: ToolConfig,
    onEnabledChange: (Boolean) -> Unit,
    onPolicyChange: (ToolApprovalPolicy) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (tool.isEnabled) 1f else DISABLED_TOOL_ALPHA),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            toolHeader(tool, onEnabledChange)
            tool.specification.description()?.let { description ->
                SelectionContainer {
                    Text(text = description, style = AppTextStyles.caption)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                toolCategoryChip(tool.category)
                toolStrategyChip(tool.strategy)
            }
            toolApprovalPolicyControl(tool = tool, onPolicyChanged = onPolicyChange)
        }
    }
}

@Composable
private fun toolHeader(tool: ToolConfig, onEnabledChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionContainer {
            Text(text = tool.specification.name(), style = AppTextStyles.sectionTitle)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(
                text = stringResource("mcp.tool.enabled.label"),
                style = AppTextStyles.caption,
                color = AppColors.secondaryContentColorFor(AppColors.Elevation.RAISED),
            )
            Switch(checked = tool.isEnabled, onCheckedChange = onEnabledChange)
        }
    }
}

@Composable
internal fun toolApprovalPolicyControl(
    tool: ToolConfig,
    onPolicyChanged: (ToolApprovalPolicy) -> Unit,
) {
    // Resolve DEFAULT's category-inheriting nuance away — the user only ever sees/chooses
    // between two concrete outcomes: "require approval" or "auto approve". Toggling always
    // persists an explicit policy (REQUIRE_APPROVAL / ALWAYS_AUTO), never DEFAULT, so the
    // choice sticks regardless of what the tool's category implies.
    val isApprovalRequired = tool.requiresApproval()

    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource("mcp.tool.approval.label"),
            style = AppTextStyles.caption,
            color = AppColors.secondaryContentColorFor(AppColors.Elevation.RAISED),
        )
        approvalPolicyButton(
            label = stringResource("mcp.tool.approval.require_approval"),
            tooltip = stringResource("mcp.tool.approval.require_approval.hint"),
            isSelected = isApprovalRequired,
            onClick = { if (!isApprovalRequired) onPolicyChanged(ToolApprovalPolicy.REQUIRE_APPROVAL) },
        )
        approvalPolicyButton(
            label = stringResource("mcp.tool.approval.always_auto"),
            tooltip = stringResource("mcp.tool.approval.always_auto.hint"),
            isSelected = !isApprovalRequired,
            onClick = { if (isApprovalRequired) onPolicyChanged(ToolApprovalPolicy.ALWAYS_AUTO) },
        )
    }
}

@Composable
@Suppress("ButtonLabelTypography") // Both halves of this compact policy toggle use chip labels.
private fun approvalPolicyButton(
    label: String,
    tooltip: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(modifier = Modifier.hoverable(interactionSource)) {
        if (isSelected) {
            primaryButton(onClick = onClick) { Text(label, style = AppTextStyles.chipLabel) }
        } else {
            secondaryButton(onClick = onClick) { Text(label, style = AppTextStyles.chipLabel) }
        }
        if (isHovered) {
            approvalTooltip(tooltip)
        }
    }
}

@Composable
private fun approvalTooltip(tooltip: String) {
    val density = LocalDensity.current
    AppComponents.anchoredPopup(
        positionProvider = remember(density) { BelowAnchorPositionProvider(density) },
        onDismissRequest = {},
        shape = MaterialTheme.shapes.small,
        properties = PopupProperties(focusable = false),
    ) {
        Text(
            text = tooltip,
            style = AppTextStyles.hint,
            modifier = Modifier
                .widthIn(max = 220.dp)
                .padding(Spacing.small),
        )
    }
}

/** Places a popup under its anchor, left-aligned with it. */
private class BelowAnchorPositionProvider(private val density: Density) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset(
        x = anchorBounds.left,
        y = anchorBounds.bottom + with(density) { 4.dp.roundToPx() },
    )
}

@Composable
internal fun toolCategoryChip(category: ToolCategory) {
    val label = stringResource("mcp.tool.category.${category.name}.desc")
    val chipColors = AppColors.categoricalColors(AppColors.CategoricalHue.at(category.ordinal))
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(chipColors.softContainer)
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
    ) {
        Text(
            text = label,
            style = AppTextStyles.hint,
            color = chipColors.onSoftContainer,
        )
    }
}

@Composable
internal fun toolStrategyChip(strategy: Int) {
    val label = stringResource(strategyLabelKey(strategy))
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
            .border(1.dp, AppColors.neutralChipBorderColor(), shape)
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
    ) {
        Text(
            text = label,
            style = AppTextStyles.hint,
            color = AppTextStyles.secondaryContent,
        )
    }
}
