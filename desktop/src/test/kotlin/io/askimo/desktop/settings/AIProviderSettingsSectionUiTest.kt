/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AIProviderSettingsSectionUiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val originalFactory = requireNotNull(ProviderRegistry.getFactory(ModelProvider.OPENAI))
    private val factory = mock<ChatModelFactory<OpenAiSettings>>()
    private val settings = OpenAiSettings(utilityModel = "old-utility", embeddingModel = "old-embedding")
    private lateinit var context: AppContext
    private lateinit var viewModel: AIProviderViewModel

    @BeforeEach
    fun setUp() {
        whenever(factory.supportsEmbedding()).thenReturn(true)
        whenever(factory.availableModels(any())).thenReturn(
            listOf(
                ModelDTO(ModelProvider.OPENAI, "alpha-mini", "Alpha", ModelCategory.CHAT),
                ModelDTO(ModelProvider.OPENAI, "beta-mini", "Beta", ModelCategory.CHAT),
                ModelDTO(ModelProvider.OPENAI, "image-model", "Image model", ModelCategory.IMAGE),
            ),
        )
        whenever(factory.availableEmbeddingModels(any())).thenReturn(emptyList())
        whenever(factory.getNoModelsHelpText()).thenReturn("Set up embedding access")
        ProviderRegistry.register(ModelProvider.OPENAI, factory)
        val instance = ProviderInstance("test", "Test provider", ModelProvider.OPENAI, settings)
        AppContext.reset()
        context = AppContext.initialize(
            ExecutionMode.STATELESS_MODE,
            AppContextParams(currentInstanceId = instance.id, providerInstances = mutableListOf(instance)),
        )
        viewModel = AIProviderViewModel(scope, context, ProviderInstanceService(context))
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
                aiProviderSettingsSection(viewModel)
            }
        }
    }

    @Test
    fun `utility picker searches suggested models shows all and saves or resets the override`() = runComposeUiTest {
        show()
        onNodeWithText("old-utility").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("Alpha") && exists("Beta") }
        onNodeWithText("Image model").assertDoesNotExist()
        onNodeWithText(text("settings.model.search")).performTextInput("alpha-mini")
        onNodeWithText("Alpha").assertExists()
        onNodeWithText("Beta").assertDoesNotExist()
        onNodeWithText(text("settings.model.search")).performTextClearance()
        onNodeWithText("Show all 3 models").performScrollTo().performClick()
        onNodeWithText("Image model").performScrollTo().performClick()
        onNodeWithText(text("action.save")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.activeInstanceState?.settings?.utilityModel == "image-model" }
        assertEquals("image-model", context.getActiveInstance()?.settings?.utilityModel)
        verify(factory).availableModels(settings)

        onNodeWithText("image-model").performScrollTo().performClick()
        onNodeWithText(text("settings.model.use.default")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.activeInstanceState?.settings?.utilityModel == "" }
    }

    @Test
    fun `embedding picker uses the embedding catalog and displays empty catalog help`() = runComposeUiTest {
        show()
        onNodeWithText("old-embedding").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("No models available for openai") }
        onNodeWithText("Set up embedding access").assertExists()
        verify(factory).availableEmbeddingModels(settings)
        onNodeWithText(text("settings.model.use.default")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.activeInstanceState?.settings?.embeddingModel == "" }
        assertEquals("old-utility", viewModel.activeInstanceState?.settings?.utilityModel)
    }

    @Test
    fun `vision and image selectors update only their own override`() = runComposeUiTest {
        show()
        onNodeWithText(text("settings.model.placeholder.enter", "vision")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("Alpha") }
        onNodeWithText("Alpha").performScrollTo().performClick()
        onNodeWithText(text("action.save")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.activeInstanceState?.settings?.visionModel == "alpha-mini" }

        onNodeWithText(text("settings.model.placeholder.enter", "image")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { exists("Beta") }
        onNodeWithText("Beta").performScrollTo().performClick()
        onNodeWithText(text("action.save")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.activeInstanceState?.settings?.imageModel == "beta-mini" }
        assertEquals("alpha-mini", viewModel.activeInstanceState?.settings?.visionModel)
        assertEquals("old-utility", viewModel.activeInstanceState?.settings?.utilityModel)
    }
}
