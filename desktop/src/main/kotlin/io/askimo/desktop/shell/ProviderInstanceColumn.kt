/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.providers.HasApiKey
import io.askimo.core.providers.HasBaseUrl
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.ProviderRegistry
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip

@Composable
internal fun providerInstanceColumn(
    state: ProviderModelPanelState,
    currentInstanceId: String,
    onAddProvider: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(280.dp)
            .fillMaxHeight(),
    ) {
        providerColumnHeader(onAddProvider)
        HorizontalDivider()

        if (state.availableInstances.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource("provider.no.instances.hint"),
                    style = AppTextStyles.caption,
                    modifier = Modifier.padding(horizontal = Spacing.medium),
                )
            }
        } else {
            providerInstanceList(state, currentInstanceId)
        }

        HorizontalDivider()
        addProviderRow(onAddProvider)
    }
}

@Composable
private fun providerColumnHeader(onAddProvider: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(MODEL_PANEL_HEADER_HEIGHT)
            .padding(start = Spacing.medium, end = Spacing.extraSmall),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource("provider.manage.title"),
            style = AppTextStyles.fieldLabel,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(onClick = onAddProvider, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource("provider.add.new"),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColumnScope.providerInstanceList(state: ProviderModelPanelState, currentInstanceId: String) {
    // A selection can activate a provider while the menu stays open. Don't move its row mid-click.
    val initialActiveInstanceId = remember { currentInstanceId }
    val sortedInstances = remember(state.availableInstances) {
        state.availableInstances.sortedWith(
            compareByDescending<ProviderInstance> { it.id == initialActiveInstanceId }
                .thenBy { it.displayName.lowercase() },
        )
    }
    val instanceListState = rememberLazyListState()
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(state = instanceListState, modifier = Modifier.fillMaxSize()) {
            items(sortedInstances, key = { it.id }) { instance ->
                instanceRow(
                    instance = instance,
                    isActive = instance.id == currentInstanceId,
                    isPending = instance.id == state.pendingInstanceId,
                    onSelect = {
                        state.selectInstanceForPreview(instance.id)
                        if (instance.settings.defaultModel.isNotBlank()) {
                            state.commitSelection(instance.id, instance.settings.defaultModel)
                        }
                    },
                    onEditOpen = { state.openEditForm(instance.id) },
                    onDelete = { state.deleteInstance(instance.id) },
                )
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(instanceListState),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(end = Spacing.micro),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun addProviderRow(onAddProvider: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(MODEL_PANEL_HEADER_HEIGHT)
            .clickable(onClick = onAddProvider)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Add,
            contentDescription = stringResource("provider.add.new"),
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource("provider.add.new"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun instanceRow(
    instance: ProviderInstance,
    isActive: Boolean,
    isPending: Boolean,
    onSelect: () -> Unit,
    onEditOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val rowBg = when {
        isActive -> MaterialTheme.colorScheme.primaryContainer
        isPending -> MaterialTheme.colorScheme.secondaryContainer
        else -> Color.Transparent
    }

    // Content tints follow the row's own background so text/icons stay legible and
    // consistent whether the row is active (primaryContainer), previewed/pending
    // (secondaryContainer), or at rest (transparent, plain surface).
    val contentColor = when {
        isActive -> MaterialTheme.colorScheme.onPrimaryContainer
        isPending -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val secondaryContentColor = when {
        isActive -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
        isPending -> MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val providerDisplayName = ProviderRegistry.getProviderDisplayName(instance.providerType)
    val model = instance.settings.defaultModel.ifBlank { "—" }
    val baseUrl = (instance.settings as? HasBaseUrl)?.baseUrl
    val apiKey = (instance.settings as? HasApiKey)?.apiKey
    val isApiKeyConfigured = apiKey != null &&
        (apiKey == "***keychain***" || apiKey.startsWith("encrypted:") || apiKey.isNotBlank())

    // Plain multi-line string — themedTooltip is width-constrained and flicker-free inside
    // LazyColumn/popup.
    val tooltipText = buildString {
        append(instance.displayName)
        append("\nType: $providerDisplayName")
        append("\nModel: $model")
        if (baseUrl != null) append("\nBase URL: $baseUrl")
        if (apiKey != null) append("\nAPI Key: ${if (isApiKeyConfigured) "✓ Configured" else "Not set"}")
    }

    themedTooltip(
        text = tooltipText,
        placement = TooltipPlacement.LEFT,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg)
                .hoverable(interactionSource)
                .clickable { onSelect() }
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            providerIdentityBadge(providerBadgeIdentity(instance))

            Text(
                text = instance.displayName,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            when {
                isHovered -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        IconButton(onClick = onEditOpen, modifier = Modifier.size(24.dp)) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Edit",
                                tint = secondaryContentColor,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = AppColors.warningColor(),
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }

                isActive -> {
                    Icon(
                        Icons.Default.RadioButtonChecked,
                        contentDescription = "Active",
                        tint = contentColor,
                        modifier = Modifier.size(14.dp),
                    )
                }

                else -> Spacer(Modifier.size(24.dp))
            }
        }
    }
}
