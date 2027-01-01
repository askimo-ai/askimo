/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.askimo.core.providers.filterChatModels
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal val MODEL_PANEL_WIDTH = 800.dp

// Both panel headers (left: "Manage providers" + add button, right: provider name + model
// count) must render at the same height so their HorizontalDividers line up. The left
// header's height is driven by its 28.dp IconButton plus Spacing.extraSmall padding on
// each side; the right header has no such fixed-size child, so without an explicit height
// it measures shorter. Pin both headers to this shared height instead of relying on content.
internal val MODEL_PANEL_HEADER_HEIGHT = 36.dp

@Composable
internal fun providerModelPanel(
    expanded: Boolean,
    state: ProviderModelPanelState,
    currentInstanceId: String,
    currentModel: String,
    menuOffset: DpOffset,
    onDismiss: () -> Unit,
    onAddProvider: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }

    // Search resets on mode changes; "Show all" lasts until the previewed instance changes.
    LaunchedEffect(state.pendingInstanceId, state.rightColumnMode) { searchQuery = "" }

    val pendingModels = state.pendingModels
    val suggestedModels = remember(pendingModels) { filterChatModels(pendingModels) }
    var isShowingAllModels by remember(state.pendingInstanceId) { mutableStateOf(false) }
    val isShowingSuggestions = !isShowingAllModels && suggestedModels.size < pendingModels.size
    val displayModels = if (isShowingSuggestions) suggestedModels else pendingModels

    val filteredModels = remember(displayModels, searchQuery) {
        filterModelsByQuery(displayModels, searchQuery)
    }

    val pendingDefaultModel = remember(state.pendingInstanceId, state.availableInstances) {
        state.availableInstances.firstOrNull { it.id == state.pendingInstanceId }
            ?.run { settings.defaultModel }.orEmpty()
    }

    dropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = menuOffset,
    ) {
        Row(
            modifier = Modifier
                .width(MODEL_PANEL_WIDTH)
                .height(420.dp),
        ) {
            providerInstanceColumn(state, currentInstanceId, onAddProvider)

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                when (val mode = state.rightColumnMode) {
                    is RightColumnMode.EditInstance -> instanceEditForm(state, mode.instanceId)

                    RightColumnMode.Models -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            modelPanelHeader(state, pendingModels.size)
                            Box(modifier = Modifier.weight(1f)) {
                                modelListColumn(
                                    state = state,
                                    searchQuery = searchQuery,
                                    filteredModels = filteredModels,
                                    pendingDefaultModel = pendingDefaultModel,
                                    currentInstanceId = currentInstanceId,
                                    currentModel = currentModel,
                                    totalModelCount = pendingModels.size,
                                    isShowingSuggestions = isShowingSuggestions,
                                    onShowAll = { isShowingAllModels = true },
                                    onSearchChange = { searchQuery = it },
                                    onModelSelected = { modelId ->
                                        state.commitSelection(state.pendingInstanceId, modelId)
                                        onDismiss()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun modelPanelHeader(state: ProviderModelPanelState, modelCount: Int) {
    val pendingInstance = remember(state.pendingInstanceId) {
        state.availableInstances.firstOrNull { it.id == state.pendingInstanceId }
    } ?: return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(MODEL_PANEL_HEADER_HEIGHT)
            .padding(start = Spacing.small, end = Spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        providerIdentityBadge(providerBadgeIdentity(pendingInstance), size = 22)
        Text(
            text = pendingInstance.displayName,
            style = AppTextStyles.body,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (modelCount > 0 && !state.isLoadingPending) {
            Text(
                text = stringResource("provider.model.panel.model.count", modelCount),
                style = AppTextStyles.hint,
                color = AppColors.secondaryIconColor(),
            )
        }
    }
    HorizontalDivider()
}
