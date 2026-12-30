/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import io.askimo.core.analytics.AnalyticsEvent

private const val PATH_UNHAPPY = "unhappy"
private const val PATH_NEUTRAL = "neutral"

/**
 * Reasons that tend to be "how do I…" / "does Askimo support…" questions rather than
 * Askimo-specific bugs — these get a faster, more useful answer from the community forum
 * (other users + maintainers) than from a private feedback form, and the public thread
 * benefits future users hitting the same question.
 */
private val FORUM_SUITABLE_REASONS = setOf(
    FeedbackReason.MISSING_FEATURE,
    FeedbackReason.INTEGRATION,
    FeedbackReason.HARD_TO_USE,
    FeedbackReason.OTHER,
)

/** The i18n keys for the texts of the feedback input screen that change with the sentiment path. */
internal data class FeedbackCopy(
    val titleKey: String,
    val subtitleKey: String,
    val commentLabelKey: String,
    val commentPlaceholderKey: String,
)

/** The copy for [pathSentiment]: `"unhappy"`, `"neutral"`, or anything else (the menu-opened wording). */
internal fun feedbackCopyFor(pathSentiment: String?): FeedbackCopy = when (pathSentiment) {
    PATH_UNHAPPY -> FeedbackCopy(
        titleKey = "feedback.unhappy.dialog.title",
        subtitleKey = "feedback.unhappy.dialog.subtitle",
        commentLabelKey = "feedback.comment.label.unhappy",
        commentPlaceholderKey = "feedback.comment.placeholder.unhappy",
    )

    PATH_NEUTRAL -> FeedbackCopy(
        titleKey = "feedback.neutral.dialog.title",
        subtitleKey = "feedback.neutral.dialog.subtitle",
        commentLabelKey = "feedback.comment.label.neutral",
        commentPlaceholderKey = "feedback.comment.placeholder.neutral",
    )

    else -> FeedbackCopy(
        titleKey = "feedback.dialog.title",
        subtitleKey = "feedback.dialog.subtitle",
        commentLabelKey = "feedback.comment.label",
        commentPlaceholderKey = "feedback.comment.placeholder",
    )
}

/** Whether the user arrived through an unhappy or neutral answer, where a comment is encouraged. */
internal fun isWeakSentimentPath(pathSentiment: String?): Boolean = pathSentiment == PATH_UNHAPPY || pathSentiment == PATH_NEUTRAL

/** The neutral path skips the email field to keep the ask lightweight. */
internal fun offersEmailField(pathSentiment: String?): Boolean = pathSentiment != PATH_NEUTRAL

/**
 * Whether "Send Feedback" is enabled. Needs a reason or a non-blank comment; outside the neutral path,
 * "Missing a feature" and "Something else" also need a comment since the reason alone says too little.
 */
internal fun canSendFeedback(pathSentiment: String?, reasons: Set<FeedbackReason>, comment: String): Boolean {
    val hasComment = comment.isNotBlank()
    val hasContent = reasons.isNotEmpty() || hasComment
    return if (pathSentiment == PATH_NEUTRAL) {
        hasContent
    } else {
        hasContent &&
            (FeedbackReason.MISSING_FEATURE !in reasons || hasComment) &&
            (FeedbackReason.OTHER !in reasons || hasComment)
    }
}

/** These reasons, with [reason] added when absent and removed when present. */
internal fun Set<FeedbackReason>.toggled(reason: FeedbackReason): Set<FeedbackReason> = if (reason in this) this - reason else this + reason

/** Whether any selected reason reads like a question that the community forum would answer better. */
internal fun Set<FeedbackReason>.suggestsForum(): Boolean = any { it in FORUM_SUITABLE_REASONS }

/** The sentiment property sent with feedback analytics: the path, or `"menu"` when opened from the Help menu. */
internal fun feedbackAnalyticsSentiment(pathSentiment: String?): String = pathSentiment ?: "menu"

/**
 * The sentiment event to report when feedback is sent, which only happens with a non-blank comment on the
 * unhappy and neutral paths — the sentiment is held back until the user backs it with words.
 */
internal fun sentimentEventOnSubmit(pathSentiment: String?, comment: String): AnalyticsEvent? = when {
    comment.isBlank() -> null
    pathSentiment == PATH_UNHAPPY -> AnalyticsEvent.USER_SENTIMENT_UNHAPPY
    pathSentiment == PATH_NEUTRAL -> AnalyticsEvent.USER_SENTIMENT_NEUTRAL
    else -> null
}
