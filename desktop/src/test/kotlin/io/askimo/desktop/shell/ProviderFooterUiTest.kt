/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.context.AppContextConfigInfo
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelProvider
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ProviderFooterUiTest {
    @Test
    fun `empty and configured footer actions preserve labels and callbacks`() = runComposeUiTest {
        var configured by mutableStateOf(false)
        var addCalls = 0
        var openCalls = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                if (configured) {
                    providerConfigTrigger(
                        configInfo = AppContextConfigInfo(ModelProvider.OPENAI, "model-a", emptyList(), "id", "Work"),
                        providerIconTint = Color.Blue,
                        isLocalLlm = false,
                        proxyRunning = false,
                        modelLoaded = false,
                        port = null,
                        isPanelExpanded = false,
                        onStartProxy = {},
                        onOpen = { openCalls++ },
                    )
                } else {
                    addProviderFooterButton { addCalls++ }
                }
            }
        }
        onNodeWithText(LocalizationManager.getString("provider.setup.empty.state.button")).performClick()
        runOnIdle {
            assertEquals(1, addCalls)
            configured = true
        }
        onNodeWithText("Work").assertExists()
        onNodeWithText("model-a").assertExists()
        onNodeWithText("Work").performClick()
        runOnIdle { assertEquals(1, openCalls) }
    }
}
