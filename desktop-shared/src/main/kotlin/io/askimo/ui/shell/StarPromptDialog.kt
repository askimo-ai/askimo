/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.service.StatsService
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI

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

private fun openAskimoForum(sentiment: String?, source: String) {
    Analytics.track(
        AnalyticsEvent.USER_FEEDBACK_FORUM_CLICKED,
        mapOf("sentiment" to (sentiment ?: "menu"), "source" to source),
    )
    val _ = runCatching {
        if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/forum/section/?s=help"))
    }
}

/**
 * Happiness gate shown before [starPromptDialog].
 *
 * Tracks sentiment via [Analytics.track] — respects the user's analytics opt-in.
 * - Happy   → [onHappy]   caller shows the star/share prompt
 * - Neutral → [onNeutral] caller shows [feedbackPromptDialog]
 *             `USER_SENTIMENT_NEUTRAL` is NOT fired here — deferred to [feedbackPromptDialog]
 *             and only fired when the user submits with a comment.
 * - Unhappy → [onUnhappy] caller shows [feedbackPromptDialog] in unhappy path mode.
 *             `USER_SENTIMENT_UNHAPPY` is NOT fired here — deferred to [feedbackPromptDialog]
 *             and only fired when the user submits with a comment.
 */
@Composable
fun happinessGateDialog(
    onHappy: () -> Unit,
    onNeutral: () -> Unit,
    onUnhappy: () -> Unit,
) {
    AppComponents.scaffoldDialog(
        onDismissRequest = {},
        onCloseRequest = null,
        width = 480.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "😊",
                style = AppTextStyles.emptyStateEmoji,
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    text = stringResource("happiness.gate.title"),
                    style = AppTextStyles.sectionTitle,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource("happiness.gate.subtitle"),
                    style = AppTextStyles.bodySecondary,
                    textAlign = TextAlign.Center,
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                sentimentButton(
                    label = stringResource("happiness.gate.happy"),
                    onClick = {
                        Analytics.track(AnalyticsEvent.USER_SENTIMENT_HAPPY)
                        onHappy()
                    },
                    tier = AppColors.Elevation.ACCENT,
                )
                sentimentButton(
                    label = stringResource("happiness.gate.neutral"),
                    onClick = {
                        onNeutral()
                    },
                )
                sentimentButton(
                    label = stringResource("happiness.gate.unhappy"),
                    onClick = {
                        onUnhappy()
                    },
                )
            }
        }
    }
}

