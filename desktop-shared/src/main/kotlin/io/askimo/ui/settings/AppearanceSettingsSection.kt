/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.ViewComfy
import androidx.compose.material.icons.filled.ViewCompact
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.config.AppConfig
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.FontSize
import io.askimo.ui.common.theme.LayoutDensity
import io.askimo.ui.common.theme.LineSpacing
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.loadCodeFontFamily
import io.askimo.ui.common.theme.loadUiFontFamily
import io.askimo.ui.common.ui.asyncImage
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.service.AvatarService
import io.askimo.ui.service.BackgroundImageService
import io.askimo.ui.util.Platform
import kotlinx.coroutines.launch
import java.util.Locale

private val dropdownCompactMinWidth = 140.dp
private val dropdownCompactMaxWidth = 240.dp
private val dropdownRegularMinWidth = 180.dp
private val dropdownRegularMaxWidth = 320.dp

@Composable
fun appearanceSettingsSection() {
    val currentThemeMode by ThemePreferences.themeMode.collectAsState()
    val currentLayoutDensity by ThemePreferences.layoutDensity.collectAsState()
    val currentBackground by ThemePreferences.backgroundImage.collectAsState()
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
                    text = stringResource("settings.appearance"),
                    style = AppTextStyles.pageTitle,
                    modifier = Modifier.padding(bottom = Spacing.small),
                )

                // Language section
                Spacer(modifier = Modifier.height(Spacing.small))
                Text(
                    text = stringResource("settings.language"),
                    style = AppTextStyles.sectionTitle,
                )
                languageSelectionCard()

                // Font section
                Spacer(modifier = Modifier.height(Spacing.small))
                Text(
                    text = stringResource("settings.font"),
                    style = AppTextStyles.sectionTitle,
                )
                fontSettingsCard()

                // Theme Mode Section
                Spacer(modifier = Modifier.height(Spacing.small))
                Text(
                    text = stringResource("settings.theme"),
                    style = AppTextStyles.sectionTitle,
                )

                // Light Mode
                themeOption(
                    title = stringResource("theme.light"),
                    description = stringResource("theme.light.description"),
                    icon = { Icon(Icons.Default.LightMode, contentDescription = null) },
                    selected = currentThemeMode == ThemeMode.LIGHT,
                    onClick = { ThemePreferences.setThemeMode(ThemeMode.LIGHT) },
                )

                // Dark Mode
                themeOption(
                    title = stringResource("theme.dark"),
                    description = stringResource("theme.dark.description"),
                    icon = { Icon(Icons.Default.DarkMode, contentDescription = null) },
                    selected = currentThemeMode == ThemeMode.DARK,
                    onClick = { ThemePreferences.setThemeMode(ThemeMode.DARK) },
                )

                // System Mode
                themeOption(
                    title = stringResource("theme.system"),
                    description = stringResource("theme.system.description"),
                    icon = { Icon(Icons.Default.Contrast, contentDescription = null) },
                    selected = currentThemeMode == ThemeMode.SYSTEM,
                    onClick = { ThemePreferences.setThemeMode(ThemeMode.SYSTEM) },
                )

                // Accent Color Section
                Spacer(modifier = Modifier.height(Spacing.small))
                accentColorSection()

                // Layout Density Section
                Spacer(modifier = Modifier.height(Spacing.small))
                Text(
                    text = stringResource("settings.layout.density"),
                    style = AppTextStyles.sectionTitle,
                )
                Text(
                    text = stringResource("settings.layout.density.description"),
                    style = AppTextStyles.caption,
                )

                themeOption(
                    title = stringResource("layout.density.compact"),
                    description = stringResource("layout.density.compact.description"),
                    icon = { Icon(Icons.Default.ViewCompact, contentDescription = null) },
                    selected = currentLayoutDensity == LayoutDensity.COMPACT,
                    onClick = { ThemePreferences.setLayoutDensity(LayoutDensity.COMPACT) },
                )

                themeOption(
                    title = stringResource("layout.density.relaxed"),
                    description = stringResource("layout.density.relaxed.description"),
                    icon = { Icon(Icons.Default.ViewComfy, contentDescription = null) },
                    selected = currentLayoutDensity == LayoutDensity.RELAXED,
                    onClick = { ThemePreferences.setLayoutDensity(LayoutDensity.RELAXED) },
                )

                themeOption(
                    title = stringResource("layout.density.comfortable"),
                    description = stringResource("layout.density.comfortable.description"),
                    icon = { Icon(Icons.Default.ViewComfy, contentDescription = null) },
                    selected = currentLayoutDensity == LayoutDensity.COMFORTABLE,
                    onClick = { ThemePreferences.setLayoutDensity(LayoutDensity.COMFORTABLE) },
                )

                themeOption(
                    title = stringResource("layout.density.spacious"),
                    description = stringResource("layout.density.spacious.description"),
                    icon = { Icon(Icons.Default.ViewComfy, contentDescription = null) },
                    selected = currentLayoutDensity == LayoutDensity.SPACIOUS,
                    onClick = { ThemePreferences.setLayoutDensity(LayoutDensity.SPACIOUS) },
                )

                // Background Image Section
                Spacer(modifier = Modifier.height(Spacing.small))
                Text(
                    text = stringResource("settings.background.image"),
                    style = AppTextStyles.sectionTitle,
                )
                Text(
                    text = stringResource("settings.background.image.description"),
                    style = AppTextStyles.caption,
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                    verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                ) {
                    // "None" tile
                    backgroundImageOption(
                        backgroundImage = BackgroundImage.None,
                        selected = currentBackground is BackgroundImage.None,
                        onClick = {
                            BackgroundImageService.removeCustomBackground()
                            ThemePreferences.setBackgroundImage(BackgroundImage.None)
                        },
                    )
                    // Preset tiles — only those whose image file is actually bundled
                    BackgroundImage.availablePresets.forEach { preset ->
                        backgroundImageOption(
                            backgroundImage = preset,
                            selected = currentBackground == preset,
                            onClick = {
                                BackgroundImageService.removeCustomBackground()
                                ThemePreferences.setBackgroundImage(preset)
                            },
                        )
                    }
                    // Custom image tile — shows current custom selection or a "Browse…" placeholder
                    val customBg = currentBackground as? BackgroundImage.Custom
                    backgroundImageCustomOption(
                        current = customBg,
                        selected = customBg != null,
                        onFilePicked = { path ->
                            val storedPath = BackgroundImageService.saveCustomBackground(path) ?: path
                            ThemePreferences.setBackgroundImage(BackgroundImage.Custom(filePath = storedPath))
                        },
                        onRemove = {
                            BackgroundImageService.removeCustomBackground()
                            ThemePreferences.setBackgroundImage(BackgroundImage.None)
                        },
                    )
                }

                // AI Avatar Sectattion
                aiAvatarSettingsSection()

                // Display Scale Section — macOS manages its own HiDPI scaling; skip on Mac
                if (!Platform.isMac) {
                    Spacer(modifier = Modifier.height(Spacing.small))
                    uiScaleSection()
                }

                // Hardware Acceleration Section
                Spacer(modifier = Modifier.height(Spacing.small))
                hardwareAccelerationSection()
            }
        }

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
internal fun themeOption(
    title: String,
    description: String,
    icon: @Composable () -> Unit,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickableCard(onClick = onClick),
        colors = if (selected) {
            AppColors.cardColors(AppColors.Elevation.ACCENT)
        } else {
            AppColors.cardColors(AppColors.Elevation.RAISED)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.large),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                icon()
                Column {
                    Text(
                        text = title,
                        style = AppTextStyles.sectionTitle,
                        color = if (selected) {
                            AppColors.Selection.content()
                        } else {
                            AppTextStyles.secondaryContent
                        },
                    )
                    Text(
                        text = description,
                        style = AppTextStyles.body,
                        color = if (selected) {
                            AppColors.Selection.content()
                        } else {
                            AppTextStyles.secondaryContent
                        },
                    )
                }
            }
            if (selected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = "Selected",
                    tint = AppColors.Selection.content(),
                )
            }
        }
    }
}

