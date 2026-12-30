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
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtNameReferenceExpression

/**
 * Flags font families, font sizes and Material typography slots named outside the theme
 * package. All text must take its style from `AppTextStyles` so font size, UI font and code
 * font settings apply everywhere.
 *
 * Flagged:
 * - `FontFamily.Monospace` (and `Serif`, `SansSerif`, `Cursive`, `Default`) and `FontFamily(...)`
 * - `.sp` sizes such as `12.sp`
 * - `MaterialTheme.typography`
 *
 * **Wrong:** `Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp)`
 *
 * **Correct:** `Text(text, style = AppTextStyles.code)`
 *
 * The theme package is excluded in `detekt.yml`. Elsewhere, use `@Suppress("HardcodedTypography")`
 * with a comment stating why the theme cannot express the style.
 */
class HardcodedTypography(config: Config = Config.empty) :
    Rule(
        config,
        "Fonts and text sizes must come from `AppTextStyles`, not from `FontFamily`, `.sp` " +
            "or `MaterialTheme.typography` directly.",
    ) {

    private companion object {
        val GENERIC_FAMILIES = setOf("Monospace", "Serif", "SansSerif", "Cursive", "Default")
        const val FONT_FAMILY = "FontFamily"
        const val MATERIAL_THEME = "MaterialTheme"
    }

    // Imports are dot-qualified too (`import androidx.compose.ui.unit.sp`); skip them.
    override fun visitImportDirective(importDirective: KtImportDirective) = Unit

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)

        val receiver = expression.receiverExpression.text
        val selector = (expression.selectorExpression as? KtNameReferenceExpression)?.getReferencedName() ?: return

        when {
            (receiver == FONT_FAMILY || receiver.endsWith(".$FONT_FAMILY")) && selector in GENERIC_FAMILIES ->
                flag(expression, "`$receiver.$selector` bypasses the user's font settings. Use `AppTextStyles`.")

            selector == "sp" ->
                flag(expression, "`${expression.text}` is a hardcoded text size. Use an `AppTextStyles` role.")

            selector == "typography" && (receiver == MATERIAL_THEME || receiver.endsWith(".$MATERIAL_THEME")) ->
                flag(expression, "`MaterialTheme.typography` must only be read inside the theme package. Use `AppTextStyles`.")
        }
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)

        if (expression.calleeExpression?.text == FONT_FAMILY) {
            flag(expression, "`FontFamily(...)` bypasses the user's font settings. Use `AppTextStyles`.")
        }
    }

    private fun flag(element: KtElement, message: String) {
        report(Finding(entity = Entity.from(element), message = message))
    }
}