@Composable
private fun sentimentButton(
    label: String,
    onClick: () -> Unit,
    tier: AppColors.Elevation = AppColors.Elevation.RAISED,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand),
        shape = MaterialTheme.shapes.medium,
        color = AppColors.surfaceColor(tier),
        contentColor = AppColors.contentColorFor(tier),
    ) {
        Text(
            text = label,
            style = AppTextStyles.groupTitle,
            modifier = Modifier
                .padding(Spacing.medium)
                .fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

/** Pre-defined feedback categories shown in [feedbackPromptDialog]. */
enum class FeedbackReason(val emoji: String, val i18nKey: String) {
    INACCURATE("😕", "feedback.reason.inaccurate"),
    SLOW("🐌", "feedback.reason.slow"),
    MISSING_FEATURE("🧩", "feedback.reason.missing.feature"),
    BROKEN("🐛", "feedback.reason.broken"),
    HARD_TO_USE("😵", "feedback.reason.hard.to.use"),
    INTEGRATION("🔌", "feedback.reason.integration"),
    PRIVACY("🔒", "feedback.reason.privacy"),
    OTHER("🤔", "feedback.reason.other"),
}

/**
 * Inline feedback dialog shown after neutral/unhappy sentiment, or opened directly from the Help menu.
 *
 * Lets the user pick one or more pre-defined [FeedbackReason]s and optionally add a comment.
 * No browser is opened — structured data is surfaced via [onSubmit].
 *
 * - Send Feedback → [onSubmit] receives selected reasons + comment + email; shows a thank-you screen.
 * - Close (after thank-you) → [onClose] — caller permanently dismisses.
 * - Skip → shows a reminder screen when [showReminderOnSkip] is true (automatic flow),
 *   or calls [onSnooze] immediately when false (opened from menu — user already knows where to find it).
 * - Got it (after reminder) → [onSnooze] — caller snoozes so user can return later.
 */
@Composable
fun feedbackPromptDialog(
    onSubmit: (reasons: Set<FeedbackReason>, comment: String, email: String) -> Unit,
    onClose: () -> Unit,
    onSnooze: () -> Unit,
    showReminderOnSkip: Boolean = true,
    /** `"unhappy"`, `"neutral"`, or `null` (menu-opened). Controls copy and analytics gating. */
    pathSentiment: String? = null,
) {
    val isUnhappyPath = pathSentiment == "unhappy"
    val isNeutralPath = pathSentiment == "neutral"
    val isWeakSentimentPath = isUnhappyPath || isNeutralPath
    var selectedReasons by remember { mutableStateOf(emptySet<FeedbackReason>()) }
    var comment by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var wasSubmitted by remember { mutableStateOf(false) }
    var isReminderVisible by remember { mutableStateOf(false) }

    AppComponents.scaffoldDialog(
        onDismissRequest = {},
        onCloseRequest = null,
        width = 700.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                wasSubmitted -> {
                    // ── Thank-you screen ───────────────────────────────────
                    Text(text = "🙏", style = AppTextStyles.emptyStateEmoji)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            text = stringResource("feedback.thanks.title"),
                            style = AppTextStyles.sectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource("feedback.thanks.message"),
                            style = AppTextStyles.bodySecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                    // ── Cross-post invite — only for question-like reasons where a public
                    // thread actually benefits other users; skipped for pure bug reports ──
                    if (selectedReasons.any { it in FORUM_SUITABLE_REASONS }) {
                        forumNudgeCard(
                            title = null,
                            message = stringResource("feedback.thanks.forum.hint"),
                            buttonLabel = stringResource("feedback.thanks.forum.button"),
                            onClick = { openAskimoForum(pathSentiment, "thanks") },
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onClose, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Text(text = stringResource("feedback.thanks.close"), style = AppTextStyles.caption)
                        }
                    }
                }

                isReminderVisible -> {
                    // ── Skip reminder screen ───────────────────────────────
                    Text(text = "💡", style = AppTextStyles.emptyStateEmoji)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            text = stringResource("feedback.remind.title"),
                            style = AppTextStyles.sectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource("feedback.remind.message"),
                            style = AppTextStyles.bodySecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onSnooze, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Text(text = stringResource("feedback.remind.got.it"), style = AppTextStyles.caption)
                        }
                    }
                }

                else -> {
                    // ── Input screen ───────────────────────────────────────
                    Text(text = "💬", style = AppTextStyles.emptyStateEmoji)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            text = stringResource(
                                when {
                                    isUnhappyPath -> "feedback.unhappy.dialog.title"
                                    isNeutralPath -> "feedback.neutral.dialog.title"
                                    else -> "feedback.dialog.title"
                                },
                            ),
                            style = AppTextStyles.sectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource(
                                when {
                                    isUnhappyPath -> "feedback.unhappy.dialog.subtitle"
                                    isNeutralPath -> "feedback.neutral.dialog.subtitle"
                                    else -> "feedback.dialog.subtitle"
                                },
                            ),
                            style = AppTextStyles.bodySecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                    // ── Reason chips (2-column grid) ───────────────────────
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        FeedbackReason.entries.chunked(2).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                row.forEach { reason ->
                                    feedbackReasonChip(
                                        reason = reason,
                                        selected = reason in selectedReasons,
                                        onToggle = {
                                            selectedReasons = if (reason in selectedReasons) {
                                                selectedReasons - reason
                                            } else {
                                                selectedReasons + reason
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    // ── Forum nudge — shown when the selected reasons look like a question
                    // rather than an Askimo-specific bug. Doesn't block the inline form; the
                    // user can still send feedback below, this just offers a faster/public option ──
                    if (selectedReasons.any { it in FORUM_SUITABLE_REASONS }) {
                        forumNudgeCard(
                            title = stringResource("feedback.forum.hint.title"),
                            message = stringResource("feedback.forum.hint.message"),
                            buttonLabel = stringResource("feedback.forum.hint.button"),
                            onClick = { openAskimoForum(pathSentiment, "nudge") },
                        )
                    }
                    // ── Comment field — encouraged on weak-sentiment paths, optional otherwise ──
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(
                                text = stringResource(
                                    when {
                                        isUnhappyPath -> "feedback.comment.label.unhappy"
                                        isNeutralPath -> "feedback.comment.label.neutral"
                                        else -> "feedback.comment.label"
                                    },
                                ),
                                style = AppTextStyles.caption,
                            )
                        },
                        placeholder = {
                            Text(
                                text = stringResource(
                                    when {
                                        isUnhappyPath -> "feedback.comment.placeholder.unhappy"
                                        isNeutralPath -> "feedback.comment.placeholder.neutral"
                                        else -> "feedback.comment.placeholder"
                                    },
                                ),
                                style = AppTextStyles.caption,
                            )
                        },
                        supportingText = if (isWeakSentimentPath) {
                            {
                                Text(
                                    text = stringResource("feedback.comment.encourage.hint"),
                                    style = AppTextStyles.caption,
                                )
                            }
                        } else {
                            null
                        },
                        minLines = if (isWeakSentimentPath) 4 else 3,
                        maxLines = 5,
                        shape = MaterialTheme.shapes.medium,
                    )
                    // ── Optional email — skipped on the neutral path to keep the ask lightweight;
                    // it's the unhappy/direct paths where a follow-up actually matters ──
                    if (!isNeutralPath) {
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = {
                                Text(text = stringResource("feedback.email.label"), style = AppTextStyles.caption)
                            },
                            placeholder = {
                                Text(text = stringResource("feedback.email.placeholder"), style = AppTextStyles.caption)
                            },
                            supportingText = {
                                Text(
                                    text = stringResource("feedback.email.hint"),
                                    style = AppTextStyles.caption,
                                )
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                        )
                    }
                    // ── Action buttons ─────────────────────────────────────
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                Analytics.track(
                                    AnalyticsEvent.USER_FEEDBACK_SKIPPED,
                                    mapOf("sentiment" to (pathSentiment ?: "menu")),
                                )
                                if (showReminderOnSkip) isReminderVisible = true else onSnooze()
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(
                                text = stringResource("feedback.action.skip"),
                                style = AppTextStyles.caption,
                            )
                        }
                        Button(
                            onClick = {
                                if (comment.isNotBlank()) {
                                    when {
                                        isUnhappyPath -> Analytics.track(AnalyticsEvent.USER_SENTIMENT_UNHAPPY)
                                        isNeutralPath -> Analytics.track(AnalyticsEvent.USER_SENTIMENT_NEUTRAL)
                                    }
                                }
                                onSubmit(selectedReasons, comment.trim(), email.trim())
                                wasSubmitted = true
                            },

                            enabled = if (isNeutralPath) {
                                selectedReasons.isNotEmpty() || comment.isNotBlank()
                            } else {
                                (selectedReasons.isNotEmpty() || comment.isNotBlank()) &&
                                    (FeedbackReason.MISSING_FEATURE !in selectedReasons || comment.isNotBlank()) &&
                                    (FeedbackReason.OTHER !in selectedReasons || comment.isNotBlank())
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(text = stringResource("feedback.action.send"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun forumNudgeCard(
    title: String?,
    message: String,
    buttonLabel: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
        contentColor = AppColors.contentColorFor(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "🗣️", style = AppTextStyles.body)
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    if (title != null) {
                        Text(text = title, style = AppTextStyles.fieldLabel, fontWeight = FontWeight.Medium)
                    }
                    Text(text = message, style = AppTextStyles.caption)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Text(text = buttonLabel, style = AppTextStyles.caption)
                }
            }
        }
    }
}

@Composable
private fun feedbackReasonChip(
    reason: FeedbackReason,
    selected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tier = if (selected) AppColors.Elevation.SELECTED else AppColors.Elevation.RAISED
    Surface(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
            .pointerHoverIcon(PointerIcon.Hand),
        shape = MaterialTheme.shapes.medium,
        color = AppColors.surfaceColor(tier),
        contentColor = AppColors.contentColorFor(tier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(text = reason.emoji, style = AppTextStyles.body)
            Text(
                text = stringResource(reason.i18nKey),
                style = AppTextStyles.fieldLabel,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Dialog prompting users to support the project.
 * Fetches the current star count from the public API and shows social proof when loaded.
 *
 * @param onDismiss       User clicked "Got it" on the maybe-later reminder screen — caller
 *                        closes the dialog. Snoozing/analytics for the *skip itself* belong in
 *                        [onMaybeLater], since this may never fire if the user never returns
 *                        to the reminder screen (e.g. quits the app right after skipping).
 * @param onStar          User clicked "Star on GitHub"
 * @param onAlreadyStarred User clicked "Already starred ✓"
 * @param onMaybeLater    Fires immediately when the user clicks "Maybe later" on the default
 *                        screen — before the optional reminder screen is shown. Track the skip
 *                        and persist any snooze state here so it isn't lost if the user never
 *                        clicks through the reminder's "Got it" button.
 * @param showReminderOnMaybeLater Whether "Maybe later" shows the reminder screen; when false it
 *                        calls [onDismiss] right away.
 */
@Composable
fun starPromptDialog(
    onDismiss: () -> Unit,
    onStar: () -> Unit,
    onAlreadyStarred: () -> Unit,
    onMaybeLater: () -> Unit = {},
    showReminderOnMaybeLater: Boolean = true,
) {
    var starCount by remember { mutableStateOf<Int?>(null) }
    var wasThanked by remember { mutableStateOf(false) }
    var isReminderVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            starCount = StatsService.getInstance().getStats()?.stars
        }
    }

    AppComponents.scaffoldDialog(
        onDismissRequest = {},
        onCloseRequest = null,
        width = 700.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            if (wasThanked) {
                // ── Thank-you screen ───────────────────────────────────
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                ) {
                    Text(text = "🙏", style = AppTextStyles.emptyStateEmoji)
                    Text(
                        text = stringResource("star.prompt.thanks.title"),
                        style = AppTextStyles.sectionTitle,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource("star.prompt.thanks.message"),
                        style = AppTextStyles.bodySecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onAlreadyStarred, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Text(text = stringResource("star.prompt.thanks.done"), style = AppTextStyles.caption)
                    }
                }
            } else if (isReminderVisible) {
                // ── Maybe-later reminder screen ────────────────────────
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                ) {
                    Text(text = "💡", style = AppTextStyles.emptyStateEmoji)
                    Text(
                        text = stringResource("star.prompt.remind.title"),
                        style = AppTextStyles.sectionTitle,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource("star.prompt.remind.message"),
                        style = AppTextStyles.bodySecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Text(text = stringResource("star.prompt.remind.got.it"), style = AppTextStyles.caption)
                    }
                }
            } else {
                // ── Default screen ─────────────────────────────────────
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(
                        text = stringResource("star.prompt.title"),
                        style = AppTextStyles.sectionTitle,
                    )
                    Text(
                        text = stringResource("star.prompt.message"),
                        style = AppTextStyles.bodySecondary,
                    )
                    val count = starCount
                    if (count != null) {
                        Text(
                            text = stringResource("star.prompt.social.proof", count),
                            style = AppTextStyles.fieldLabel,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                ) {
                    supportActionCard(
                        icon = Icons.Default.Star,
                        iconTint = Color(0xFFFFC107),
                        label = stringResource("star.prompt.star.button"),
                        description = stringResource("star.prompt.star.description"),
                        onClick = {
                            onStar()
                            wasThanked = true
                        },
                        modifier = Modifier.weight(1f),
                    )
                    shareActionCard(
                        onShared = { wasThanked = true },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onAlreadyStarred, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Text(
                            text = stringResource("star.prompt.already.starred"),
                            style = AppTextStyles.caption,
                        )
                    }
                    TextButton(
                        onClick = {
                            onMaybeLater()
                            if (showReminderOnMaybeLater) isReminderVisible = true else onDismiss()
                        },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(
                            text = stringResource("star.prompt.maybe.later"),
                            style = AppTextStyles.caption,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Milestone-triggered ask for engaged users who already responded positively to
 * [starPromptDialog] (starred or clicked "Already starred ✓") — asks them to *share*
 * instead of re-showing the star card, which would be a dead end for someone who already
 * starred. Fired independently via [io.askimo.ui.common.preferences.AccountPreferences.shouldShowSharePrompt],
 * gated on a much higher message-count threshold so it specifically reaches heavy users
 * rather than firing back-to-back with the initial ask.
 *
 * @param onDismiss User clicked "Got it" on the maybe-later reminder screen — caller closes
 *                  the dialog. Snoozing/analytics for the *skip itself* belong in [onMaybeLater],
 *                  since this may never fire if the user never returns to the reminder screen.
 * @param onShared  User picked a share target from the dropdown — fires once; caller should
 *                  track the acceptance analytics event and mark the prompt permanently done.
 * @param onClose   User clicked "Done" on the post-share thank-you screen — just closes the
 *                  dialog. Kept separate from [onShared] so the accepted analytics event and
 *                  permanent-dismiss state aren't recorded a second time.
 * @param onMaybeLater Fires immediately when the user clicks "Maybe later" on the default
 *                  screen — before the optional reminder screen is shown. Track the skip and
 *                  persist any snooze state here so it isn't lost if the user never clicks
 *                  through the reminder's "Got it" button.
 * @param showReminderOnMaybeLater Whether "Maybe later" shows the reminder screen; when false it
 *                  calls [onDismiss] right away.
 */
@Composable
fun sharePromptDialog(
    onDismiss: () -> Unit,
    onShared: () -> Unit,
    onClose: () -> Unit,
    onMaybeLater: () -> Unit = {},
    showReminderOnMaybeLater: Boolean = true,
) {
    var wasThanked by remember { mutableStateOf(false) }
    var isReminderVisible by remember { mutableStateOf(false) }

    AppComponents.scaffoldDialog(
        onDismissRequest = {},
        onCloseRequest = null,
        width = 480.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                wasThanked -> {
                    // ── Thank-you screen ───────────────────────────────────
                    Text(text = "🙏", style = AppTextStyles.emptyStateEmoji)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            text = stringResource("star.prompt.thanks.title"),
                            style = AppTextStyles.sectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource("star.prompt.thanks.message"),
                            style = AppTextStyles.bodySecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onClose, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Text(text = stringResource("star.prompt.thanks.done"), style = AppTextStyles.caption)
                        }
                    }
                }

                isReminderVisible -> {
                    // ── Maybe-later reminder screen ────────────────────────
                    Text(text = "💡", style = AppTextStyles.emptyStateEmoji)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            text = stringResource("share.prompt.remind.title"),
                            style = AppTextStyles.sectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource("share.prompt.remind.message"),
                            style = AppTextStyles.bodySecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Text(text = stringResource("star.prompt.remind.got.it"), style = AppTextStyles.caption)
                        }
                    }
                }

                else -> {
                    // ── Default screen ─────────────────────────────────────
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            text = stringResource("share.prompt.title"),
                            style = AppTextStyles.sectionTitle,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource("share.prompt.message"),
                            style = AppTextStyles.bodySecondary,
                            textAlign = TextAlign.Center,
                        )
                    }

                    shareActionCard(
                        onShared = {
                            onShared()
                            wasThanked = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = {
                                onMaybeLater()
                                if (showReminderOnMaybeLater) isReminderVisible = true else onDismiss()
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Text(
                                text = stringResource("star.prompt.maybe.later"),
                                style = AppTextStyles.caption,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun shareActionCard(
    onShared: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var isMenuVisible by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        AppComponents.clickableCard(
            onClick = { isMenuVisible = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(Spacing.large),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = Color(0xFF1DA1F2),
                )
                Text(
                    text = stringResource("star.prompt.share.button"),
                    style = AppTextStyles.groupTitle,
                )
                Text(
                    text = stringResource("star.prompt.share.description"),
                    style = AppTextStyles.caption,
                )
            }
        }

        AppComponents.dropdownMenu(
            expanded = isMenuVisible,
            onDismissRequest = { isMenuVisible = false },
        ) {
            ShareTarget.entries.forEach { target ->
                DropdownMenuItem(
                    text = { Text(ShareUtils.labelFor(target)) },
                    onClick = {
                        isMenuVisible = false
                        ShareUtils.share(target)
                        onShared()
                    },
                    colors = AppColors.menuItemColors(),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }
    }
}

@Composable
private fun supportActionCard(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppComponents.clickableCard(onClick = onClick, modifier = modifier) {
        Column(
            modifier = Modifier.padding(Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = iconTint,
            )
            Text(
                text = label,
                style = AppTextStyles.groupTitle,
            )
            Text(
                text = description,
                style = AppTextStyles.caption,
            )
        }
    }
}