@Composable
private fun aiAvatarSettingsSection() {
    val avatarService = remember { AvatarService() }
    var aiAvatarPath by remember { mutableStateOf(ThemePreferences.getAIAvatarPath()) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.large),
    ) {
        Spacer(modifier = Modifier.height(Spacing.small))

        Text(
            text = stringResource("settings.appearance.avatar.ai"),
            style = AppTextStyles.sectionTitle,
        )

        Text(
            text = stringResource("settings.appearance.avatar.ai.description"),
            style = AppTextStyles.bodySecondary,
        )

        // AI avatar only (user avatar is in User Profile now)
        avatarSetting(
            label = stringResource("settings.appearance.avatar.ai.label"),
            currentAvatar = aiAvatarPath,
            defaultIcon = { Icon(Icons.Default.SmartToy, contentDescription = null) },
            onSelectAvatar = { path ->
                val savedPath = avatarService.saveAIAvatar(path)
                if (savedPath != null) {
                    ThemePreferences.setAIAvatarPath(savedPath)
                    aiAvatarPath = savedPath
                }
            },
            onRemoveAvatar = {
                avatarService.removeAIAvatar()
                ThemePreferences.setAIAvatarPath(null)
                aiAvatarPath = null
            },
        )
    }
}

@Composable
private fun avatarSetting(
    label: String,
    currentAvatar: String?,
    defaultIcon: @Composable () -> Unit,
    onSelectAvatar: (String) -> Unit,
    onRemoveAvatar: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                // Avatar preview
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape,
                        )
                        .border(
                            width = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (currentAvatar != null) {
                        // Load and display avatar image
                        asyncImage(
                            imagePath = currentAvatar,
                            contentDescription = label,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                        )
                    } else {
                        // Default icon
                        defaultIcon()
                    }
                }

                Text(
                    text = label,
                    style = AppTextStyles.bodySecondary,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                primaryButton(
                    onClick = {
                        scope.launch {
                            val path = FileDialogUtils.pickImagePath("Select Avatar")
                            if (path != null) onSelectAvatar(path)
                        }
                    },
                ) {
                    Text(stringResource("settings.appearance.avatar.select"))
                }

                if (currentAvatar != null) {
                    dangerButton(
                        onClick = onRemoveAvatar,
                    ) {
                        Text(stringResource("action.remove"))
                    }
                }
            }
        }
    }
}

