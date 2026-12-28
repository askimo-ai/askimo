/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NullKeyTriggeredEffectTest {

    private val rule = NullKeyTriggeredEffect()

    private fun lintEffect(body: String) = rule.lint(
        """
        import androidx.compose.runtime.Composable
        import androidx.compose.runtime.LaunchedEffect

        @Composable
        fun Screen(state: State, items: List<String>?, isOpen: Boolean) {
        ${body.prependIndent("    ")}
        }
        """.trimIndent(),
    )

    // ── should flag ──────────────────────────────────────────────────────────

    @Test
    fun `flags an if that loads when its key is null`() {
        val findings = lintEffect("LaunchedEffect(items) { if (items == null) load() }")
        assertEquals(1, findings.size)
        assertTrue(findings.single().message.contains("`items`"))
    }

    @Test
    fun `flags a qualified key and null on the left`() {
        assertEquals(1, lintEffect("LaunchedEffect(state.stashes) { if (null == state.stashes) state.loadStashList() }").size)
    }

    @Test
    fun `flags a null check joined with other conditions`() {
        assertEquals(1, lintEffect("LaunchedEffect(isOpen, state.branches) { if (isOpen && (state.branches == null)) state.loadBranches() }").size)
    }

    @Test
    fun `flags a when branch on a null key`() {
        assertEquals(1, lintEffect("LaunchedEffect(items) { when (items) { null -> load(); else -> Unit } }").size)
        assertEquals(1, lintEffect("LaunchedEffect(items) { when { items == null -> load() } }").size)
    }

    @Test
    fun `flags a block that does work before leaving`() {
        assertEquals(1, lintEffect("LaunchedEffect(items) { if (items == null) { clear(); return@LaunchedEffect } }").size)
    }

    @Test
    fun `flags named keys`() {
        assertEquals(1, lintEffect("LaunchedEffect(key1 = items) { if (items == null) load() }").size)
    }

    // ── should NOT flag ──────────────────────────────────────────────────────

    @Test
    fun `does not flag a guard that leaves when the key is null`() {
        assertTrue(lintEffect("LaunchedEffect(items) { if (items == null) return@LaunchedEffect\n show(items) }").isEmpty())
        assertTrue(lintEffect("LaunchedEffect(items) { when (items) { null -> return@LaunchedEffect; else -> show(items) } }").isEmpty())
    }

    @Test
    fun `does not flag a not-null check`() {
        assertTrue(lintEffect("LaunchedEffect(items) { if (items != null) show(items) }").isEmpty())
    }

    @Test
    fun `does not flag a null check of a value that is not a key`() {
        assertTrue(lintEffect("LaunchedEffect(isOpen) { if (isOpen && state.branches == null) state.loadBranches() }").isEmpty())
    }

    @Test
    fun `does not flag a key that is itself an expression`() {
        assertTrue(lintEffect("LaunchedEffect(items != null) { if (items == null) clear() }").isEmpty())
    }

    @Test
    fun `does not flag an effect that only declares interest`() {
        assertTrue(lintEffect("LaunchedEffect(state) { state.loadStashList() }").isEmpty())
    }

    @Test
    fun `does not flag a null check outside a condition`() {
        assertTrue(lintEffect("LaunchedEffect(items) { isEmpty = items == null }").isEmpty())
    }
}
