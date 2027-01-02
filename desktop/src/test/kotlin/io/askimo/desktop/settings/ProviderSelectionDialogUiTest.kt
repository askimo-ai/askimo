/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.context.ExecutionMode
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ChatModelFactory
import io.askimo.core.providers.ModelCategory
import io.askimo.core.providers.ModelDTO
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.ProviderInstanceService
import io.askimo.core.providers.ProviderRegistry
import io.askimo.core.providers.openai.OpenAiSettings
import io.askimo.core.providers.openaicompatible.OpenAiCompatibleTemplate
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ProviderSelectionDialogUiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val originalFactory = requireNotNull(ProviderRegistry.getFactory(ModelProvider.OPENAI))
    private val factory = mock<ChatModelFactory<OpenAiSettings>>()
    private lateinit var context: AppContext
    private lateinit var wizard: ProviderWizardViewModel
    private var closed = false

    @BeforeEach
    fun setUp() {
        whenever(factory.defaultSettings()).thenReturn(OpenAiSettings())
        whenever(factory.availableModels(any())).thenReturn(
            listOf(
                ModelDTO(ModelProvider.OPENAI, "alpha-mini", "Alpha", ModelCategory.CHAT),
                ModelDTO(ModelProvider.OPENAI, "beta-mini", "Beta", ModelCategory.CHAT),
                ModelDTO(ModelProvider.OPENAI, "image-model", "Image model", ModelCategory.IMAGE),
            ),
        )
        ProviderRegistry.register(ModelProvider.OPENAI, factory)
        AppContext.reset()
        context = AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams())
        wizard = ProviderWizardViewModel(scope, ProviderInstanceService(context)) { closed = true }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        AppContext.reset()
        ProviderRegistry.register(ModelProvider.OPENAI, originalFactory)
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
    private fun ComposeUiTest.exists(value: String) = onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.show() {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                providerWizardDialog(wizard)
            }
        }
    }

    @Test
    fun `provider search keeps custom entry and selected preview across empty results`() = runComposeUiTest {
        wizard.initAddMode()
        show()
        onNodeWithText(text("provider.type.picker.select.hint")).assertExists()
        onNodeWithText(text("provider.connect.button")).assertIsNotEnabled()

        val search = onNodeWithText(text("provider.search.placeholder"))
        search.performTextInput("groq")
        onNodeWithText("Groq").performClick()
        onNodeWithText(text(OpenAiCompatibleTemplate.GROQ.taglineKey)).assertExists()
        onNodeWithText(text(OpenAiCompatibleTemplate.GROQ.helpTextKey)).assertExists()
        onNodeWithText(text("provider.template.get.apikey")).assertExists()
        onNodeWithText(text("provider.connect.button")).assertIsEnabled()

        onNodeWithText("groq").performTextClearance()
        onNodeWithText(text("provider.search.placeholder")).performTextInput("no-matching-provider")
        onNodeWithText(text("provider.search.no_results")).assertExists()
        onNodeWithText(text(OpenAiCompatibleTemplate.GROQ.taglineKey)).assertExists()
        onNodeWithText(text("provider.other.title")).performClick()
        onNodeWithText(text("provider.other.description")).assertExists()
        onNodeWithText(text("provider.connect.button")).performClick()
        assertEquals(WizardStep.CONFIG, wizard.wizardStep)
        onNodeWithText(text("action.back")).performClick()
        assertEquals(WizardStep.TYPE_PICKER, wizard.wizardStep)
        onNodeWithText(text("provider.search.no_results")).assertDoesNotExist()
        onNodeWithText(text("provider.other.description")).assertExists()
    }

    @Test
    fun `native provider flow filters models and resets search after navigating back`() = runComposeUiTest {
        wizard.initAddMode()
        show()
        onNodeWithText(text("provider.search.placeholder")).performTextInput("openai")
        onNodeWithText("OpenAI").performClick()
        onNodeWithText(text("provider.picker.description.openai")).assertExists()
        onNodeWithText(text("provider.template.get.apikey")).assertExists()
        onNodeWithText(text("provider.connect.button")).performClick()
        onNodeWithText(text("action.next")).assertIsNotEnabled()
        onNodeWithText(text("provider.apikey.enter")).performTextInput("unit-test-key")
        waitUntil(timeoutMillis = 10_000) { wizard.isConnectionTestSuccess && wizard.availableModels.size == 3 }
        onNodeWithText(text("action.next")).performClick()
        onNodeWithText(text("settings.save")).assertIsNotEnabled()
        onNodeWithText("Alpha").assertExists()
        onNodeWithText("Image model").assertDoesNotExist()
        onNodeWithText(text("settings.model.search")).performTextInput("beta-mini")
        onNodeWithText("Beta").assertExists()
        onNodeWithText("Alpha").assertDoesNotExist()
        onNodeWithText("Beta").performClick()
        onNodeWithText(text("settings.model.selected")).assertExists()
        onNodeWithText(text("settings.save")).assertIsEnabled()
        onNodeWithText(text("action.back")).performClick()
        assertEquals(WizardStep.CONFIG, wizard.wizardStep)
        onNodeWithText(text("action.next")).performClick()
        onNodeWithText("Alpha").assertExists()
        onNodeWithText("Image model").assertDoesNotExist()
        onNodeWithText("Show all 3 models").performClick()
        onNodeWithText("Image model").assertExists()
        onNodeWithText(text("action.back")).performClick()
        onNodeWithText(text("action.next")).performClick()
        onNodeWithText("Image model").assertDoesNotExist()
        onNodeWithText("Show all 3 models").assertExists()
        onNodeWithText(text("settings.cancel")).performClick()
        assertTrue(closed)
    }

    @Test
    fun `edit mode shows save and back closes wizard`() = runComposeUiTest {
        val instance = ProviderInstance("edit", "Edited provider", ModelProvider.OPENAI, OpenAiSettings())
        wizard.initEditMode(instance)
        show()
        onNodeWithText(text("provider.edit.title", instance.displayName)).assertExists()
        onNodeWithText(text("settings.save")).assertIsEnabled()
        onNodeWithText(text("action.next")).assertDoesNotExist()
        onNodeWithText(text("action.back")).performClick()
        assertTrue(closed)
    }
}