@Composable
private fun uiScaleSection() {
    data class ScaleOption(val label: String, val value: Float?)
    val systemDefaultLabel = stringResource("settings.ui.scale.option.system.default")

    // Linux (X11/XRender) only honours integer UI-scale values; fractional values are
    // silently rounded to 1 by Java2D, so we only expose options that actually work.
    val numericScaleOptions = if (Platform.isLinux) {
        listOf(
            ScaleOption("100%", 1.0f),
            ScaleOption("200%", 2.0f),
            ScaleOption("300%", 3.0f),
        )
    } else {
        listOf(
            ScaleOption("75%", 0.75f),
            ScaleOption("100%", 1.0f),
            ScaleOption("125%", 1.25f),
            ScaleOption("150%", 1.5f),
            ScaleOption("175%", 1.75f),
            ScaleOption("200%", 2.0f),
        )
    }
    val scaleOptions = listOf(ScaleOption(systemDefaultLabel, null)) + numericScaleOptions

    var currentScale by remember { mutableStateOf(AccountPreferences.device().getUiScale()) }
    var isDropdownExpanded by remember { mutableStateOf(false) }
    var isRestartNoticeVisible by remember { mutableStateOf(false) }

    val selectedOption =
        scaleOptions.firstOrNull { it.value == currentScale } ?: run {
            val scale = currentScale ?: 1.0f
            numericScaleOptions.minByOrNull { option -> kotlin.math.abs((option.value ?: 1.0f) - scale) }
        }

    Text(
        text = stringResource("settings.ui.scale.title"),
        style = AppTextStyles.sectionTitle,
    )

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("settings.ui.scale.description"),
                    style = AppTextStyles.caption,
                    modifier = Modifier.weight(1f).padding(end = Spacing.large),
                )

                Box(modifier = Modifier.widthIn(min = dropdownCompactMinWidth, max = dropdownCompactMaxWidth)) {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickableCard { isDropdownExpanded = true },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = selectedOption?.label ?: currentScale?.let { "${it * 100}%" } ?: systemDefaultLabel,
                                style = AppTextStyles.menuItem,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = Spacing.small),
                            )
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Change scale",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    AppComponents.dropdownMenu(
                        expanded = isDropdownExpanded,
                        onDismissRequest = { isDropdownExpanded = false },
                    ) {
                        scaleOptions.forEachIndexed { index, option ->
                            AppComponents.themedDropdownMenuItem(
                                text = { Text(text = option.label) },
                                onClick = {
                                    currentScale = option.value
                                    AccountPreferences.device().setUiScale(option.value)
                                    isDropdownExpanded = false
                                    isRestartNoticeVisible = true
                                },
                                isSelected = option == selectedOption,
                                showDivider = index < scaleOptions.lastIndex,
                            )
                        }
                    }
                }
            }

            if (isRestartNoticeVisible) {
                Text(
                    text = stringResource("settings.ui.scale.restart.notice"),
                    style = AppTextStyles.errorText,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = buildAnnotatedString {
                        withLink(
                            LinkAnnotation.Url(
                                url = "https://askimo.chat/docs/desktop/hidpi/",
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = MaterialTheme.colorScheme.primary,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                ),
                            ),
                        ) {
                            append(stringResource("settings.ui.scale.learn.more"))
                        }
                    },
                    style = AppTextStyles.caption,
                )
            }
        }
    }
}

