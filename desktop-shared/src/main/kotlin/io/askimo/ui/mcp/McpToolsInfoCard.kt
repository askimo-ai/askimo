/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.SecretDetector
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val SECRET_MASK = "••••••••"

/** The server id and the parameter values of [instance]; secret values stay masked until revealed. */
@Composable
internal fun mcpInstanceInfoCard(
    instance: McpInstance,
    serverDefinition: McpServerDefinition?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.ACCENT),
    ) {
        val contentColor = AppColors.contentColorFor(AppColors.Elevation.ACCENT)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Text(
                text = stringResource("mcp.tools.dialog.instance.info"),
                style = AppTextStyles.itemTitle,
                color = contentColor,
            )
            HorizontalDivider(color = contentColor.copy(alpha = 0.3f))
            serverIdRow(instance.serverId)
            if (instance.parameterValues.isNotEmpty()) {
                parameterList(instance.parameterValues, serverDefinition)
            }
        }
    }
}

@Composable
private fun serverIdRow(serverId: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource("mcp.instance.field.serverId"),
            style = AppTextStyles.caption,
            color = AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT),
        )
        SelectionContainer {
            Text(
                text = serverId,
                style = AppTextStyles.caption,
                color = AppColors.contentColorFor(AppColors.Elevation.ACCENT),
            )
        }
    }
}

@Composable
private fun parameterList(
    parameters: Map<String, String>,
    serverDefinition: McpServerDefinition?,
) {
    Text(
        text = stringResource("mcp.tools.dialog.parameters"),
        style = AppTextStyles.caption,
        color = AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT),
        modifier = Modifier.padding(top = Spacing.extraSmall),
    )
    parameters.forEach { (key, value) ->
        parameterRow(
            key = key,
            value = value,
            isSecret = SecretDetector.isSecret(key, serverDefinition),
        )
    }
}

@Composable
private fun parameterRow(key: String, value: String, isSecret: Boolean) {
    var isRevealed by remember(key) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionContainer {
            Text(
                text = key,
                style = AppTextStyles.caption,
                color = AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT),
            )
        }
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            parameterValue(value = value, isSecret = isSecret, isRevealed = isRevealed)
            if (isSecret) {
                revealToggle(isRevealed = isRevealed, onToggle = { isRevealed = !isRevealed })
            }
        }
    }
}

@Composable
private fun RowScope.parameterValue(value: String, isSecret: Boolean, isRevealed: Boolean) {
    val contentColor = AppColors.contentColorFor(AppColors.Elevation.ACCENT)
    if (isSecret && isRevealed) {
        SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = value,
                style = AppTextStyles.caption,
                color = contentColor,
                modifier = Modifier.padding(start = Spacing.small),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Text(
            text = if (isSecret) SECRET_MASK else value,
            style = AppTextStyles.caption,
            color = contentColor,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(start = Spacing.small),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun revealToggle(isRevealed: Boolean, onToggle: () -> Unit) {
    IconButton(
        onClick = onToggle,
        modifier = Modifier
            .size(28.dp)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = if (isRevealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
            contentDescription = stringResource(
                if (isRevealed) "mcp.instance.password.hide" else "mcp.instance.password.show",
            ),
            modifier = Modifier.size(14.dp),
            tint = AppColors.secondaryContentColorFor(AppColors.Elevation.ACCENT),
        )
    }
}
