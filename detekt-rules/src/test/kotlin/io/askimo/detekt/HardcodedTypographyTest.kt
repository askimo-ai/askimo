/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HardcodedTypographyTest {

    private val rule = HardcodedTypography()

    @Test
    fun `flags generic font families`() {
        val findings = rule.lint(
            """
            fun caller() {
                Text("x", fontFamily = FontFamily.Monospace)
                Text("y", fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
            }
            """.trimIndent(),
        )
        assertEquals(2, findings.size)
    }

    @Test
    fun `flags FontFamily constructor`() {
        val findings = rule.lint(
            """
            fun caller() {
                val family = FontFamily("Fira Code")
            }
            """.trimIndent(),
        )
        assertEquals(1, findings.size)
    }

    @Test
    fun `flags sp literals and computed sp sizes`() {
        val findings = rule.lint(
            """
            fun caller(scale: Float) {
                Text("a", fontSize = 12.sp)
                Text("b", fontSize = 0.5.sp)
                Text("c", fontSize = (10 * scale).sp)
            }
            """.trimIndent(),
        )
        assertEquals(3, findings.size)
    }

    @Test
    fun `flags MaterialTheme typography once per access`() {
        val findings = rule.lint(
            """
            fun caller() {
                Text("a", style = MaterialTheme.typography.bodyLarge)
            }
            """.trimIndent(),
        )
        assertEquals(1, findings.size)
    }

    @Test
    fun `ignores imports`() {
        val findings = rule.lint(
            """
            import androidx.compose.ui.unit.sp
            import androidx.compose.ui.text.font.FontFamily.Companion.Monospace

            fun caller() = Unit
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `ignores theme roles, relative sizes and other color or shape slots`() {
        val findings = rule.lint(
            """
            fun caller() {
                Text("a", style = AppTextStyles.code)
                Text("b", style = AppTextStyles.body.copy(fontSize = AppTextStyles.body.fontSize * 0.8f))
                val c = MaterialTheme.colorScheme.primary
                val shape = MaterialTheme.shapes.small
                val s = SpanStyle(fontSize = 0.75.em)
            }
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `respects Suppress`() {
        val findings = rule.lint(
            """
            @Suppress("HardcodedTypography")
            fun highlight(family: FontFamily = FontFamily.Monospace) = Unit
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }
}
