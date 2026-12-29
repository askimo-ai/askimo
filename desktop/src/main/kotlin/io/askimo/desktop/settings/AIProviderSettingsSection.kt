/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ChatModelFactory
import io.askimo.core.providers.ModelDTO
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.ProviderRegistry
import io.askimo.core.providers.ProviderSettings
import io.askimo.core.providers.SettingField
import io.askimo.core.providers.SpecialModelType
import io.askimo.core.providers.filterModelsForType
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun aiProviderSettingsSection(viewModel: AIProviderViewModel) {
    val scrollState = rememberScrollState()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.extraLarge, top = Spacing.extraLarge, bottom = Spacing.extraLarge, end = Spacing.scrollbarGutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                Text(
                    text = stringResource("settings.ai.provider"),
                    style = AppTextStyles.pageTitle,
                    modifier = Modifier.padding(bottom = Spacing.small),
                )

                // Active provider card — Edit current instance or Add a new one
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = AppColors.cardColors(AppColors.Elevation.RAISED),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Spacing.large),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        // Summary of active configuration
                        Column(
                            modifier = Modifier.weight(1f).padding(end = Spacing.medium),
                            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                        ) {
                            Text(
                                text = viewModel.instanceDisplayName.ifBlank {
                                    viewModel.provider?.name ?: stringResource("provider.not.set")
                                },
                                style = AppTextStyles.sectionTitle,
                            )
                            if (viewModel.model.isNotBlank()) {
                                Text(
                                    text = viewModel.model,
                                    style = AppTextStyles.body,
                                )
                            }
                            viewModel.settingsDescription.forEach { line ->
                                Text(
                                    text = line,
                                    style = AppTextStyles.caption,
                                )
                            }
                        }

                        // Actions
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            val active = viewModel.activeInstance
                            if (active != null) {
                                primaryButton(onClick = { viewModel.openEditProviderWizard(active) }) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(Spacing.extraSmall))
                                    Text(stringResource("settings.change.button"))
                                }
                            }
                            primaryButton(onClick = { viewModel.openAddProviderWizard() }) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(Spacing.extraSmall))
                                Text(stringResource("provider.add.new"))
                            }
                        }
                    }
                }

                // Model Config Card — only shown when a provider instance is active
                viewModel.activeInstanceState?.let { instance ->
                    providerModelConfigCard(instance, viewModel)
                }
            } // end inner content Column
        } // end scrollable outer Column

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun providerModelConfigCard(instance: ProviderInstance, viewModel: AIProviderViewModel) {
    val provider = instance.providerType
    val isLocalProvider = false
    val isEmbeddingSupported = provider in setOf(
        ModelProvider.OPENAI,
        ModelProvider.GEMINI,
        ModelProvider.OPENAI_COMPATIBLE,
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("settings.provider.model.config.title"),
                    style = AppTextStyles.sectionTitle,
                    modifier = Modifier.weight(1f),
                )
                linkButton(
                    onClick = {
                        try {
                            if (Desktop.isDesktopSupported()) {
                                Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/desktop/ai-model-configuration/"))
                            }
                        } catch (_: Exception) {}
                    },
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource("settings.provider.model.config.guide"),
                        style = AppTextStyles.caption,
                        modifier = Modifier.padding(start = Spacing.extraSmall),
                    )
                }
            }

            Text(
                text = stringResource("settings.provider.model.config.description"),
                style = AppTextStyles.caption,
            )

            // Utility model
            var isUtilityModelDialogVisible by remember { mutableStateOf(false) }
            providerModelSelectorField(
                label = stringResource("settings.utility.models.title"),
                hint = if (isLocalProvider) {
                    stringResource("settings.utility.models.local.note", provider.name)
                } else {
                    stringResource("settings.provider.model.utility.hint")
                },
                value = instance.settings.utilityModel,
                placeholder = if (isLocalProvider) {
                    stringResource("settings.utility.models.uses.selected")
                } else {
                    stringResource("settings.model.placeholder.enter", "utility")
                },
                onClick = { isUtilityModelDialogVisible = true },
            )

            if (isUtilityModelDialogVisible) {
                providerModelTypePickerDialog(
                    instance = instance,
                    modelType = SpecialModelType.UTILITY,
                    currentValue = instance.settings.utilityModel,
                    onDismiss = { isUtilityModelDialogVisible = false },
                    onSelect = { model ->
                        viewModel.updateInstanceModelOverride(instance.id, SettingField.UTILITY_MODEL, model)
                        isUtilityModelDialogVisible = false
                    },
                )
            }

            HorizontalDivider()

            // Vision model
            var isVisionModelDialogVisible by remember { mutableStateOf(false) }
            providerModelSelectorField(
                label = stringResource("settings.vision.models.title"),
                hint = stringResource("settings.provider.model.vision.hint"),
                value = instance.settings.visionModel,
                placeholder = stringResource("settings.model.placeholder.enter", "vision"),
                onClick = { isVisionModelDialogVisible = true },
            )

            if (isVisionModelDialogVisible) {
                providerModelTypePickerDialog(
                    instance = instance,
                    modelType = SpecialModelType.VISION,
                    currentValue = instance.settings.visionModel,
                    onDismiss = { isVisionModelDialogVisible = false },
                    onSelect = { model ->
                        viewModel.updateInstanceModelOverride(instance.id, SettingField.VISION_MODEL, model)
                        isVisionModelDialogVisible = false
                    },
                )
            }

            HorizontalDivider()

            // Image model
            var isImageModelDialogVisible by remember { mutableStateOf(false) }
            providerModelSelectorField(
                label = stringResource("settings.image.models.title"),
                hint = stringResource("settings.provider.model.image.hint"),
                value = instance.settings.imageModel,
                placeholder = stringResource("settings.model.placeholder.enter", "image"),
                onClick = { isImageModelDialogVisible = true },
            )

            if (isImageModelDialogVisible) {
                providerModelTypePickerDialog(
                    instance = instance,
                    modelType = SpecialModelType.IMAGE,
                    currentValue = instance.settings.imageModel,
                    onDismiss = { isImageModelDialogVisible = false },
                    onSelect = { model ->
                        viewModel.updateInstanceModelOverride(instance.id, SettingField.IMAGE_MODEL, model)
                        isImageModelDialogVisible = false
                    },
                )
            }

            // Provider-specific configurable fields (e.g. maxTokens for Anthropic)
            val configurableFields = instance.settings.getConfigurableFields { key -> LocalizationManager.getString(key) }
            if (configurableFields.isNotEmpty()) {
                HorizontalDivider()

                configurableFields.forEach { field ->
                    providerConfigurableField(
                        field = field,
                        onValueChange = { newValue ->
                            viewModel.updateInstanceModelOverride(instance.id, field.name, newValue)
                        },
                    )
                }
            }

            // Embedding model — only for supported providers
            if (isEmbeddingSupported) {
                HorizontalDivider()

                var isEmbeddingModelDialogVisible by remember { mutableStateOf(false) }
                providerModelSelectorField(
                    label = stringResource("settings.rag.embedding.models"),
                    hint = stringResource("settings.provider.model.embedding.hint"),
                    value = instance.settings.embeddingModel,
                    placeholder = stringResource("settings.model.placeholder.enter", "embedding"),
                    onClick = { isEmbeddingModelDialogVisible = true },
                )

                if (isEmbeddingModelDialogVisible) {
                    providerModelTypePickerDialog(
                        instance = instance,
                        modelType = SpecialModelType.EMBEDDING,
                        currentValue = instance.settings.embeddingModel,
                        onDismiss = { isEmbeddingModelDialogVisible = false },
                        onSelect = { model ->
                            viewModel.updateInstanceModelOverride(instance.id, SettingField.EMBEDDING_MODEL, model)
                            isEmbeddingModelDialogVisible = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun providerModelSelectorField(
    label: String,
    hint: String,
    value: String,
    placeholder: String,
    onClick: () -> Unit,
    labelColor: Color = AppTextStyles.primaryContent,
    hintColor: Color = AppTextStyles.secondaryContent,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(
                text = label,
                style = AppTextStyles.body.copy(color = labelColor),
            )
            Text(
                text = hint,
                style = AppTextStyles.caption.copy(color = hintColor),
            )
        }

        val displayText = value.ifBlank { placeholder }
        themedTooltip(text = value.ifBlank { "" }) {
            Card(
                modifier = Modifier
                    .widthIn(min = 160.dp, max = 300.dp)
                    .clickableCard { onClick() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.medium),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayText,
                        style = AppTextStyles.menuItem,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = Spacing.small),
                    )
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource("settings.model.change.button"),
                        tint = AppTextStyles.primaryContent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun providerModelTypePickerDialog(
    instance: ProviderInstance,
    modelType: SpecialModelType,
    currentValue: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val provider = instance.providerType
    var selectedModel by remember(currentValue) { mutableStateOf(currentValue.takeIf { it.isNotBlank() }) }
    var searchQuery by remember { mutableStateOf("") }
    var availableModels by remember { mutableStateOf<List<ModelDTO>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorHelp by remember { mutableStateOf<String?>(null) }
    var isShowingAll by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isLoading = true
        errorMessage = null
        errorHelp = null
        withContext(Dispatchers.IO) {
            try {
                val factory = ProviderRegistry.getFactory(provider)
                if (factory == null) {
                    errorMessage = "No model factory found for ${provider.name}"
                    isLoading = false
                } else {
                    // Use this specific instance's settings (not the first instance of the type).
                    val settings = instance.settings

                    @Suppress("UNCHECKED_CAST")
                    val typedFactory = factory as ChatModelFactory<ProviderSettings>
                    val models = if (modelType == SpecialModelType.EMBEDDING) {
                        typedFactory.availableEmbeddingModels(settings)
                    } else {
                        typedFactory.availableModels(settings)
                    }
                    if (models.isEmpty()) {
                        errorMessage = "No models available for ${provider.name.lowercase()}"
                        errorHelp = factory.getNoModelsHelpText()
                    } else {
                        availableModels = models
                    }
                }
            } catch (e: Exception) {
                errorMessage = "Failed to load models: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                isLoading = false
            }
        }
    }

    val suggestedModels = remember(availableModels, modelType) { filterModelsForType(availableModels, modelType) }
    val isFiltered = suggestedModels.size < availableModels.size
    val displayModels = if (isShowingAll || !isFiltered) availableModels else suggestedModels

    val filteredModels = remember(displayModels, searchQuery) {
        if (searchQuery.isBlank()) {
            displayModels
        } else {
            displayModels.filter { model ->
                model.displayName.contains(searchQuery, ignoreCase = true) ||
                    model.modelId.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    val areModelsReady = !isLoading && errorMessage == null && availableModels.isNotEmpty()

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        title = {
            Text(
                text = stringResource("settings.model.select.title") + " (${modelType.label})",
            )
        },
        stickyHeader = if (areModelsReady) {
            {
                if (currentValue.isNotBlank()) {
                    Card(modifier = Modifier.fillMaxWidth(), colors = AppColors.cardColors(AppColors.Elevation.ACCENT)) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(Spacing.large),
                            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                        ) {
                            Text(text = stringResource("settings.model.current"), style = AppTextStyles.fieldLabel, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(text = currentValue, style = AppTextStyles.sectionTitle, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }

                if (selectedModel != null && selectedModel != currentValue) {
                    Card(modifier = Modifier.fillMaxWidth(), colors = AppColors.cardColors(AppColors.Elevation.ACCENT)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(Spacing.large), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = stringResource("settings.model.new"), style = AppTextStyles.fieldLabel, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                Text(text = selectedModel.orEmpty(), style = AppTextStyles.body, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource("settings.model.search.placeholder")) },
                    label = { Text(stringResource("settings.model.search")) },
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )

                if (searchQuery.isNotBlank() && filteredModels.isNotEmpty()) {
                    Text(
                        text = stringResource("settings.model.filtered", filteredModels.size, displayModels.size),
                        style = AppTextStyles.caption,
                    )
                }
            }
        } else {
            null
        },
        actions = {
            // "Use default" is only relevant when an override is already set
            if (currentValue.isNotBlank()) {
                secondaryButton(onClick = { onSelect("") }) {
                    Text(stringResource("settings.model.use.default"))
                }
                Spacer(modifier = Modifier.weight(1f))
            }
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
            Spacer(modifier = Modifier.width(Spacing.small))
            primaryButton(
                onClick = { selectedModel?.let { onSelect(it) } },
                enabled = selectedModel != null && !isLoading,
            ) {
                Text(stringResource("action.save"))
            }
        },
    ) {
        when {
            isLoading -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    AppComponents.loadingSpinner()
                    Text(text = stringResource("settings.model.loading"), modifier = Modifier.padding(start = Spacing.large))
                }
            }

            errorMessage != null -> {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(text = errorMessage.orEmpty(), color = MaterialTheme.colorScheme.error, style = AppTextStyles.body)
                    errorHelp?.let { helpText ->
                        Card(colors = AppColors.cardColors(AppColors.Elevation.RAISED)) {
                            Text(text = helpText, style = AppTextStyles.caption, modifier = Modifier.padding(Spacing.medium))
                        }
                    }
                }
            }

            availableModels.isEmpty() -> {
                Text(text = stringResource("settings.model.none"), style = AppTextStyles.bodySecondary)
            }

            else -> {
                Text(text = stringResource("settings.model.change.description"), style = AppTextStyles.body)

                if (filteredModels.isEmpty()) {
                    Text(text = stringResource("settings.model.no.match"), style = AppTextStyles.caption, modifier = Modifier.padding(Spacing.large))
                } else {
                    groupedModelListAsCards(models = filteredModels, selectedModelId = selectedModel, onModelClick = { selectedModel = it }, showHeaders = true)
                }

                if (isFiltered && !isShowingAll && searchQuery.isBlank()) {
                    linkButton(onClick = { isShowingAll = true }, modifier = Modifier.padding(top = Spacing.small)) {
                        Text(text = "Show all ${availableModels.size} models", style = AppTextStyles.caption)
                    }
                }
            }
        }
    }
}

/**
 * Renders a single provider-specific configurable field (NumberField or TextField).
 * Called generically for every entry in [ProviderSettings.getConfigurableFields] —
 * no per-provider branching needed in the UI.
 */
@Composable
private fun providerConfigurableField(
    field: SettingField,
    onValueChange: (String) -> Unit,
    labelColor: Color = AppTextStyles.primaryContent,
    descriptionColor: Color = AppTextStyles.secondaryContent,
) {
    var isSavedIndicatorVisible by remember { mutableStateOf(false) }

    LaunchedEffect(isSavedIndicatorVisible) {
        if (isSavedIndicatorVisible) {
            delay(2000.milliseconds)
            isSavedIndicatorVisible = false
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(
                text = field.label,
                style = AppTextStyles.body.copy(color = labelColor),
            )
            Text(
                text = field.description,
                style = AppTextStyles.caption.copy(color = descriptionColor),
            )
        }

        when (field) {
            is SettingField.NumberField -> {
                var text by remember(field.value) { mutableStateOf(field.value.toString()) }
                OutlinedTextField(
                    value = text,
                    onValueChange = { newVal ->
                        text = newVal
                        newVal.toIntOrNull()?.let { parsedValue ->
                            onValueChange(parsedValue.toString())
                            isSavedIndicatorVisible = true
                        }
                    },
                    modifier = Modifier.widthIn(min = 100.dp, max = 160.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    trailingIcon = {
                        AnimatedVisibility(visible = isSavedIndicatorVisible, enter = fadeIn(), exit = fadeOut()) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Saved",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    colors = AppColors.outlinedTextFieldColors(),
                )
            }

            is SettingField.TextField -> {
                var text by remember(field.value) { mutableStateOf(field.value) }
                OutlinedTextField(
                    value = text,
                    onValueChange = { newVal ->
                        text = newVal
                        onValueChange(newVal)
                        isSavedIndicatorVisible = true
                    },
                    modifier = Modifier.widthIn(min = 100.dp, max = 200.dp),
                    singleLine = true,
                    trailingIcon = {
                        AnimatedVisibility(visible = isSavedIndicatorVisible, enter = fadeIn(), exit = fadeOut()) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Saved",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    colors = AppColors.outlinedTextFieldColors(),
                )
            }

            is SettingField.EnumField -> Unit
        }
    }
}
