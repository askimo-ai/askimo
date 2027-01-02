/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.onboarding

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.i18n.provideLocalization
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Locale

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class OnboardingWizardDialogTest {
    private lateinit var savedThemeLocale: Locale
    private lateinit var savedLocalizationLocale: Locale
    private lateinit var savedDefaultLocale: Locale

    @BeforeEach
    fun setUp() {
        savedThemeLocale = ThemePreferences.locale.value
        savedLocalizationLocale = LocalizationManager.getCurrentLocale()
        savedDefaultLocale = Locale.getDefault()
        ThemePreferences.setLocale(Locale.ENGLISH)
    }

    @AfterEach
    fun tearDown() {
        ThemePreferences.setLocale(savedThemeLocale)
        LocalizationManager.setLocale(savedLocalizationLocale)
        Locale.setDefault(savedDefaultLocale)
    }

    @Test
    fun `profile path retains edits and consent across navigation and initializes sidebar once`() = runComposeUiTest {
        ApplicationPreferences.setShowPlansInSidebar(false)
        ApplicationPreferences.setShowSkillsInSidebar(false)
        ApplicationPreferences.setShowProjectsInSidebar(false)
        val personas = mutableListOf<Triple<Boolean, Boolean, Boolean>>()
        val completed = mutableListOf<List<Any>>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                onboardingWizardDialog(
                    initialName = "Initial name",
                    initialOccupation = "Initial occupation",
                    onPersonaSelected = { plans, skills, projects -> personas += Triple(plans, skills, projects) },
                    onComplete = { locale, analytics, name, occupation -> completed += listOf(locale, analytics, name, occupation) },
                )
            }
        }
        onNodeWithText(text("onboarding.step.indicator", 1, 3)).assertExists()
        onNodeWithText(text("onboarding.previous")).assertDoesNotExist()
        runOnIdle {
            assertEquals(listOf(Triple(true, true, true)), personas)
            assertTrue(ApplicationPreferences.getShowPlansInSidebar())
            assertTrue(ApplicationPreferences.getShowSkillsInSidebar())
            assertTrue(ApplicationPreferences.getShowProjectsInSidebar())
        }
        onNodeWithText(text("onboarding.next")).performClick()
        onNodeWithText(text("onboarding.step.indicator", 2, 3)).assertExists()
        onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Edited name")
        onAllNodes(hasSetTextAction()).onLast().performTextReplacement("Researcher")
        onNodeWithText(text("onboarding.next")).performClick()
        onNodeWithText(text("onboarding.step.indicator", 3, 3)).assertExists()
        onNode(isToggleable()).assertIsOn().performClick().assertIsOff()
        onNodeWithText(text("onboarding.previous")).performClick()
        onNodeWithText("Edited name").assertExists()
        onNodeWithText("Researcher").assertExists()
        onNodeWithText(text("onboarding.next")).performClick()
        onNode(isToggleable()).assertIsOff()
        onNodeWithText(text("onboarding.finish")).performClick()
        runOnIdle {
            assertEquals(listOf(listOf(Locale.ENGLISH, false, "Edited name", "Researcher")), completed)
            assertEquals(listOf(Triple(true, true, true)), personas)
        }
    }

    @Test
    fun `team path skips profile and returns initial identity with default consent`() = runComposeUiTest {
        val completed = mutableListOf<List<Any>>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                onboardingWizardDialog(
                    initialName = "Team member",
                    initialOccupation = "Developer",
                    showProfileStep = false,
                    onComplete = { locale, analytics, name, occupation -> completed += listOf(locale, analytics, name, occupation) },
                )
            }
        }
        onNodeWithText(text("onboarding.step.indicator", 1, 2)).assertExists()
        onNodeWithText(text("onboarding.next")).performClick()
        onNodeWithText(text("onboarding.step.indicator", 2, 2)).assertExists()
        onNodeWithText(text("onboarding.step.profile.title")).assertDoesNotExist()
        onNode(isToggleable()).assertIsOn()
        onNodeWithText(text("onboarding.finish")).performClick()
        runOnIdle { assertEquals(listOf(listOf(Locale.ENGLISH, true, "Team member", "Developer")), completed) }
    }

    @Test
    fun `language selection persists immediately and is returned on completion`() = runComposeUiTest {
        val locale = LocalizationManager.availableLocales.keys.first { it.language == "fr" }
        val displayName = LocalizationManager.availableLocales.getValue(locale)
        val completed = mutableListOf<Locale>()
        setContent {
            val currentLocale by ThemePreferences.locale.collectAsState()
            provideLocalization(currentLocale) {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    onboardingWizardDialog(showProfileStep = false, onComplete = { selected, _, _, _ -> completed += selected })
                }
            }
        }
        onNodeWithText(LocalizationManager.availableLocales.getValue(Locale.ENGLISH)).performClick()
        onNodeWithText(displayName).performClick()
        runOnIdle {
            assertEquals(locale, ThemePreferences.locale.value)
            assertEquals(locale, LocalizationManager.getCurrentLocale())
        }
        onNodeWithText(text("onboarding.next")).performClick()
        onNodeWithText(text("onboarding.finish")).performClick()
        runOnIdle { assertEquals(listOf(locale), completed) }
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
}
