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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.config.AppConfig
import io.askimo.core.config.VoiceConfig
import io.askimo.core.config.VoiceProvider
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
class VoiceSettingsSectionTest {
    private val stt = listOf(VoiceProvider.LOCAL_WHISPER_FFM, VoiceProvider.LOCAL_WHISPER_CPP, VoiceProvider.OPENAI)
    private val tts = listOf(VoiceProvider.SYSTEM, VoiceProvider.LOCAL_PIPER, VoiceProvider.OPENAI)
    private fun text(key: String) = LocalizationManager.getString(key)

    private fun ComposeUiTest.show(
        sttProviders: List<VoiceProvider> = stt,
        ttsProviders: List<VoiceProvider> = tts,
        loadVoice: () -> VoiceConfig = { VoiceConfig() },
        saveApiKey: (String) -> Unit = {},
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    voiceConfigCardContent(sttProviders, ttsProviders, loadVoice, saveApiKey)
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.selectProvider(isStt: Boolean, provider: VoiceProvider) {
        val controls = onAllNodesWithContentDescription("Change provider")
        (if (isStt) controls.onFirst() else controls.onLast()).performScrollTo().performClick()
        val key = "settings.voice.provider.${provider.name.lowercase()}"
        onNode(hasText(text(key)) and hasText(text("$key.description"))).performClick()
    }

    @Test
    fun `provider changes control fields normalize voices and avoid duplicate key fields`() = runComposeUiTest {
        AppConfig.updateField("voice.sttProvider", VoiceProvider.LOCAL_WHISPER_CPP)
        AppConfig.updateField("voice.ttsProvider", VoiceProvider.LOCAL_PIPER)
        AppConfig.updateField("voice.ttsVoice", "custom-piper")
        show()
        onNodeWithText(text("settings.voice.local_stt_endpoint")).assertExists()
        onNodeWithText(text("settings.voice.local_tts_endpoint")).assertExists()
        onAllNodesWithText(text("settings.voice.api_key")).assertCountEquals(0)

        selectProvider(true, VoiceProvider.OPENAI)
        onAllNodesWithText(text("settings.voice.api_key")).assertCountEquals(1)
        onNodeWithText(text("settings.voice.local_stt_endpoint")).assertDoesNotExist()
        selectProvider(false, VoiceProvider.OPENAI)
        assertEquals("alloy", AppConfig.rawVoice.ttsVoice)
        onAllNodesWithText(text("settings.voice.api_key")).assertCountEquals(1)

        selectProvider(true, VoiceProvider.LOCAL_WHISPER_FFM)
        onNodeWithText(text("settings.voice.whisper_model.title")).assertExists()
        onNodeWithText(text("settings.voice.live_transcription")).assertExists()
        onNodeWithText(text("settings.voice.stt_model")).assertDoesNotExist()
        onAllNodesWithText(text("settings.voice.api_key")).assertCountEquals(1)

        selectProvider(false, VoiceProvider.SYSTEM)
        assertEquals("", AppConfig.rawVoice.ttsVoice)
        onNodeWithText(text("settings.voice.tts_model")).assertDoesNotExist()
        onAllNodesWithText(text("settings.voice.api_key")).assertCountEquals(0)
    }

    @Test
    fun `unsupported persisted providers are clamped even when voice is disabled`() = runComposeUiTest {
        AppConfig.updateField("voice.enabled", false)
        AppConfig.updateField("voice.sttProvider", VoiceProvider.OPENAI)
        AppConfig.updateField("voice.ttsProvider", VoiceProvider.OPENAI)
        show(sttProviders = listOf(VoiceProvider.LOCAL_WHISPER_CPP), ttsProviders = listOf(VoiceProvider.LOCAL_PIPER))
        waitUntil(timeoutMillis = 5_000) {
            AppConfig.rawVoice.sttProvider == VoiceProvider.LOCAL_WHISPER_CPP &&
                AppConfig.rawVoice.ttsProvider == VoiceProvider.LOCAL_PIPER
        }
        onNodeWithText(text("settings.voice.section.stt")).assertDoesNotExist()
        onNodeWithText(text("settings.voice.section.tts")).assertDoesNotExist()
        onNodeWithText(text("settings.voice.cache.title")).assertDoesNotExist()
    }

    @Test
    fun `typed model is saved after debounce even when voice is disabled`() = runComposeUiTest {
        AppConfig.updateField("voice.sttProvider", VoiceProvider.LOCAL_WHISPER_CPP)
        show()
        val field = onNode(hasSetTextAction() and hasText(text("settings.voice.stt_model")))
        field.performScrollTo().performTextReplacement("new-stt-model")
        assertEquals("whisper-1", AppConfig.rawVoice.sttModel)
        onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).onFirst().performScrollTo().performClick()
        assertEquals(false, AppConfig.rawVoice.isEnabled)
        waitUntil(timeoutMillis = 5_000) { AppConfig.rawVoice.sttModel == "new-stt-model" }
    }

    @Test
    fun `cache fields save valid values and reject values below the minimum`() = runComposeUiTest {
        show()
        val fields = onAllNodes(hasSetTextAction())
        val last = fields.fetchSemanticsNodes().lastIndex
        fields[last].performScrollTo().performTextReplacement("4")
        fields[last - 1].performScrollTo().performClick()
        assertEquals(4L * 1024 * 1024, AppConfig.rawVoice.ttsCacheMaxBytes)
        fields[last].performScrollTo().performTextReplacement("0")
        fields[last - 1].performScrollTo().performClick()
        assertEquals(4L * 1024 * 1024, AppConfig.rawVoice.ttsCacheMaxBytes)
    }

    @Test
    fun `slow key loading does not save blank key before lookup completes`() = runComposeUiTest {
        val gate = CountDownLatch(1)
        val saved = CopyOnWriteArrayList<String>()
        try {
            show(
                loadVoice = {
                    check(gate.await(5, TimeUnit.SECONDS))
                    VoiceConfig(openAiApiKey = "test-key")
                },
                saveApiKey = saved::add,
            )
            mainClock.advanceTimeBy(1_000)
            assertTrue(saved.isEmpty())
            gate.countDown()
            waitUntil(timeoutMillis = 5_000) { saved.contains("test-key") }
            assertEquals(listOf("test-key"), saved.toList())
        } finally {
            gate.countDown()
        }
    }
}