@Composable
private fun hardwareAccelerationSection() {
    var isEnabled by remember { mutableStateOf(AccountPreferences.device().getHardwareAccelerationEnabled()) }
    var isRestartNoticeVisible by remember { mutableStateOf(false) }

    Text(
        text = stringResource("settings.hardware.acceleration.title"),
        style = AppTextStyles.sectionTitle,
    )

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (Platform.isWindows) {
                        stringResource("settings.hardware.acceleration.description.windows")
                    } else {
                        stringResource("settings.hardware.acceleration.description")
                    },
                    style = AppTextStyles.caption,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = isEnabled,
                    onCheckedChange = { checked ->
                        isEnabled = checked
                        AccountPreferences.device().setHardwareAccelerationEnabled(checked)
                        isRestartNoticeVisible = true
                    },
                )
            }

            if (isRestartNoticeVisible) {
                Text(
                    text = stringResource("settings.hardware.acceleration.restart.notice"),
                    style = AppTextStyles.errorText,
                )
            }
        }
    }
}

@Composable
private fun languageSelectionCard() {
    val currentLocale by ThemePreferences.locale.collectAsState()
    var isLanguageDropdownExpanded by remember { mutableStateOf(false) }
    val availableLanguages = remember { LocalizationManager.availableLocales }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("settings.app.language"),
                    style = AppTextStyles.body,
                    modifier = Modifier.weight(1f).padding(end = Spacing.large),
                )
                Box(modifier = Modifier.widthIn(min = dropdownRegularMinWidth, max = dropdownRegularMaxWidth)) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableCard { isLanguageDropdownExpanded = true },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = availableLanguages[currentLocale] ?: currentLocale.displayName,
                                style = AppTextStyles.menuItem,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = Spacing.small),
                            )
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Change language",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    AppComponents.dropdownMenu(
                        expanded = isLanguageDropdownExpanded,
                        onDismissRequest = { isLanguageDropdownExpanded = false },
                    ) {
                        val languages = availableLanguages.entries.toList()
                        languages.forEachIndexed { index, (locale, name) ->
                            AppComponents.themedDropdownMenuItem(
                                text = { Text(text = name) },
                                onClick = {
                                    ThemePreferences.setLocale(locale)
                                    isLanguageDropdownExpanded = false
                                },
                                isSelected = locale == currentLocale,
                                showDivider = index < languages.lastIndex,
                            )
                        }
                    }
                }
            }

            val crowdinUrl = "https://$DOMAIN/docs/contributing/contributing-localization/"
            val annotatedString = buildAnnotatedString {
                append(stringResource("settings.app.language.translation.help") + " ")
                withLink(
                    LinkAnnotation.Url(
                        url = crowdinUrl,
                        styles = TextLinkStyles(
                            style = SpanStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                textDecoration = TextDecoration.Underline,
                            ),
                        ),
                    ),
                ) {
                    append(stringResource("settings.app.language.translation.contribute"))
                }
            }
            Text(
                text = annotatedString,
                style = AppTextStyles.caption,
            )

            HorizontalDivider()

            preferredAIResponseLanguageField(availableLanguages)
        }
    }
}

