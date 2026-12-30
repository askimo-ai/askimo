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
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList

private val layouts = setOf("Row", "Column", "Box", "FlowRow", "FlowColumn", "BoxWithConstraints")
private val buttons = materialButtonNames + setOf("primaryButton", "secondaryButton", "dangerButton")
private val dialogs = setOf("alertDialog", "scaffoldDialog", "scaffoldDialogLazyColumn", "scaffoldDialogFixedBody")
private val subtitleStyles = setOf("AppTextStyles.caption", "AppTextStyles.hint", "AppTextStyles.bodySecondary")

private fun KtValueArgument.name(): String? = getArgumentName()?.run { asName.asString() }

/** Walk through layouts, but not callbacks, nested controls, or a helper's own implementation. */
private fun KtCallExpression.slotOwner(slot: String): String? {
    val lambdas = generateSequence<PsiElement>(parent) { it.parent }
        .takeWhile { it !is KtNamedFunction && it !is KtClassOrObject }
        .filterIsInstance<KtLambdaExpression>()
    for (lambda in lambdas) {
        val argument = lambda.parent as? KtValueArgument ?: return null
        val container = argument.parent
        val owner = if (container is KtValueArgumentList) container.parent else container
        val name = (owner as? KtCallExpression)?.calleeExpression?.text ?: return null
        val argumentName = if (argument is KtLambdaArgument) "content" else argument.name()
        if (name in layouts && argumentName == "content") continue
        return name.takeIf { argumentName == slot }
    }
    return null
}

private fun KtCallExpression.typographyOverride(): KtValueArgument? {
    if (calleeExpression?.text != "Text") return null
    return valueArguments.firstOrNull { it.name() == "fontSize" }
        ?: valueArguments.firstOrNull { it.name() == "style" }
}

/** Standard action labels inherit the button's typography. Inline links are not Material buttons. */
class ButtonLabelTypography(config: Config = Config.empty) : Rule(config, "Let the button supply its label's typography.") {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val argument = expression.typographyOverride() ?: return
        val button = expression.slotOwner("content") ?: return
        if (button !in buttons) return
        report(
            Finding(
                entity = Entity.from(argument),
                message = "Use `Text(label)` in `$button` without `style` or `fontSize` to inherit the button's typography.",
            ),
        )
    }
}

/** Shared dialogs supply their headline style. A separate subtitle may use a supporting text style. */
class DialogTitleTypography(config: Config = Config.empty) : Rule(config, "Let the shared dialog supply its title's typography.") {
    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val argument = expression.typographyOverride() ?: return
        val dialog = expression.slotOwner("title") ?: return
        if (dialog !in dialogs || expression.isSubtitle(argument)) return
        report(
            Finding(
                entity = Entity.from(argument),
                message = "Use `Text(title)` in `$dialog`. Its title slot already provides `AppTextStyles.dialogTitle`.",
            ),
        )
    }

    private fun KtCallExpression.isSubtitle(argument: KtValueArgument): Boolean {
        if (argument.name() != "style" || argument.getArgumentExpression()?.text !in subtitleStyles) return false
        // The subtitle may be conditional. Look for a preceding headline in the same layout, not in another branch.
        return generateSequence<PsiElement>(this) { it.parent }
            .takeWhile { it !is KtLambdaExpression }
            .filterIsInstance<KtBlockExpression>()
            .any { block ->
                block.statements.takeWhile { it.textRange.endOffset <= textOffset }.any { statement ->
                    val call = (statement as? KtDotQualifiedExpression)?.selectorExpression ?: statement
                    call is KtCallExpression && call.calleeExpression?.text == "Text"
                }
            }
    }
}
