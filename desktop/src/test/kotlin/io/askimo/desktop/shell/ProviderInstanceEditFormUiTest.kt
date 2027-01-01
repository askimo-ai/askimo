/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.NoopProviderSettings
import io.askimo.core.providers.ProviderConfigField
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.SelectOption
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ProviderInstanceEditFormUiTest {
    private val state = mock<ProviderModelPanelState>()

    private fun prepareEdit(vararg fields: ProviderConfigField) {
        val instance = ProviderInstance("home", "Home", ModelProvider.OPENAI, NoopProviderSettings)
        whenever(state.availableInstances).thenReturn(listOf(instance))
        whenever(state.pendingInstanceId).thenReturn("work")
        whenever(state.pendingModels).thenReturn(emptyList())
        whenever(state.rightColumnMode).thenReturn(RightColumnMode.EditInstance(instance.id))
        whenever(state.editDisplayName).thenReturn("Home")
        whenever(state.editConfigFields).thenReturn(fields.toList())
        whenever(state.editFieldValues).thenReturn(emptyMap())
    }

    @Test
    fun `name errors disable save and a connection test disables both actions`() = runComposeUiTest {
        prepareEdit()
        var nameError by mutableStateOf<String?>("Already in use")
        var isTesting by mutableStateOf(false)
        whenever(state.editDisplayNameError).thenAnswer { nameError }
        whenever(state.isTestingEdit).thenAnswer { isTesting }
        showProviderPanel(state)

        val save = onNodeWithText(LocalizationManager.getString("settings.save"))
        val cancel = onNodeWithText(LocalizationManager.getString("settings.cancel"))
        onNodeWithText("Already in use").assertExists()
        save.assertIsNotEnabled()
        cancel.assertIsEnabled()
        onNode(hasSetTextAction()).performTextReplacement("Personal")
        verify(state).updateEditDisplayName("Personal")

        nameError = null
        isTesting = true
        save.assertIsNotEnabled()
        cancel.assertIsNotEnabled()
        isTesting = false
        save.assertIsEnabled().performClick()
        verify(state).saveEdit("home")
        cancel.assertIsEnabled().performClick()
        verify(state).cancelEdit()
    }

    @Test
    fun `select options show the selected hint and submit the option value`() = runComposeUiTest {
        val mode = ProviderConfigField.SelectField(
            name = "mode",
            label = "Mode",
            description = "Choose a mode",
            value = "auto",
            options = listOf(SelectOption("auto", "Automatic", "Pick for me"), SelectOption("fixed", "Manual")),
        )
        prepareEdit(ProviderConfigField.InfoField("info", message = "Provider note"), mode)
        var values by mutableStateOf(emptyMap<String, String>())
        whenever(state.editFieldValues).thenAnswer { values }
        showProviderPanel(state)

        onNodeWithText("Provider note").assertExists()
        onNodeWithText("Pick for me").assertExists()
        onNodeWithText("Manual").performScrollTo().performClick()
        verify(state).updateEditField("mode", "fixed")
        values = mapOf("mode" to "fixed")
        onNodeWithText("Pick for me").assertDoesNotExist()
    }

    @Test
    fun `secret and base URL edits reach their own fields and a connection failure stays visible`() = runComposeUiTest {
        val secret = ProviderConfigField.ApiKeyField(description = "Access", hasExistingValue = true)
        val url = ProviderConfigField.BaseUrlField(description = "Endpoint")
        prepareEdit(secret, url)
        whenever(state.editFieldValues).thenReturn(mapOf(url.name to "https://example.test"))
        whenever(state.editConnectionError).thenReturn("Cannot connect")
        showProviderPanel(state)

        onNodeWithText(LocalizationManager.getString("provider.apikey.stored")).assertExists()
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)).performTextInput("sample")
        waitForIdle()
        verify(state).updateEditField(secret.name, "sample")
        onNode(hasSetTextAction() and hasText("https://example.test")).performScrollTo().performTextReplacement("https://new.test")
        verify(state).updateEditField(url.name, "https://new.test")
        onNodeWithText("Cannot connect").performScrollTo().assertExists()
    }
}
