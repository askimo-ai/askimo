/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpOffset
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelCategory
import io.askimo.core.providers.ModelDTO
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.NoopProviderSettings
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.openai.OpenAiSettings
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.showProviderPanel(
    state: ProviderModelPanelState,
    onDismiss: () -> Unit = {},
    onAddProvider: () -> Unit = {},
) {
    setContent {
        askimoTheme(lightColorScheme(), FontSettings()) {
            providerModelPanel(
                expanded = true,
                state = state,
                currentInstanceId = "work",
                currentModel = "alpha",
                menuOffset = DpOffset.Zero,
                onDismiss = onDismiss,
                onAddProvider = onAddProvider,
            )
        }
    }
}

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ProviderModelPanelUiTest {
    private val state = mock<ProviderModelPanelState>()
    private val work = ProviderInstance("work", "Work", ModelProvider.OPENAI, OpenAiSettings(defaultModel = "alpha"))
    private val home = ProviderInstance("home", "Home", ModelProvider.OPENAI, OpenAiSettings(defaultModel = ""))
    private val models = listOf(
        ModelDTO(ModelProvider.OPENAI, "beta", "Beta Chat"),
        ModelDTO(ModelProvider.OPENAI, "alpha", "Alpha Chat"),
        ModelDTO(ModelProvider.OPENAI, "vectors", "Vectors", category = ModelCategory.EMBEDDING),
    )

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun preparePanel(pendingId: String = "work") {
        whenever(state.availableInstances).thenReturn(listOf(home, work))
        whenever(state.pendingInstanceId).thenReturn(pendingId)
        whenever(state.pendingModels).thenReturn(models)
        whenever(state.rightColumnMode).thenReturn(RightColumnMode.Models)
    }

    @Test
    fun `provider click previews before committing its default and keeps the panel open`() = runComposeUiTest {
        preparePanel("home")
        var dismissals = 0
        showProviderPanel(state, onDismiss = { dismissals++ })

        onNodeWithText("Work").performClick()

        inOrder(state) {
            verify(state).selectInstanceForPreview("work")
            verify(state).commitSelection("work", "alpha")
        }
        assertEquals(0, dismissals)
    }

    @Test
    fun `switching to a provider without a default resets search and show all without committing`() = runComposeUiTest {
        preparePanel()
        var pendingId by mutableStateOf("work")
        whenever(state.pendingInstanceId).thenAnswer { pendingId }
        whenever(state.selectInstanceForPreview("home")).thenAnswer { pendingId = "home" }
        var dismissals = 0
        showProviderPanel(state, onDismiss = { dismissals++ })

        onNodeWithText("Vectors").assertDoesNotExist()
        onNodeWithText(text("settings.model.chat.filter.show.all", 3)).performClick()
        onNodeWithText("Vectors").assertExists()
        onNode(hasSetTextAction()).performTextReplacement("vectors")
        onNodeWithText("Beta Chat").assertDoesNotExist()
        onNodeWithText("Home").performClick()

        onNodeWithText("Beta Chat").assertExists()
        onNodeWithText("Vectors").assertDoesNotExist()
        onNodeWithText(text("settings.model.chat.filter.show.all", 3)).assertExists()
        verify(state, never()).commitSelection(any(), any())
        assertEquals(0, dismissals)

        onNodeWithText("Beta Chat").performClick()
        verify(state).commitSelection("home", "beta")
        assertEquals(1, dismissals)
    }

    @Test
    fun `show all remains available when every model is excluded from chat suggestions`() = runComposeUiTest {
        preparePanel()
        whenever(state.pendingModels).thenReturn(models.filter { it.category == ModelCategory.EMBEDDING })
        showProviderPanel(state)

        onNodeWithText(text("provider.model.panel.model.count", 1)).assertExists()
        onNodeWithText(text("settings.model.no.match")).assertExists()
        onNodeWithText(text("settings.model.chat.filter.show.all", 1)).performClick()

        onNodeWithText("Vectors").assertIsDisplayed().performClick()
        verify(state).commitSelection("work", "vectors")
    }

    @Test
    fun `search hides the default badge and clearing it restores the selectable pinned row`() = runComposeUiTest {
        preparePanel()
        val dismiss = mock<() -> Unit>()
        showProviderPanel(state, onDismiss = dismiss)
        val badge = text("provider.model.default.badge")
        onNodeWithText(badge).assertExists()

        val search = onNode(hasSetTextAction())
        search.performTextReplacement("ALPHA")
        onNodeWithText("Alpha Chat").assertExists()
        onNodeWithText(badge).assertDoesNotExist()
        search.performTextReplacement("missing")
        onNodeWithText(text("settings.model.no.match")).assertExists()
        search.performTextReplacement("")
        onNodeWithText(badge).performClick()

        inOrder(state, dismiss) {
            verify(state).commitSelection("work", "alpha")
            verify(dismiss).invoke()
        }
    }

    @Test
    fun `the active model in a later provider group scrolls into view when nothing is pinned`() = runComposeUiTest {
        preparePanel()
        val earlierGroup = List(25) { index -> ModelDTO(ModelProvider.GEMINI, "earlier-$index") }
        whenever(state.availableInstances).thenReturn(listOf(work.copy(settings = NoopProviderSettings)))
        whenever(state.pendingModels).thenReturn(earlierGroup + models)
        showProviderPanel(state)

        onNodeWithText(ModelProvider.OPENAI.name).assertIsDisplayed()
        onNodeWithText("Alpha Chat").assertIsDisplayed()
        onNodeWithText(text("provider.model.default.badge")).assertDoesNotExist()
    }

    @Test
    fun `returning from edit clears search but preserves show all for the same provider`() = runComposeUiTest {
        preparePanel()
        var mode by mutableStateOf<RightColumnMode>(RightColumnMode.Models)
        whenever(state.rightColumnMode).thenAnswer { mode }
        whenever(state.editDisplayName).thenReturn("Work")
        whenever(state.editConfigFields).thenReturn(emptyList())
        showProviderPanel(state)

        onNodeWithText(text("settings.model.chat.filter.show.all", 3)).performClick()
        onNode(hasSetTextAction()).performTextReplacement("missing")
        onNodeWithText(text("settings.model.no.match")).assertExists()
        mode = RightColumnMode.EditInstance("work")
        onNodeWithText(text("settings.cancel")).assertExists()
        mode = RightColumnMode.Models

        onNodeWithText("Beta Chat").assertExists()
        onNodeWithText("Vectors").assertExists()
    }

    @Test
    fun `no provider loading and empty results have distinct prompts`() = runComposeUiTest {
        var pendingId by mutableStateOf("")
        var isLoading by mutableStateOf(true)
        whenever(state.availableInstances).thenReturn(emptyList())
        whenever(state.pendingInstanceId).thenAnswer { pendingId }
        whenever(state.pendingModels).thenReturn(emptyList())
        whenever(state.isLoadingPending).thenAnswer { isLoading }
        whenever(state.rightColumnMode).thenReturn(RightColumnMode.Models)
        var additions = 0
        showProviderPanel(state, onAddProvider = { additions++ })

        onNodeWithText(text("provider.no.instances.hint")).assertExists()
        onNodeWithText(text("provider.model.panel.select.hint")).assertExists()
        onNodeWithText(text("provider.add.new")).performClick()
        assertEquals(1, additions)
        pendingId = "work"
        onNodeWithText(text("settings.model.loading")).assertExists()
        isLoading = false
        onNodeWithText(text("settings.model.none")).assertExists()
        onNode(hasSetTextAction()).assertDoesNotExist()
    }
}
