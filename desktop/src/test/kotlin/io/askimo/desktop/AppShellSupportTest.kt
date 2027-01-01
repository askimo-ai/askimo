/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import io.askimo.core.config.NotificationsConfig
import io.askimo.core.event.internal.ChatCompletedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.shell.ErrorDialogState
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.Locale

@AskimoTestHome
class AppShellSupportTest {
    private val completed = ChatCompletedEvent(sessionId = "s1", preview = "The answer is 42")

    @Test
    fun `notification is suppressed when disabled or focused with only-when-unfocused`() {
        assertNull(chatCompletionNotificationMessage(completed, NotificationsConfig(isEnabled = false), isWindowFocused = false))
        assertNull(chatCompletionNotificationMessage(completed, NotificationsConfig(), isWindowFocused = true))
    }

    @Test
    fun `notification is shown while focused when not restricted to unfocused`() {
        val config = NotificationsConfig(shouldNotifyOnlyWhenUnfocused = false)
        assertEquals("Response ready", chatCompletionNotificationMessage(completed, config, isWindowFocused = true))
    }

    @Test
    fun `notification body is generic unless details are enabled and a preview exists`() {
        assertEquals("Response ready", chatCompletionNotificationMessage(completed, NotificationsConfig(), isWindowFocused = false))

        val detailed = NotificationsConfig(isDetailsVisible = true)
        assertEquals("The answer is 42", chatCompletionNotificationMessage(completed, detailed, isWindowFocused = false))
        assertEquals(
            "Response ready",
            chatCompletionNotificationMessage(completed.copy(preview = " "), detailed, isWindowFocused = false),
        )
        assertEquals(
            "Response failed",
            chatCompletionNotificationMessage(completed.copy(hasFailed = true), detailed, isWindowFocused = false),
        )
    }

    @Test
    fun `response locale parses language and optional region`() {
        assertNull(parseResponseLocale(null))
        assertNull(parseResponseLocale(" "))
        assertEquals(Locale.Builder().setLanguage("fr").build(), parseResponseLocale("fr"))
        assertEquals(Locale.Builder().setLanguage("pt").setRegion("BR").build(), parseResponseLocale("pt_BR"))
    }

    @Test
    fun `vrr hint needs windows, hardware acceleration, no dismissal and a high refresh rate`() = runBlocking {
        suspend fun check(isWindows: Boolean = true, isHwOn: Boolean = true, isDismissed: Boolean = false, hz: Int = 144) = shouldShowVrrHint(isWindows, { isHwOn }, { isDismissed }, { hz })

        assertTrue(check())
        assertFalse(check(isWindows = false))
        assertFalse(check(isHwOn = false))
        assertFalse(check(isDismissed = true))
        assertFalse(check(hz = 60))
    }

    @Test
    fun `vrr hint does not read the display when the preconditions fail`() = runBlocking {
        var reads = 0
        val shown = shouldShowVrrHint(isWindows = false, isHardwareAccelerationEnabled = { true }, isHintDismissed = { false }) {
            reads++
            144
        }
        assertFalse(shown)
        assertEquals(0, reads)
    }

    @Test
    fun `feedback without a comment on the neutral or unhappy path is reported as no_comment`() {
        assertEquals("no_comment", effectiveFeedbackSentiment("neutral", " "))
        assertEquals("no_comment", effectiveFeedbackSentiment("unhappy", ""))
        assertEquals("unhappy", effectiveFeedbackSentiment("unhappy", "slow"))
        assertEquals("direct", effectiveFeedbackSentiment("direct", ""))
    }

    @Test
    fun `failed backup import reports an error and always finishes`(@TempDir dir: Path) = runBlocking {
        val results = mutableListOf<ErrorDialogState>()
        var finished = 0

        importAppBackup(dir.resolve("missing.zip"), onResult = { results += it }, onFinished = { finished++ })

        assertEquals(1, finished)
        assertEquals(1, results.size)
        assertTrue(results.single().isVisible)
        assertEquals(LocalizationManager.getString("backup.import.error.title"), results.single().title)
    }
}
