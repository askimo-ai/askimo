/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesignDocReferenceTest {

    private val rule = DesignDocReference()

    @Test
    fun `flags rule numbers in KDoc, line comments and block comments, once per comment`() {
        val findings = rule.lint(
            """
            /** Pushes the branch (R16); writes wait for each other (R11). */
            fun push() {
                // One write at a time (R11).
                /* Besides R11, a branch is needed. */
                val x = 1
            }
            """.trimIndent(),
        )
        assertEquals(3, findings.size)
        assertTrue(
            findings.any {
                it.message == "Refers to the private design docs by number (`R16`, `R11`), which readers of the code can't see. Say what it requires instead."
            },
        )
    }

    @Test
    fun `flags the KDoc of properties and classes too`() {
        val findings = rule.lint(
            """
            /** The Delete Branch dialog (R23). */
            class Dialog {
                /** Open while set (§4.7). */
                val request: String? = null
            }
            """.trimIndent(),
        )
        assertEquals(2, findings.size)
    }

    @Test
    fun `flags design doc section numbers but not a public spec's`() {
        val findings = rule.lint(
            """
            // The patch only fills what the prompt keeps (§5.5).
            fun a() = Unit

            // Follows CommonMark §4.5: a fence closes with the same character.
            fun b() = Unit

            // Retries as RFC 9110 §15 allows.
            fun c() = Unit
            """.trimIndent(),
        )
        assertEquals(1, findings.size)
        assertTrue(findings.single().message.contains("(`§5.5`)"))
    }

    @Test
    fun `ignores code, string literals and words that only contain an R and digits`() {
        val findings = rule.lint(
            """
            val R1 = "D --> R1"
            val status = "2 RM N... 100644 R90 new.kt"

            // The R2D2 droid and the HR11 form stay as they are.
            fun caller() = Unit
            """.trimIndent(),
        )
        assertTrue(findings.isEmpty())
    }
}
