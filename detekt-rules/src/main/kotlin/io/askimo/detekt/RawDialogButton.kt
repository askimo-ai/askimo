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
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtValueArgument

internal val materialButtonNames = setOf("TextButton", "Button", "OutlinedButton", "FilledTonalButton", "ElevatedButton")

/**
 * Flags Material buttons placed in a dialog's `confirmButton` or `dismissButton` slot. Dialog actions use the
 * theme's buttons from `Buttons.kt`, so every dialog looks the same: `primaryButton` for the main action,
 * `secondaryButton` for Cancel, Close or Back, and `dangerButton` for a destructive one.
 *
 * Flagged: `TextButton`, `Button`, `OutlinedButton`, `FilledTonalButton` and `ElevatedButton` anywhere in the
 * lambda passed as `confirmButton = { … }` or `dismissButton = { … }`, also inside a `Row` or an `if` there.
 *
 * **Wrong:** `confirmButton = { TextButton(onClick = create) { Text("Create") } }`
 *
 * **Correct:** `confirmButton = { primaryButton(onClick = create) { Text("Create") } }`
 *
 * Buttons elsewhere, such as a list row's inline action, are not flagged.
 */
class RawDialogButton(config: Config = Config.empty) :
    Rule(
        config,
        "Dialog buttons must be `primaryButton`, `secondaryButton` or `dangerButton` from `Buttons.kt`, " +
            "not Material buttons, so they follow the theme.",
    ) {

    private companion object {
        val DIALOG_SLOTS = setOf("confirmButton", "dismissButton")
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)

        val button = expression.calleeExpression?.text ?: return
        if (button !in materialButtonNames) return
        val slot = dialogSlot(expression) ?: return
        report(
            Finding(
                entity = Entity.from(expression),
                message = "`$button` in `$slot` does not follow the theme. Use `primaryButton`, `secondaryButton` " +
                    "or `dangerButton` from `Buttons.kt`.",
            ),
        )
    }

    /** The dialog slot whose lambda holds [call], looking out to the enclosing function or class. */
    private fun dialogSlot(call: KtCallExpression): String? = generateSequence<PsiElement>(call.parent) { it.parent }
        .takeWhile { it !is KtNamedFunction && it !is KtClassOrObject }
        .filterIsInstance<KtValueArgument>()
        .mapNotNull { argument -> argument.getArgumentName()?.run { asName.asString() } }
        .firstOrNull { it in DIALOG_SLOTS }
}
