/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SingleLineTextFieldKeyEventTest {

    private val rule = SingleLineTextFieldKeyEvent()

    @Test
    fun `flags onKeyEvent on single-line text fields`() {
        val findings = rule.lint(
            """
            fun caller() {
                OutlinedTextField(
                    value = query,
                    onValueChange = {},
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().onKeyEvent { event -> onKey(event.key) },
                )
                TextField(value = query, onValueChange = {}, singleLine = true, modifier = Modifier.onKeyEvent { false })
                BasicTextField(
                    state = state,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.padding(4.dp).onKeyEvent { false },
                )
            }
            """.trimIndent(),
        )
        assertEquals(3, findings.size)
    }

    @Test
    fun `ignores preview handlers, multi-line fields and modifiers of other composables`() {
        val findings = rule.lint(
            """
            fun caller() {
                OutlinedTextField(
                    value = query,
                    onValueChange = {},
                    singleLine = true,
                    modifier = Modifier.onImeAwarePreviewKeyEvent(query.composition) { event -> onKey(event.key) },
                )
                OutlinedTextField(value = draft, onValueChange = {}, modifier = Modifier.onKeyEvent { false })
                TextField(value = draft, onValueChange = {}, singleLine = false, modifier = Modifier.onKeyEvent { false })
                Box(modifier = Modifier.onKeyEvent { false }) {
                    OutlinedTextField(value = query, onValueChange = {}, singleLine = true)
                }
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }
}
