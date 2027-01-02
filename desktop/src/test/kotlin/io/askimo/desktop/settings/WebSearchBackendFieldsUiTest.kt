/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.config.WebSearchBackend
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WebSearchBackendFieldsUiTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `each backend shows and updates only its own field`() = runComposeUiTest {
        var backend by mutableStateOf(WebSearchBackend.DUCKDUCKGO)
        var brave by mutableStateOf("")
        var tavily by mutableStateOf("")
        var serply by mutableStateOf("")
        var endpoint by mutableStateOf("")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                webSearchBackendFields(
                    backend, brave, tavily, serply, endpoint,
                    { brave = it }, { tavily = it }, { serply = it }, { endpoint = it },
                )
            }
        }
        onNodeWithText(text("settings.web_search.api_key")).assertDoesNotExist()
        runOnIdle { backend = WebSearchBackend.BRAVE }
        onNodeWithText(text("settings.web_search.api_key")).performTextInput("brave-key")
        runOnIdle { backend = WebSearchBackend.TAVILY }
        onNodeWithText(text("settings.web_search.api_key")).performTextInput("tavily-key")
        runOnIdle { backend = WebSearchBackend.SERPLY }
        onNodeWithText(text("settings.web_search.api_key")).performTextInput("serply-key")
        runOnIdle { backend = WebSearchBackend.SEARXNG }
        onNodeWithText(text("settings.web_search.endpoint")).performTextInput("https://search.example.test")
        runOnIdle {
            assertEquals("brave-key", brave)
            assertEquals("tavily-key", tavily)
            assertEquals("serply-key", serply)
            assertEquals("https://search.example.test", endpoint)
        }
    }

    @Test
    fun `test controls reflect enabled running success and failure states`() = runComposeUiTest {
        var enabled by mutableStateOf(false)
        var testing by mutableStateOf(false)
        var status by mutableStateOf<TestStatus?>(null)
        var calls = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                webSearchTestControls(enabled, testing, status) { calls++ }
            }
        }
        onNodeWithText(text("settings.web_search.test")).assertIsNotEnabled()
        runOnIdle { enabled = true }
        onNodeWithText(text("settings.web_search.test")).assertIsEnabled().performClick()
        runOnIdle {
            assertEquals(1, calls)
            testing = true
        }
        onNodeWithText(text("settings.web_search.test.running")).assertIsNotEnabled()
        runOnIdle {
            testing = false
            status = TestStatus.Success("ok")
        }
        onNodeWithText(text("settings.web_search.test.success")).assertExists()
        runOnIdle { status = TestStatus.Failure("offline") }
        onNodeWithText(text("settings.web_search.test.fail").replace("{0}", "offline")).assertExists()
    }
}
