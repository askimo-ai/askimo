/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import io.askimo.core.analytics.AnalyticsEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FeedbackCopyTest {
    @Test
    fun `the unhappy path has its own wording`() {
        assertEquals(
            FeedbackCopy(
                titleKey = "feedback.unhappy.dialog.title",
                subtitleKey = "feedback.unhappy.dialog.subtitle",
                commentLabelKey = "feedback.comment.label.unhappy",
                commentPlaceholderKey = "feedback.comment.placeholder.unhappy",
            ),
            feedbackCopyFor("unhappy"),
        )
    }

    @Test
    fun `the neutral path has its own wording`() {
        assertEquals(
            FeedbackCopy(
                titleKey = "feedback.neutral.dialog.title",
                subtitleKey = "feedback.neutral.dialog.subtitle",
                commentLabelKey = "feedback.comment.label.neutral",
                commentPlaceholderKey = "feedback.comment.placeholder.neutral",
            ),
            feedbackCopyFor("neutral"),
        )
    }

    @Test
    fun `the menu path and unknown sentiments share the generic wording`() {
        val generic = FeedbackCopy(
            titleKey = "feedback.dialog.title",
            subtitleKey = "feedback.dialog.subtitle",
            commentLabelKey = "feedback.comment.label",
            commentPlaceholderKey = "feedback.comment.placeholder",
        )

        assertEquals(generic, feedbackCopyFor(null))
        assertEquals(generic, feedbackCopyFor("happy"))
        assertEquals(generic, feedbackCopyFor("Unhappy"))
    }
}

class FeedbackPathRulesTest {
    @Test
    fun `only the unhappy and neutral paths are weak sentiment paths`() {
        assertTrue(isWeakSentimentPath("unhappy"))
        assertTrue(isWeakSentimentPath("neutral"))
        assertFalse(isWeakSentimentPath(null))
        assertFalse(isWeakSentimentPath("happy"))
    }

    @Test
    fun `the email field is offered everywhere except the neutral path`() {
        assertFalse(offersEmailField("neutral"))
        assertTrue(offersEmailField("unhappy"))
        assertTrue(offersEmailField(null))
    }

    @Test
    fun `the analytics sentiment is the path or menu`() {
        assertEquals("unhappy", feedbackAnalyticsSentiment("unhappy"))
        assertEquals("neutral", feedbackAnalyticsSentiment("neutral"))
        assertEquals("menu", feedbackAnalyticsSentiment(null))
    }
}

class CanSendFeedbackTest {
    private val none = emptySet<FeedbackReason>()

    @Test
    fun `nothing to send without a reason or a comment on any path`() {
        listOf(null, "unhappy", "neutral").forEach {
            assertFalse(canSendFeedback(it, none, ""))
            assertFalse(canSendFeedback(it, none, "   \n "))
        }
    }

    @Test
    fun `a comment alone is enough on any path`() {
        listOf(null, "unhappy", "neutral").forEach {
            assertTrue(canSendFeedback(it, none, "hello"))
        }
    }

    @Test
    fun `an ordinary reason alone is enough on any path`() {
        listOf(null, "unhappy", "neutral").forEach {
            assertTrue(canSendFeedback(it, setOf(FeedbackReason.BROKEN), ""))
        }
    }

    @Test
    fun `Missing a feature alone is not enough outside the neutral path`() {
        val reasons = setOf(FeedbackReason.MISSING_FEATURE)

        assertFalse(canSendFeedback(null, reasons, ""))
        assertFalse(canSendFeedback("unhappy", reasons, " "))
        assertTrue(canSendFeedback("unhappy", reasons, "details"))
        assertTrue(canSendFeedback("neutral", reasons, ""))
    }

    @Test
    fun `Something else alone is not enough outside the neutral path`() {
        val reasons = setOf(FeedbackReason.OTHER)

        assertFalse(canSendFeedback(null, reasons, ""))
        assertFalse(canSendFeedback("unhappy", reasons, " "))
        assertTrue(canSendFeedback("unhappy", reasons, "details"))
        assertTrue(canSendFeedback("neutral", reasons, ""))
    }

    @Test
    fun `an ordinary reason does not excuse a bare Missing a feature`() {
        val reasons = setOf(FeedbackReason.BROKEN, FeedbackReason.MISSING_FEATURE)

        assertFalse(canSendFeedback("unhappy", reasons, ""))
        assertTrue(canSendFeedback("unhappy", reasons, "x"))
    }
}

class FeedbackReasonSetTest {
    @Test
    fun `toggled adds an absent reason`() {
        assertEquals(setOf(FeedbackReason.SLOW), emptySet<FeedbackReason>().toggled(FeedbackReason.SLOW))
    }

    @Test
    fun `toggled removes a present reason and keeps the rest`() {
        val reasons = setOf(FeedbackReason.SLOW, FeedbackReason.BROKEN)

        assertEquals(setOf(FeedbackReason.BROKEN), reasons.toggled(FeedbackReason.SLOW))
    }

    @Test
    fun `question-like reasons suggest the forum`() {
        listOf(
            FeedbackReason.MISSING_FEATURE,
            FeedbackReason.INTEGRATION,
            FeedbackReason.HARD_TO_USE,
            FeedbackReason.OTHER,
        ).forEach { assertTrue(setOf(FeedbackReason.BROKEN, it).suggestsForum(), it.name) }
    }

    @Test
    fun `bug-like reasons and no reasons do not suggest the forum`() {
        assertFalse(emptySet<FeedbackReason>().suggestsForum())
        assertFalse(setOf(FeedbackReason.INACCURATE, FeedbackReason.SLOW, FeedbackReason.BROKEN, FeedbackReason.PRIVACY).suggestsForum())
    }
}

class SentimentEventOnSubmitTest {
    @Test
    fun `the unhappy path reports unhappy once there is a comment`() {
        assertEquals(AnalyticsEvent.USER_SENTIMENT_UNHAPPY, sentimentEventOnSubmit("unhappy", "slow"))
    }

    @Test
    fun `the neutral path reports neutral once there is a comment`() {
        assertEquals(AnalyticsEvent.USER_SENTIMENT_NEUTRAL, sentimentEventOnSubmit("neutral", "meh"))
    }

    @Test
    fun `no sentiment is reported without a real comment`() {
        listOf("unhappy", "neutral", null).forEach {
            assertNull(sentimentEventOnSubmit(it, ""))
            assertNull(sentimentEventOnSubmit(it, "  \n"))
        }
    }

    @Test
    fun `the menu path and unknown sentiments report nothing`() {
        assertNull(sentimentEventOnSubmit(null, "a comment"))
        assertNull(sentimentEventOnSubmit("happy", "a comment"))
    }
}
