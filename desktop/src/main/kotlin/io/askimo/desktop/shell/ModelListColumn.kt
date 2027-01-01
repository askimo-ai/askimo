/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.askimo.core.providers.ModelDTO
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

@Composable
internal fun modelListColumn(
    state: ProviderModelPanelState,
    searchQuery: String,
    filteredModels: List<ModelDTO>,
    pendingDefaultModel: String,
    currentInstanceId: String,
    currentModel: String,
    totalModelCount: Int,
    isShowingSuggestions: Boolean,
    onShowAll: () -> Unit,
    onSearchChange: (String) -> Unit,
    onModelSelected: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        when {
            state.pendingInstanceId.isBlank() -> selectProviderHint()

            state.isLoadingPending -> loadingModels()

            totalModelCount == 0 -> noModels()

            else -> {
                modelSearchField(searchQuery, onSearchChange)
                modelResults(
                    filteredModels = filteredModels,
                    pendingDefaultModel = pendingDefaultModel,
                    searchQuery = searchQuery,
                    pendingInstanceId = state.pendingInstanceId,
                    isActiveInstance = state.pendingInstanceId == currentInstanceId,
                    currentModel = currentModel,
                    onModelSelected = onModelSelected,
                )
                if (isShowingSuggestions && searchQuery.isBlank()) {
                    showAllModelsRow(filteredModels.size, totalModelCount, onShowAll)
                }
            }
        }
    }
}

@Composable
private fun selectProviderHint() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            modifier = Modifier.padding(Spacing.large),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = AppColors.tertiaryIconColor(),
            )
            Text(
                text = stringResource("provider.model.panel.select.hint"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun loadingModels() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppComponents.loadingSpinner(size = 16.dp)
            Text(
                text = stringResource("settings.model.loading"),
                style = AppTextStyles.caption,
            )
        }
    }
}

@Composable
private fun noModels() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource("settings.model.none"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun modelSearchField(searchQuery: String, onSearchChange: (String) -> Unit) {
    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = {
            Text(
                text = stringResource("settings.model.search"),
                style = AppTextStyles.hint,
            )
        },
        leadingIcon = {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
        },
        textStyle = AppTextStyles.caption,
        colors = AppColors.outlinedTextFieldColors(),
    )
}

@Composable
private fun ColumnScope.modelResults(
    filteredModels: List<ModelDTO>,
    pendingDefaultModel: String,
    searchQuery: String,
    pendingInstanceId: String,
    isActiveInstance: Boolean,
    currentModel: String,
    onModelSelected: (String) -> Unit,
) {
    val modelListState = rememberLazyListState()
    val pinnedModel = remember(filteredModels, pendingDefaultModel, searchQuery) {
        pinnedDefaultModel(filteredModels, pendingDefaultModel, searchQuery)
    }
    val groups = remember(filteredModels, pinnedModel) { ModelListGroups(filteredModels, pinnedModel) }
    LaunchedEffect(pendingInstanceId, filteredModels) {
        groups.scrollTarget(isActiveInstance, currentModel)?.let { modelListState.scrollToItem(it) }
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (filteredModels.isEmpty()) {
            noMatchingModels()
        } else {
            LazyColumn(state = modelListState, modifier = Modifier.fillMaxWidth()) {
                modelItems(groups, currentModel.takeIf { isActiveInstance }, onModelSelected)
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(modelListState),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(end = Spacing.micro),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun noMatchingModels() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource("settings.model.no.match"),
            style = AppTextStyles.body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(Spacing.medium),
        )
    }
}

private fun LazyListScope.modelItems(
    groups: ModelListGroups,
    selectedModel: String?,
    onModelSelected: (String) -> Unit,
) {
    val pinned = groups.pinned
    if (pinned != null) {
        item(key = "pinned_${pinned.modelId}") {
            modelRow(pinned, selectedModel, onModelSelected, isPinned = true)
        }
    }

    groups.byProvider.forEach { (provider, providerModels) ->
        if (groups.hasHeaders) {
            item(key = "mhdr_${provider.name}") { modelProviderHeader(provider.name) }
        }
        items(providerModels, key = { it.modelId }) { model ->
            modelRow(model, selectedModel, onModelSelected)
        }
    }
}

@Composable
private fun modelRow(
    model: ModelDTO,
    selectedModel: String?,
    onModelSelected: (String) -> Unit,
    isPinned: Boolean = false,
) {
    AppComponents.themedDropdownMenuItem(
        text = {
            if (isPinned) pinnedModelLabel(model.displayName) else Text(model.displayName)
        },
        onClick = { onModelSelected(model.modelId) },
        isSelected = model.modelId == selectedModel,
    )
}

@Composable
private fun pinnedModelLabel(displayName: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(displayName, modifier = Modifier.weight(1f, fill = false))
        Box(
            modifier = Modifier
                .background(
                    AppColors.variantBadgeContainerColor(AppColors.BadgeTone.BUILT_IN),
                    RoundedCornerShape(4.dp),
                )
                .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
        ) {
            Text(
                text = stringResource("provider.model.default.badge"),
                style = AppTextStyles.hint,
                color = AppColors.variantBadgeContentColor(AppColors.BadgeTone.BUILT_IN),
            )
        }
    }
}

@Composable
private fun modelProviderHeader(providerName: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
    ) {
        Text(
            text = providerName,
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun showAllModelsRow(shownCount: Int, totalModelCount: Int, onShowAll: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource("settings.model.chat.filter.label", shownCount),
            style = AppTextStyles.hint,
            color = AppColors.secondaryIconColor(),
        )
        linkButton(onClick = onShowAll) {
            Text(
                text = stringResource("settings.model.chat.filter.show.all", totalModelCount),
                style = AppTextStyles.hint,
            )
        }
    }
}
