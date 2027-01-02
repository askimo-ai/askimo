/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.config.AppConfig
import io.askimo.core.config.ProxyType
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class NetworkSettingsSectionTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    private fun ComposeUiTest.show(load: () -> String = { "" }, save: (String) -> Unit = {}) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    proxyConfigurationCard(load, save)
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.select(type: ProxyType) {
        onNodeWithContentDescription("Change proxy type").performScrollTo().performClick()
        val key = "settings.proxy.type.${type.name.lowercase()}"
        onNode(hasText(text(key)) and hasText(text("$key.description"))).performClick()
    }

    @Test
    fun `proxy type controls fields and port only persists valid numbers`() = runComposeUiTest {
        show()
        onNodeWithText(text("settings.proxy.host")).assertDoesNotExist()
        select(ProxyType.HTTP)
        onNodeWithText(text("settings.proxy.username")).assertExists()
        onNode(hasSetTextAction() and hasText(text("settings.proxy.host"))).performScrollTo().performTextReplacement("proxy.test")
        val port = onNode(hasSetTextAction() and hasText(text("settings.proxy.port")))
        port.performScrollTo().performTextReplacement("invalid")
        assertEquals(8080, AppConfig.rawProxy.port)
        port.performTextReplacement("1234")
        assertEquals(1234, AppConfig.rawProxy.port)
        assertEquals("proxy.test", AppConfig.rawProxy.host)
        select(ProxyType.SOCKS5)
        onNodeWithText(text("settings.proxy.username")).assertDoesNotExist()
        onNodeWithText(text("settings.proxy.socks5.no.auth.info")).assertExists()
        select(ProxyType.SYSTEM)
        onNodeWithText(text("settings.proxy.host")).assertDoesNotExist()
        onNodeWithText(text("settings.proxy.system.info")).assertExists()
        select(ProxyType.HTTPS)
        onNodeWithText(text("settings.proxy.username")).assertExists()
        assertEquals(ProxyType.HTTPS, AppConfig.rawProxy.type)
    }

    @Test
    fun `password loads asynchronously without saving the initial blank value`() = runComposeUiTest {
        AppConfig.updateField("proxy.type", ProxyType.HTTP.name)
        val gate = CountDownLatch(1)
        val loaded = CountDownLatch(1)
        val saved = CopyOnWriteArrayList<String>()
        try {
            show(
                load = {
                    check(gate.await(5, TimeUnit.SECONDS))
                    loaded.countDown()
                    "loaded-secret"
                },
                save = saved::add,
            )
            mainClock.advanceTimeBy(1_000)
            assertTrue(saved.isEmpty())
            gate.countDown()
            waitUntil(timeoutMillis = 5_000) { loaded.count == 0L }
            val password = onNode(hasSetTextAction() and hasText(text("settings.proxy.password")))
            waitUntil(timeoutMillis = 5_000) {
                password.fetchSemanticsNode().config[SemanticsProperties.EditableText].text == "loaded-secret"
            }
            assertTrue(saved.isEmpty())
            password.performScrollTo().performTextReplacement("new-secret")
            waitUntil(timeoutMillis = 5_000) { saved.contains("new-secret") }
        } finally {
            gate.countDown()
        }
    }
}
