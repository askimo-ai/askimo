/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import com.intellij.psi.PsiElement
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtBreakExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtContainerNode
import org.jetbrains.kotlin.psi.KtContinueExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtWhenConditionWithExpression
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Flags a `LaunchedEffect` that does its work when one of its own keys is `null`, such as
 * `LaunchedEffect(items) { if (items == null) load() }`.
 *
 * An effect restarts only when a key differs from the value it had at the last composition. When the
 * state goes `null → loaded → null` between two frames, for example after two refreshes close together,
 * Compose sees `null` both times, the effect does not restart and the load never happens: the view stays
 * loading forever. The same goes for any value that comes back, not only `null`.
 *
 * Guards such as `if (items == null) return@LaunchedEffect` are not flagged: they skip the work instead of
 * doing it.
 *
 * **Wrong:**
 * ```kotlin
 * LaunchedEffect(state.stashes) { if (state.stashes == null) state.loadStashList() }
 * ```
 *
 * **Correct:** the owner of the state reloads it when it drops it, and the view only declares interest.
 * ```kotlin
 * LaunchedEffect(state) { state.loadStashList() } // the state reloads the list on each refresh from now on
 * ```
 * Or key the effect on a value that only goes up, such as a version counter.
 */
class NullKeyTriggeredEffect(config: Config = Config.empty) :
    Rule(
        config,
        "A `LaunchedEffect` does its work when one of its keys is null. Compose may skip the values in " +
            "between (null → loaded → null in one frame), so the effect does not restart and the work is " +
            "lost. Let the owner of the state reload it, or key the effect on a counter that only goes up.",
    ) {

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (expression.calleeExpression?.text != "LaunchedEffect") return

        val keys = expression.valueArguments
            .filterNot { it is KtLambdaArgument || it.getArgumentExpression() is KtLambdaExpression }
            .mapNotNull { it.getArgumentExpression()?.normalizedText() }
            .toSet()
        if (keys.isEmpty()) return
        val block = expression.lambdaArguments.firstOrNull()?.getLambdaExpression()?.bodyExpression
            ?: (expression.valueArguments.lastOrNull()?.getArgumentExpression() as? KtLambdaExpression)?.bodyExpression
            ?: return

        val comparisons = block.collectDescendantsOfType<KtBinaryExpression>()
            .mapNotNull { comparison -> comparison.nullCheckedKey(keys)?.takeIf { comparison.triggersWork() } }
        val subjects = block.collectDescendantsOfType<KtWhenExpression>()
            .mapNotNull { whenExpression -> whenExpression.nullBranchSubject(keys) }
        val key = (comparisons + subjects).firstOrNull() ?: return
        report(
            Finding(
                entity = Entity.from(expression),
                message = "`LaunchedEffect` runs its work when its key `$key` is null. If the value goes " +
                    "null → loaded → null between two frames, the key looks unchanged and the work never " +
                    "runs. Let the owner of the state reload it, or key the effect on a counter that only goes up.",
            ),
        )
    }

    /** The key that this `key == null` (or `null == key`) compares, if any. */
    private fun KtBinaryExpression.nullCheckedKey(keys: Set<String>): String? {
        val token = operationToken
        if (token != KtTokens.EQEQ && token != KtTokens.EQEQEQ) return null
        val leftText = left?.normalizedText()
        val rightText = right?.normalizedText()
        return when {
            rightText == "null" && leftText in keys -> leftText
            leftText == "null" && rightText in keys -> rightText
            else -> null
        }
    }

    /**
     * Whether this null check decides to do work: it is the condition of an `if` or a `when` branch, possibly
     * joined with `&&` or `||`, and that branch does more than leave.
     */
    private fun KtBinaryExpression.triggersWork(): Boolean {
        var node: PsiElement = this
        var parent = node.parent
        while (parent is KtParenthesizedExpression || parent.isLogicalJoin()) {
            node = parent
            parent = node.parent
        }
        return when (parent) {
            is KtContainerNode -> {
                val ifExpression = parent.parent as? KtIfExpression
                ifExpression != null && ifExpression.condition == node && !ifExpression.then.isOnlyLeaving()
            }

            is KtWhenConditionWithExpression -> {
                val entry = parent.parent as? KtWhenEntry
                entry != null && !entry.expression.isOnlyLeaving()
            }

            else -> false
        }
    }

    /** The subject of `when (key) { null -> … }` when that branch does more than leave. */
    private fun KtWhenExpression.nullBranchSubject(keys: Set<String>): String? {
        val subject = subjectExpression?.run { normalizedText().takeIf { it in keys } } ?: return null
        val hasNullBranch = entries.any { entry ->
            entry.conditions.any { (it as? KtWhenConditionWithExpression)?.expression?.text == "null" } &&
                !entry.expression.isOnlyLeaving()
        }
        return subject.takeIf { hasNullBranch }
    }

    private fun PsiElement?.isLogicalJoin(): Boolean {
        val binary = this as? KtBinaryExpression ?: return false
        return binary.operationToken == KtTokens.ANDAND || binary.operationToken == KtTokens.OROR
    }

    private fun KtExpression?.isOnlyLeaving(): Boolean = when (this) {
        is KtReturnExpression, is KtBreakExpression, is KtContinueExpression, is KtThrowExpression -> true
        is KtBlockExpression -> statements.singleOrNull().isOnlyLeaving()
        else -> false
    }

    private fun KtElement.normalizedText(): String = text.filterNot { it.isWhitespace() }
}
