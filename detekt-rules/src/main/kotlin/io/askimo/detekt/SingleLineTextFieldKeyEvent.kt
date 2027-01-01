/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Flags `onKeyEvent` on a single-line text field. The field handles a key before `onKeyEvent` sees it, and it
 * uses Up and Down to move its cursor, so an `onKeyEvent` that moves a list selection never runs. Handle keys
 * with `onImeAwarePreviewKeyEvent`, which runs before the field and lets keys through during an IME
 * composition, and act on `KeyEventType.KeyDown`.
 *
 * Flagged: `onKeyEvent` in the `modifier` argument of a `TextField`, `OutlinedTextField` or `BasicTextField`
 * that has `singleLine = true` or `lineLimits = TextFieldLineLimits.SingleLine`.
 *
 * **Wrong:** `OutlinedTextField(value, onValueChange, singleLine = true, modifier = Modifier.onKeyEvent { … })`
 *
 * **Correct:** `OutlinedTextField(…, modifier = Modifier.onImeAwarePreviewKeyEvent(value.composition) { … })`
 *
 * A modifier built in a variable, or a handler on a parent of the field, is not flagged.
 */
class SingleLineTextFieldKeyEvent(config: Config = Config.empty) :
    Rule(
        config,
        "Handle the keys of a single-line text field with `onImeAwarePreviewKeyEvent`, not `onKeyEvent`, " +
            "which never sees the keys the field uses, such as Up and Down.",
    ) {

    private companion object {
        val TEXT_FIELDS = setOf("TextField", "OutlinedTextField", "BasicTextField")
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)

        val field = expression.calleeExpression?.text ?: return
        if (field !in TEXT_FIELDS || !expression.isSingleLine()) return
        val modifier = expression.argument("modifier")?.getArgumentExpression() ?: return
        modifier.collectDescendantsOfType<KtCallExpression> { it.calleeExpression?.text == "onKeyEvent" }
            .forEach { handler ->
                report(
                    Finding(
                        entity = Entity.from(handler),
                        message = "`onKeyEvent` on a single-line `$field` never sees Up and Down: the field " +
                            "uses them first. Use `onImeAwarePreviewKeyEvent(value.composition)` and act on " +
                            "`KeyEventType.KeyDown`.",
                    ),
                )
            }
    }

    private fun KtCallExpression.isSingleLine(): Boolean {
        val singleLine = argument("singleLine")?.getArgumentExpression()?.text
        val lineLimits = argument("lineLimits")?.getArgumentExpression()?.text.orEmpty()
        return singleLine == "true" || lineLimits.endsWith("SingleLine")
    }

    private fun KtCallExpression.argument(name: String): KtValueArgument? = valueArguments.firstOrNull { it.getArgumentName()?.text == name }
}
