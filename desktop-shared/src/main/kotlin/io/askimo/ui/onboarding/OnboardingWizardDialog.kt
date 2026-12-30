/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.onboarding

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.appPopupTheme
import io.askimo.ui.common.ui.clickableCard
import java.util.Locale

/** Steps that can appear in the onboarding wizard, in display order. */
private enum class OnboardingStep { LANGUAGE, PROFILE, ANALYTICS }

/**
 * Onboarding wizard shown on first launch.
 *
 * Steps (Profile is omitted entirely when [showProfileStep] is false):
 *  — Language selection  (required — no skip)
 *  — Profile (name + occupation, skippable) — hidden when identity already comes
 *    from a linked account (e.g. Team edition), since re-asking is redundant.
 *  — Analytics consent   (required — user must choose Yes or No; final step)
 *
 * Feature-area visibility (plans/skills/projects) defaults to "everything" shown;
 * users can customize what's visible later via the app menu.
 *
 * @param initialName        Pre-filled name (from existing profile, if any).
 * @param initialOccupation  Pre-filled occupation.
 * @param showProfileStep    Whether to show the name/occupation step. Set to false when the
 *                           user's identity already comes from a linked account (e.g. Team
 *                           edition), so onboarding doesn't ask for information already known.
 * @param onPersonaSelected  Called once with the sidebar visibility of plans, skills and projects (all shown by default).
 * @param onComplete         Called with (locale, analyticsAccepted, name, occupation) when the wizard finishes.
 */