@Composable
private fun preferredAIResponseLanguageField(availableLanguages: Map<Locale, String>) {
    var isAiLanguageDropdownExpanded by remember { mutableStateOf(false) }
    val currentAILocale = AppConfig.chat.defaultResponseAILocale

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = Spacing.large),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    text = stringResource("settings.ai.response.language"),
                    style = AppTextStyles.body,
                )
                themedTooltip(text = stringResource("settings.ai.response.language.tooltip")) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = "Information",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(24.dp),
                    )
                }
            }
            Box(modifier = Modifier.widthIn(min = dropdownRegularMinWidth, max = dropdownRegularMaxWidth)) {
                val aiLangDisplayText = if (currentAILocale == null) {
                    stringResource("settings.ai.response.language.auto")
                } else {
                    availableLanguages.entries.find { it.key.toString() == currentAILocale }?.value
                        ?: currentAILocale
                }
                themedTooltip(text = aiLangDisplayText) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableCard { isAiLanguageDropdownExpanded = true },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = aiLangDisplayText,
                                style = AppTextStyles.menuItem,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = Spacing.small),
                            )
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Change AI response language",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                AppComponents.dropdownMenu(
                    expanded = isAiLanguageDropdownExpanded,
                    onDismissRequest = { isAiLanguageDropdownExpanded = false },
                ) {
                    AppComponents.themedDropdownMenuItem(
                        text = { Text(stringResource("settings.ai.response.language.auto")) },
                        onClick = {
                            AppConfig.updateField("chat.defaultResponseAILocale", "")
                            isAiLanguageDropdownExpanded = false
                        },
                        isSelected = currentAILocale == null,
                        showDivider = true,
                    )
                    val langs = availableLanguages.entries.toList()
                    langs.forEachIndexed { index, (locale, name) ->
                        AppComponents.themedDropdownMenuItem(
                            text = { Text(name) },
                            onClick = {
                                AppConfig.updateField("chat.defaultResponseAILocale", locale.toString())
                                isAiLanguageDropdownExpanded = false
                            },
                            isSelected = locale.toString() == currentAILocale,
                            showDivider = index < langs.lastIndex,
                        )
                    }
                }
            }
        }
        Text(
            text = stringResource("settings.ai.response.language.description"),
            style = AppTextStyles.caption,
        )
    }
}

