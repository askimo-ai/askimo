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

/**
 * Flags a `DropdownMenuItem` placed in a raw Material popup, where its label keeps Material's `labelLarge` (14sp)
 * while every menu of the app uses `AppTextStyles.menuItem` (11sp). The app's `dropdownMenu` and `anchoredPopup`
 * apply the menu size, as does `appMenuTheme`.
 *
 * Flagged: `DropdownMenuItem` or `themedDropdownMenuItem` inside a raw `DropdownMenu` or a raw `Popup`, within the
 * same function, with no `dropdownMenu`, `anchoredPopup` or `appMenuTheme` around it.
 *
 * **Wrong:** `DropdownMenu(expanded, onDismiss) { DropdownMenuItem(text = { Text("Open") }, onClick = open) }`
 *
 * **Correct:** `AppComponents.dropdownMenu(expanded, onDismiss) { DropdownMenuItem(…) }`
 *
 * An item in a function of its own, called from a menu, is not flagged: its container is not visible here.
 */
class UnthemedMenuItems(config: Config = Config.empty) :
    Rule(
        config,
        "A menu item must be in `dropdownMenu` or `anchoredPopup`, not a raw `DropdownMenu` or `Popup`, " +
            "so it gets the menu text size.",
    ) {

    private companion object {
        val MENU_ITEMS = setOf("DropdownMenuItem", "themedDropdownMenuItem")
        val THEMED_CONTAINERS = setOf("dropdownMenu", "anchoredPopup", "appMenuTheme")
        val RAW_CONTAINERS = setOf("DropdownMenu", "Popup")
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)

        val item = expression.calleeExpression?.text ?: return
        if (item !in MENU_ITEMS) return
        val container = unthemedContainer(expression) ?: return
        report(
            Finding(
                entity = Entity.from(expression),
                message = "`$item` in a raw `$container` is sized by Material (14sp), not the menu text size. " +
                    "Use `AppComponents.dropdownMenu` or `AppComponents.anchoredPopup`.",
            ),
        )
    }

    /** The nearest raw container around [call] when no themed container surrounds it, or null. */
    private fun unthemedContainer(call: KtCallExpression): String? {
        val containers = generateSequence<PsiElement>(call.parent) { it.parent }
            .takeWhile { it !is KtNamedFunction && it !is KtClassOrObject }
            .filterIsInstance<KtCallExpression>()
            .mapNotNull { it.calleeExpression?.text }
            .toList()
        if (containers.any { it in THEMED_CONTAINERS }) return null
        return containers.firstOrNull { it in RAW_CONTAINERS }
    }
}
