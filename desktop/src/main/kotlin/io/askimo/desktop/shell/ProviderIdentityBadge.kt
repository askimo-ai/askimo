/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderEntry
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.openaicompatible.OpenAiCompatibleSettings
import io.askimo.core.providers.openaicompatible.OpenAiCompatibleTemplate
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles

internal data class ProviderBadgeIdentity(
    val initials: String,
    val hue: AppColors.CategoricalHue?,
)

internal fun providerBadgeIdentity(provider: ModelProvider, templateName: String? = null): ProviderBadgeIdentity {
    if (provider == ModelProvider.OPENAI_COMPATIBLE && templateName != null) {
        val template = OpenAiCompatibleTemplate.entries.firstOrNull { it.name == templateName }
        if (template != null) {
            return ProviderBadgeIdentity(
                initials = template.initials,
                hue = AppColors.CategoricalHue.at(NATIVE_PROVIDER_COUNT + template.ordinal),
            )
        }
    }

    val hue = when (provider) {
        ModelProvider.OPENAI -> AppColors.CategoricalHue.BLUE
        ModelProvider.XAI -> AppColors.CategoricalHue.AMBER
        ModelProvider.GEMINI -> AppColors.CategoricalHue.GREEN
        ModelProvider.ANTHROPIC -> AppColors.CategoricalHue.VIOLET
        ModelProvider.OPENAI_COMPATIBLE -> AppColors.CategoricalHue.ROSE
        ModelProvider.ASKIMO_PRO -> AppColors.CategoricalHue.TEAL
        ModelProvider.UNKNOWN -> null
    }
    return ProviderBadgeIdentity(provider.initials, hue)
}

internal fun providerBadgeIdentity(entry: ProviderEntry): ProviderBadgeIdentity = when (entry) {
    is ProviderEntry.Native -> providerBadgeIdentity(entry.provider)

    is ProviderEntry.Template -> ProviderBadgeIdentity(
        initials = entry.template.initials,
        hue = AppColors.CategoricalHue.at(NATIVE_PROVIDER_COUNT + entry.template.ordinal),
    )

    is ProviderEntry.Custom -> ProviderBadgeIdentity("+", null)
}

internal fun providerBadgeIdentity(instance: ProviderInstance): ProviderBadgeIdentity {
    val templateName = (instance.settings as? OpenAiCompatibleSettings)?.templateName
    return providerBadgeIdentity(instance.providerType, templateName)
}

@Composable
internal fun providerIdentityBadge(identity: ProviderBadgeIdentity, size: Int = 26) {
    val categorical = identity.hue?.let { AppColors.categoricalColors(it) }
    val background = categorical?.fill ?: MaterialTheme.colorScheme.surfaceVariant
    val content = categorical?.onFill ?: MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier
            .size(size.dp)
            .background(background, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = identity.initials,
            style = AppTextStyles.hint,
            fontWeight = FontWeight.Bold,
            color = content,
            maxLines = 1,
        )
    }
}

private val NATIVE_PROVIDER_COUNT = ModelProvider.entries.count { it != ModelProvider.UNKNOWN }
