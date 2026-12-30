/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Pins [feedbackPromptDialog] through its UI: the copy per path, the send rule, the screens and what the callbacks receive. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class FeedbackPromptDialogUiTest {
    private class Recorder {
        val submissions = mutableListOf<Triple<Set<FeedbackReason>, String, String>>()
        var closed = 0
        var snoozed = 0
    }

    private fun text(key: String) = LocalizationManager.getString(key)

    private fun ComposeUiTest.show(pathSentiment: String? = null, showReminderOnSkip: Boolean = true): Recorder {
        val recorder = Recorder()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                feedbackPromptDialog(
                    onSubmit = { reasons, comment, email -> recorder.submissions += Triple(reasons, comment, email) },
                    onClose = { recorder.closed++ },
                    onSnooze = { recorder.snoozed++ },
                    showReminderOnSkip = showReminderOnSkip,
                    pathSentiment = pathSentiment,
                )
            }
        }
        waitForIdle()
        return recorder
    }

    private fun ComposeUiTest.reason(reason: FeedbackReason): SemanticsNodeInteraction = onNodeWithText(text(reason.i18nKey))

    private fun ComposeUiTest.send(): SemanticsNodeInteraction = onNodeWithText(text("feedback.action.send"))

    private fun ComposeUiTest.clickSend() {
        send().performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.commentField(): SemanticsNodeInteraction = onAllNodes(hasSetTextAction())[0]

    private fun ComposeUiTest.emailField(): SemanticsNodeInteraction = onAllNodes(hasSetTextAction())[1]

    private fun ComposeUiTest.assertShown(vararg keys: String) = keys.forEach { onNodeWithText(text(it)).assertExists() }

    private fun ComposeUiTest.assertNotShown(vararg keys: String) = keys.forEach { onNodeWithText(text(it)).assertDoesNotExist() }

    @Test
    fun `the menu path shows the generic title and subtitle`() = runComposeUiTest {
        show(pathSentiment = null)

        assertShown("feedback.dialog.title", "feedback.dialog.subtitle", "feedback.comment.label")
        assertNotShown("feedback.unhappy.dialog.title", "feedback.neutral.dialog.title")
    }

    @Test
    fun `the unhappy path shows the unhappy copy`() = runComposeUiTest {
        show(pathSentiment = "unhappy")

        assertShown("feedback.unhappy.dialog.title", "feedback.unhappy.dialog.subtitle", "feedback.comment.label.unhappy")
        assertNotShown("feedback.dialog.subtitle", "feedback.neutral.dialog.title", "feedback.comment.label")
    }

    @Test
    fun `the neutral path shows the neutral copy`() = runComposeUiTest {
        show(pathSentiment = "neutral")

        assertShown("feedback.neutral.dialog.title", "feedback.neutral.dialog.subtitle", "feedback.comment.label.neutral")
        assertNotShown("feedback.dialog.title", "feedback.unhappy.dialog.title", "feedback.comment.label")
    }

    @Test
    fun `an unknown sentiment behaves like the menu path`() = runComposeUiTest {
        show(pathSentiment = "ecstatic")

        assertShown("feedback.dialog.title", "feedback.comment.label")
        assertNotShown("feedback.comment.encourage.hint")
    }

    private fun ComposeUiTest.assertPlaceholder(pathSentiment: String?, shownKey: String, vararg hiddenKeys: String) {
        show(pathSentiment = pathSentiment)

        commentField().performClick()
        waitForIdle()

        assertShown(shownKey)
        assertNotShown(*hiddenKeys)
    }

    @Test
    fun `the menu path shows the generic placeholder once the field is focused`() = runComposeUiTest {
        assertPlaceholder(null, "feedback.comment.placeholder", "feedback.comment.placeholder.unhappy", "feedback.comment.placeholder.neutral")
    }

    @Test
    fun `the unhappy path shows the unhappy placeholder once the field is focused`() = runComposeUiTest {
        assertPlaceholder("unhappy", "feedback.comment.placeholder.unhappy", "feedback.comment.placeholder", "feedback.comment.placeholder.neutral")
    }

    @Test
    fun `the neutral path shows the neutral placeholder once the field is focused`() = runComposeUiTest {
        assertPlaceholder("neutral", "feedback.comment.placeholder.neutral", "feedback.comment.placeholder", "feedback.comment.placeholder.unhappy")
    }

    @Test
    fun `every reason is offered`() = runComposeUiTest {
        show()

        FeedbackReason.entries.forEach { reason(it).assertExists() }
    }

    @Test
    fun `the encouragement hint is shown on the unhappy path`() = runComposeUiTest {
        show(pathSentiment = "unhappy")
        assertShown("feedback.comment.encourage.hint")
    }

    @Test
    fun `the encouragement hint is shown on the neutral path`() = runComposeUiTest {
        show(pathSentiment = "neutral")
        assertShown("feedback.comment.encourage.hint")
    }

    @Test
    fun `the encouragement hint is hidden on the menu path`() = runComposeUiTest {
        show(pathSentiment = null)
        assertNotShown("feedback.comment.encourage.hint")
    }

    @Test
    fun `the email field is offered except on the neutral path`() = runComposeUiTest {
        show(pathSentiment = "unhappy")
        assertShown("feedback.email.label", "feedback.email.hint")
    }

    @Test
    fun `the email field is offered on the menu path`() = runComposeUiTest {
        show(pathSentiment = null)
        assertShown("feedback.email.label", "feedback.email.hint")
    }

    @Test
    fun `the email field is left out on the neutral path`() = runComposeUiTest {
        show(pathSentiment = "neutral")
        assertNotShown("feedback.email.label", "feedback.email.hint")
    }

    @Test
    fun `Send is disabled until a reason or a comment is given`() = runComposeUiTest {
        show()
        send().assertIsNotEnabled()

        reason(FeedbackReason.BROKEN).performClick()
        send().assertIsEnabled()

        reason(FeedbackReason.BROKEN).performClick()
        send().assertIsNotEnabled()

        commentField().performTextInput("hello")
        send().assertIsEnabled()
    }

    @Test
    fun `a blank comment does not count`() = runComposeUiTest {
        show()

        commentField().performTextInput("   ")

        send().assertIsNotEnabled()
    }

    @Test
    fun `Missing a feature and Something else need a comment outside the neutral path`() = runComposeUiTest {
        show(pathSentiment = "unhappy")

        reason(FeedbackReason.MISSING_FEATURE).performClick()
        send().assertIsNotEnabled()
        reason(FeedbackReason.MISSING_FEATURE).performClick()

        reason(FeedbackReason.OTHER).performClick()
        send().assertIsNotEnabled()

        commentField().performTextInput("details")
        send().assertIsEnabled()
    }

    @Test
    fun `Missing a feature needs a comment on the menu path too`() = runComposeUiTest {
        show(pathSentiment = null)

        reason(FeedbackReason.MISSING_FEATURE).performClick()

        send().assertIsNotEnabled()
    }

    @Test
    fun `other reasons alone are enough outside the neutral path`() = runComposeUiTest {
        show(pathSentiment = "unhappy")

        reason(FeedbackReason.PRIVACY).performClick()
        reason(FeedbackReason.SLOW).performClick()

        send().assertIsEnabled()
    }

    @Test
    fun `the neutral path needs only a reason or a comment`() = runComposeUiTest {
        show(pathSentiment = "neutral")
        send().assertIsNotEnabled()

        reason(FeedbackReason.OTHER).performClick()
        send().assertIsEnabled()

        reason(FeedbackReason.OTHER).performClick()
        send().assertIsNotEnabled()

        reason(FeedbackReason.MISSING_FEATURE).performClick()
        send().assertIsEnabled()
    }

    @Test
    fun `the forum nudge follows the selected reasons`() = runComposeUiTest {
        show()
        assertNotShown("feedback.forum.hint.title")

        reason(FeedbackReason.BROKEN).performClick()
        assertNotShown("feedback.forum.hint.title")

        reason(FeedbackReason.PRIVACY).performClick()
        assertNotShown("feedback.forum.hint.title")

        reason(FeedbackReason.HARD_TO_USE).performClick()
        assertShown("feedback.forum.hint.title", "feedback.forum.hint.button")

        reason(FeedbackReason.HARD_TO_USE).performClick()
        assertNotShown("feedback.forum.hint.title")
    }

    @Test
    fun `each question-like reason raises the forum nudge`() = runComposeUiTest {
        val suitable = listOf(
            FeedbackReason.MISSING_FEATURE,
            FeedbackReason.INTEGRATION,
            FeedbackReason.HARD_TO_USE,
            FeedbackReason.OTHER,
        )
        show()

        suitable.forEach {
            reason(it).performClick()
            assertShown("feedback.forum.hint.title")
            reason(it).performClick()
            assertNotShown("feedback.forum.hint.title")
        }
    }

    @Test
    fun `Send hands over the reasons and the trimmed comment and email, then thanks the user`() = runComposeUiTest {
        val recorder = show(pathSentiment = "unhappy")

        reason(FeedbackReason.BROKEN).performClick()
        reason(FeedbackReason.SLOW).performClick()
        commentField().performTextInput("  it crashes  ")
        emailField().performTextInput(" me@example.com ")
        clickSend()
        waitForIdle()

        assertEquals(
            listOf(Triple(setOf(FeedbackReason.BROKEN, FeedbackReason.SLOW), "it crashes", "me@example.com")),
            recorder.submissions,
        )
        assertShown("feedback.thanks.title", "feedback.thanks.message", "feedback.thanks.close")
        assertNotShown("feedback.action.send", "feedback.unhappy.dialog.title")
    }

    @Test
    fun `the neutral path submits an empty email`() = runComposeUiTest {
        val recorder = show(pathSentiment = "neutral")

        reason(FeedbackReason.SLOW).performClick()
        clickSend()

        assertEquals(listOf(Triple(setOf(FeedbackReason.SLOW), "", "")), recorder.submissions)
    }

    @Test
    fun `the thank-you screen offers the forum only for question-like reasons`() = runComposeUiTest {
        show()
        reason(FeedbackReason.INTEGRATION).performClick()
        clickSend()
        waitForIdle()

        assertShown("feedback.thanks.forum.hint", "feedback.thanks.forum.button")
    }

    @Test
    fun `the thank-you screen skips the forum for bug-like reasons`() = runComposeUiTest {
        show()
        reason(FeedbackReason.BROKEN).performClick()
        clickSend()
        waitForIdle()

        assertShown("feedback.thanks.title")
        assertNotShown("feedback.thanks.forum.hint", "feedback.thanks.forum.button")
    }

    @Test
    fun `Close on the thank-you screen reports a close and nothing else`() = runComposeUiTest {
        val recorder = show()
        reason(FeedbackReason.BROKEN).performClick()
        clickSend()
        waitForIdle()

        onNodeWithText(text("feedback.thanks.close")).performClick()

        assertEquals(1, recorder.closed)
        assertEquals(0, recorder.snoozed)
    }

    @Test
    fun `Skip shows the reminder, and Got it snoozes`() = runComposeUiTest {
        val recorder = show(showReminderOnSkip = true)

        onNodeWithText(text("feedback.action.skip")).performClick()
        waitForIdle()

        assertEquals(0, recorder.snoozed)
        assertShown("feedback.remind.title", "feedback.remind.message", "feedback.remind.got.it")
        assertNotShown("feedback.action.send", "feedback.dialog.title")

        onNodeWithText(text("feedback.remind.got.it")).performClick()

        assertEquals(1, recorder.snoozed)
        assertEquals(0, recorder.closed)
    }

    @Test
    fun `Skip snoozes at once when the reminder is turned off`() = runComposeUiTest {
        val recorder = show(showReminderOnSkip = false)

        onNodeWithText(text("feedback.action.skip")).performClick()
        waitForIdle()

        assertEquals(1, recorder.snoozed)
        assertNotShown("feedback.remind.title")
        assertShown("feedback.action.send")
    }

    @Test
    fun `nothing is submitted by skipping`() = runComposeUiTest {
        val recorder = show()

        onNodeWithText(text("feedback.action.skip")).performClick()

        assertEquals(emptyList<Any>(), recorder.submissions)
    }
}
