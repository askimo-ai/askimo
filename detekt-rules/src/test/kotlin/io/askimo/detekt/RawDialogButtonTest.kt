/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RawDialogButtonTest {

    private val rule = RawDialogButton()

    @Test
    fun `flags Material buttons in the confirm and dismiss slots`() {
        val findings = rule.lint(
            """
            fun caller() {
                AppComponents.alertDialog(
                    onDismissRequest = {},
                    confirmButton = { TextButton(onClick = {}) { Text("Create") } },
                    dismissButton = { OutlinedButton(onClick = {}) { Text("Cancel") } },
                )
                AlertDialog(
                    onDismissRequest = {},
                    confirmButton = { Button(onClick = {}) { Text("OK") } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = {}) { Text("Cancel") } },
                )
            }
            """.trimIndent(),
        )
        assertEquals(4, findings.size)
    }

    @Test
    fun `flags buttons nested in a Row or an if inside the slot`() {
        val findings = rule.lint(
            """
            fun caller(isDeleting: Boolean) {
                dialog(
                    confirmButton = {
                        if (isDeleting) {
                            Row { TextButton(onClick = {}) { Text("Cancel") }; Button(onClick = {}) { Text("Delete") } }
                        } else {
                            FilledTonalButton(onClick = {}) { Text("Save") }
                        }
                    },
                )
            }
            """.trimIndent(),
        )
        assertEquals(3, findings.size)
    }

    @Test
    fun `ignores the theme buttons and Material buttons outside the slots`() {
        val findings = rule.lint(
            """
            fun caller() {
                dialog(
                    text = { Row { Text("stash@{0}"); TextButton(onClick = {}) { Text("Apply") } } },
                    confirmButton = { primaryButton(onClick = {}) { Text("Create") } },
                    dismissButton = { secondaryButton(onClick = {}) { Text("Cancel") } },
                )
                TextButton(onClick = {}) { Text("Retry") }
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `stops at a function declared inside the slot`() {
        val findings = rule.lint(
            """
            fun caller() {
                dialog(
                    confirmButton = {
                        fun helper() = TextButton(onClick = {}) { Text("x") }
                        dangerButton(onClick = {}) { Text("Drop") }
                    },
                )
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `respects Suppress`() {
        val findings = rule.lint(
            """
            @Suppress("RawDialogButton")
            fun caller() {
                dialog(confirmButton = { TextButton(onClick = {}) { Text("OK") } })
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }
}