@Composable
private fun fontSettingsCard() {
    val currentFontSettings by ThemePreferences.fontSettings.collectAsState()
    val availableFonts = remember { ThemePreferences.getAvailableSystemFonts() }
    var isFontSizeDropdownExpanded by remember { mutableStateOf(false) }
    var isLineSpacingDropdownExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            fontFamilySelector(
                label = stringResource("settings.font.family.ui"),
                selectedFontFamily = currentFontSettings.uiFontFamily,
                availableFonts = availableFonts,
                previewResolver = ::loadUiFontFamily,
                onSelected = { ThemePreferences.setFontSettings(currentFontSettings.copy(uiFontFamily = it)) },
            )
            HorizontalDivider()
            fontFamilySelector(
                label = stringResource("settings.font.family.code"),
                selectedFontFamily = currentFontSettings.codeFontFamily,
                availableFonts = availableFonts,
                previewResolver = ::loadCodeFontFamily,
                onSelected = { ThemePreferences.setFontSettings(currentFontSettings.copy(codeFontFamily = it)) },
            )
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("settings.font.size"),
                    style = AppTextStyles.body,
                    modifier = Modifier.weight(1f).padding(end = Spacing.large),
                )
                Box(modifier = Modifier.widthIn(min = dropdownCompactMinWidth, max = dropdownCompactMaxWidth)) {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickableCard { isFontSizeDropdownExpanded = true },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                currentFontSettings.fontSize.displayName,
                                style = AppTextStyles.menuItem,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = Spacing.small),
                            )
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Change size",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    AppComponents.dropdownMenu(expanded = isFontSizeDropdownExpanded, onDismissRequest = { isFontSizeDropdownExpanded = false }) {
                        FontSize.entries.forEachIndexed { index, fontSize ->
                            AppComponents.themedDropdownMenuItem(
                                text = { Text(fontSize.displayName) },
                                onClick = {
                                    ThemePreferences.setFontSettings(currentFontSettings.copy(fontSize = fontSize))
                                    isFontSizeDropdownExpanded = false
                                },
                                isSelected = fontSize == currentFontSettings.fontSize,
                                showDivider = index < FontSize.entries.lastIndex,
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("settings.font.line.spacing"),
                    style = AppTextStyles.body,
                    modifier = Modifier.weight(1f).padding(end = Spacing.large),
                )
                Box(modifier = Modifier.widthIn(min = dropdownCompactMinWidth, max = dropdownCompactMaxWidth)) {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickableCard { isLineSpacingDropdownExpanded = true },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                currentFontSettings.lineSpacing.displayName,
                                style = AppTextStyles.menuItem,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = Spacing.small),
                            )
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Change line spacing",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    AppComponents.dropdownMenu(expanded = isLineSpacingDropdownExpanded, onDismissRequest = { isLineSpacingDropdownExpanded = false }) {
                        LineSpacing.entries.forEachIndexed { index, spacing ->
                            AppComponents.themedDropdownMenuItem(
                                text = { Text(spacing.displayName) },
                                onClick = {
                                    ThemePreferences.setFontSettings(currentFontSettings.copy(lineSpacing = spacing))
                                    isLineSpacingDropdownExpanded = false
                                },
                                isSelected = spacing == currentFontSettings.lineSpacing,
                                showDivider = index < LineSpacing.entries.lastIndex,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun fontFamilySelector(
    label: String,
    selectedFontFamily: String,
    availableFonts: List<String>,
    previewResolver: (String) -> FontFamily,
    onSelected: (String) -> Unit,
    labelColor: Color = AppTextStyles.primaryContent,
) {
    var isDropdownExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = AppTextStyles.body.copy(color = labelColor),
            modifier = Modifier.weight(1f).padding(end = Spacing.large),
        )
        Box(modifier = Modifier.widthIn(min = dropdownRegularMinWidth, max = dropdownRegularMaxWidth)) {
            Card(
                modifier = Modifier.fillMaxWidth().clickableCard { isDropdownExpanded = true },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        selectedFontFamily,
                        style = AppTextStyles.menuItem,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = Spacing.small),
                    )
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Change font",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            AppComponents.dropdownMenu(expanded = isDropdownExpanded, onDismissRequest = { isDropdownExpanded = false }) {
                availableFonts.forEachIndexed { index, fontFamily ->
                    AppComponents.themedDropdownMenuItem(
                        text = {
                            Text(
                                text = fontFamily,
                                style = AppTextStyles.menuItem.copy(fontFamily = previewResolver(fontFamily)),
                            )
                        },
                        onClick = {
                            onSelected(fontFamily)
                            isDropdownExpanded = false
                        },
                        isSelected = fontFamily == selectedFontFamily,
                        showDivider = index < availableFonts.lastIndex,
                    )
                }
            }
        }
    }
}