@Composable
fun onboardingWizardDialog(
    initialName: String = "",
    initialOccupation: String = "",
    showProfileStep: Boolean = true,
    onPersonaSelected: ((showPlans: Boolean, showSkills: Boolean, showProjects: Boolean) -> Unit)? = null,
    onComplete: (locale: Locale, analyticsAccepted: Boolean, name: String, occupation: String) -> Unit,
) {
    val steps = remember(showProfileStep) {
        buildList {
            add(OnboardingStep.LANGUAGE)
            if (showProfileStep) add(OnboardingStep.PROFILE)
            add(OnboardingStep.ANALYTICS)
        }
    }
    val totalSteps = steps.size
    var currentStep by remember { mutableStateOf(0) }
    var selectedLocale by remember { mutableStateOf(Locale.ENGLISH) }
    var isAnalyticsAccepted by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf(initialName) }
    var occupation by remember { mutableStateOf(initialOccupation) }

    // Default all feature areas to visible; users can toggle individual areas later via the app menu.
    LaunchedEffect(Unit) {
        ApplicationPreferences.setShowPlansInSidebar(true)
        ApplicationPreferences.setShowSkillsInSidebar(true)
        ApplicationPreferences.setShowProjectsInSidebar(true)
        onPersonaSelected?.invoke(true, true, true)
    }

    // Reset scroll on each step change
    val scrollState = rememberScrollState()
    LaunchedEffect(currentStep) { scrollState.animateScrollTo(0) }

    // Analytics step (final step) uses the shared nav bar like all other steps

    freezeTerminalWhileShown()
    Dialog(
        onDismissRequest = { /* prevent accidental dismissal */ },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        appPopupTheme {
            val dialogShape = MaterialTheme.shapes.large
            val border = AppColors.popupBorderStroke()
            Surface(
                modifier = Modifier
                    .width(760.dp)
                    .height(820.dp)
                    .border(border.width, border.brush, dialogShape),
                shape = dialogShape,
                color = AppColors.popupContainerColor(),
                tonalElevation = AppColors.popupSurfaceTonalElevation,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // ── Header ────────────────────────────────────────────────────
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource("onboarding.title"),
                            style = AppTextStyles.dialogTitle,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(Spacing.extraSmall))
                        Text(
                            text = stringResource("onboarding.step.indicator", currentStep + 1, totalSteps),
                            style = AppTextStyles.bodySecondary,
                        )
                    }

                    Spacer(modifier = Modifier.height(Spacing.large))

                    // ── Step content ─────────────────────────────────────────────
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState),
                        ) {
                            when (steps[currentStep]) {
                                OnboardingStep.LANGUAGE -> onboardingStepLanguage(
                                    selectedLocale = selectedLocale,
                                    onLocaleChange = { selectedLocale = it },
                                )

                                OnboardingStep.PROFILE -> onboardingStepProfile(
                                    name = name,
                                    occupation = occupation,
                                    onNameChange = { name = it },
                                    onOccupationChange = { occupation = it },
                                )

                                OnboardingStep.ANALYTICS -> onboardingStepAnalytics(
                                    analyticsAccepted = isAnalyticsAccepted,
                                    onAnalyticsAcceptedChange = { isAnalyticsAccepted = it },
                                )
                            }
                        }

                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(scrollState),
                            modifier = Modifier.align(Alignment.CenterEnd),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }

                    Spacer(modifier = Modifier.height(Spacing.large))

                    // ── Progress dots ─────────────────────────────────────────────
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(totalSteps) { index ->
                            Card(
                                modifier = Modifier
                                    .width(if (index == currentStep) 32.dp else 8.dp)
                                    .height(8.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (index == currentStep) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        AppColors.statusAccentColor(AppColors.StatusTone.NEUTRAL)
                                    },
                                ),
                            ) {}
                            if (index < totalSteps - 1) {
                                Spacer(modifier = Modifier.width(Spacing.small))
                            }
                        }
                    }

                    // ── Navigation ────────────────────────────────────────────────
                    Spacer(modifier = Modifier.height(Spacing.large))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Step 0 (language) has no back — it is required
                        if (currentStep == 0) {
                            Spacer(modifier = Modifier.width(Spacing.micro))
                        } else {
                            secondaryButton(onClick = { currentStep-- }) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
                                Text(stringResource("onboarding.previous"))
                            }
                        }

                        if (currentStep < totalSteps - 1) {
                            primaryButton(onClick = { currentStep++ }) {
                                Text(stringResource("onboarding.next"))
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            }
                        } else {
                            primaryButton(onClick = { onComplete(selectedLocale, isAnalyticsAccepted, name, occupation) }) {
                                Text(stringResource("onboarding.finish"))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Step 0: Language
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun onboardingStepLanguage(
    selectedLocale: Locale,
    onLocaleChange: (Locale) -> Unit,
) {
    val availableLanguages = remember { LocalizationManager.availableLocales }
    var isDropdownExpanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(
            text = stringResource("onboarding.step.language.title"),
            style = AppTextStyles.sectionTitle,
        )

        Text(
            text = stringResource("onboarding.step.language.description"),
            style = AppTextStyles.bodySecondary,
        )

        Spacer(modifier = Modifier.height(Spacing.small))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = AppColors.cardColors(AppColors.Elevation.ACCENT),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.large),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    text = stringResource("onboarding.step.language.label"),
                    style = AppTextStyles.fieldLabel,
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableCard { isDropdownExpanded = true },
                        colors = AppColors.cardColors(AppColors.Elevation.EMPHASIS),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Spacing.medium),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = availableLanguages[selectedLocale] ?: selectedLocale.displayName,
                                style = AppTextStyles.menuItem,
                            )
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = null,
                                tint = AppColors.secondaryIconColor(),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    AppComponents.dropdownMenu(
                        expanded = isDropdownExpanded,
                        onDismissRequest = { isDropdownExpanded = false },
                    ) {
                        availableLanguages.forEach { (locale, displayName) ->
                            AppComponents.themedDropdownMenuItem(
                                text = {
                                    Text(
                                        text = displayName,
                                    )
                                },
                                onClick = {
                                    onLocaleChange(locale)
                                    ThemePreferences.setLocale(locale)
                                    isDropdownExpanded = false
                                },
                                isSelected = locale == selectedLocale,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Step 1: Profile
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun onboardingStepProfile(
    name: String,
    occupation: String,
    onNameChange: (String) -> Unit,
    onOccupationChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(
            text = stringResource("onboarding.step.profile.title"),
            style = AppTextStyles.sectionTitle,
        )

        Text(
            text = stringResource("onboarding.step.profile.description"),
            style = AppTextStyles.bodySecondary,
        )

        Spacer(modifier = Modifier.height(Spacing.small))

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(
                text = stringResource("onboarding.step.profile.name.label"),
                style = AppTextStyles.fieldLabel,
            )
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        stringResource("onboarding.step.profile.name.placeholder"),
                        color = AppColors.tertiaryIconColor(),
                    )
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(
                text = stringResource("onboarding.step.profile.occupation.label"),
                style = AppTextStyles.fieldLabel,
            )
            OutlinedTextField(
                value = occupation,
                onValueChange = onOccupationChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        stringResource("onboarding.step.profile.occupation.placeholder"),
                        color = AppColors.tertiaryIconColor(),
                    )
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Step 2: Analytics (final step)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun onboardingStepAnalytics(
    analyticsAccepted: Boolean,
    onAnalyticsAcceptedChange: (Boolean) -> Unit,
) {
    val uriHandler = LocalUriHandler.current

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        // ── Header ────────────────────────────────────────────────────────────
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Default.BarChart,
                contentDescription = null,
                tint = AppTextStyles.primaryContent,
                modifier = Modifier.size(28.dp).padding(top = Spacing.micro),
            )
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(
                    text = stringResource("onboarding.step.analytics.title"),
                    style = AppTextStyles.sectionTitle,
                )
                Text(
                    text = stringResource("onboarding.step.analytics.tagline"),
                    style = AppTextStyles.caption,
                )
            }
        }

        Text(
            text = stringResource("onboarding.step.analytics.description"),
            style = AppTextStyles.bodySecondary,
        )

        // ── Privacy breakdown — two visually distinct sections ────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = AppColors.surfaceColor(AppColors.Elevation.RAISED),
            ),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(Spacing.large)) {
                // ✅ Collected section
                Text(
                    text = stringResource("onboarding.step.analytics.section.collected"),
                    style = AppTextStyles.hint,
                )
                Spacer(modifier = Modifier.height(Spacing.extraSmall))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    analyticsPrivacyRow(
                        text = stringResource("onboarding.step.analytics.collected.yes.features"),
                        positive = true,
                    )
                    analyticsPrivacyRow(
                        text = stringResource("onboarding.step.analytics.collected.yes.version"),
                        positive = true,
                    )
                }

                Spacer(modifier = Modifier.height(Spacing.medium))

                // ❌ Never collected section
                Text(
                    text = stringResource("onboarding.step.analytics.section.never"),
                    style = AppTextStyles.hint,
                )
                Spacer(modifier = Modifier.height(Spacing.extraSmall))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    analyticsPrivacyRow(
                        text = stringResource("onboarding.step.analytics.collected.no.conversations"),
                        positive = false,
                    )
                    analyticsPrivacyRow(
                        text = stringResource("onboarding.step.analytics.collected.no.personal"),
                        positive = false,
                    )
                }
            }
        }

        // ── Toggle card ───────────────────────────────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = AppColors.cardColors(
                if (analyticsAccepted) AppColors.Elevation.SELECTED else AppColors.Elevation.RAISED,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.large, vertical = Spacing.medium),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = Spacing.large),
                    verticalArrangement = Arrangement.spacedBy(Spacing.micro),
                ) {
                    Text(
                        text = if (analyticsAccepted) {
                            stringResource("onboarding.step.analytics.toggle.on")
                        } else {
                            stringResource("onboarding.step.analytics.toggle.off")
                        },
                        style = AppTextStyles.body,
                    )
                    Text(
                        text = stringResource("onboarding.step.analytics.toggle.subtitle"),
                        style = AppTextStyles.caption,
                    )
                }
                Switch(
                    checked = analyticsAccepted,
                    onCheckedChange = onAnalyticsAcceptedChange,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }

        // ── Learn more link ───────────────────────────────────────────────────
        TextButton(
            onClick = { uriHandler.openUri("https://$DOMAIN/security/") },
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        ) {
            Text(
                text = stringResource("onboarding.step.analytics.learn_more"),
                style = AppTextStyles.caption,
            )
        }
    }
}

/**
 * Single privacy row with a coloured leading indicator dot.
 * [positive] = true → green-tinted text (collected); false → muted (never collected).
 */
@Composable
private fun analyticsPrivacyRow(text: String, positive: Boolean) {
    Text(
        text = text,
        style = AppTextStyles.caption,
        color = if (positive) AppTextStyles.primaryContent else AppTextStyles.secondaryContent,
    )
}
