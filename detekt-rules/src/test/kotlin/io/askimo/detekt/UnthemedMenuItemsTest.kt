/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UnthemedMenuItemsTest {

    private val rule = UnthemedMenuItems()

    @Test
    fun `flags menu items in raw popups`() {
        val findings = rule.lint(
            """
            fun caller() {
                DropdownMenu(expanded = true, onDismissRequest = {}) {
                    Column {
                        DropdownMenuItem(text = { Text("Open") }, onClick = {})
                        AppComponents.themedDropdownMenuItem(text = { Text("Close") }, onClick = {})
                    }
                }
                Popup { DropdownMenuItem(text = { Text("Open") }, onClick = {}) }
            }
            """.trimIndent(),
        )
        assertEquals(3, findings.size)
    }

    @Test
    fun `ignores menu items in a themed menu`() {
        val findings = rule.lint(
            """
            fun caller() {
                AppComponents.anchoredPopup(positionProvider = p, onDismissRequest = {}) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = {})
                }
                AppComponents.dropdownMenu(expanded = true, onDismissRequest = {}) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = {})
                }
                appMenuTheme {
                    DropdownMenu(expanded = true, onDismissRequest = {}) {
                        DropdownMenuItem(text = { Text("Open") }, onClick = {})
                    }
                }
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `ignores an item in a function of its own and other popup content`() {
        val findings = rule.lint(
            """
            @Composable
            fun labelsMenuItem() {
                DropdownMenuItem(text = { Text("Labels") }, onClick = {})
            }

            fun caller() {
                AppComponents.anchoredPopup(positionProvider = p, onDismissRequest = {}) {
                    OutlinedTextField(value = "", onValueChange = {})
                    primaryButton(onClick = {}) { Text("Save") }
                }
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }
}
