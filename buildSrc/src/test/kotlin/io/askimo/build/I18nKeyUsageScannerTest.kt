/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.build

import kotlin.test.Test
import kotlin.test.assertEquals

class I18nKeyUsageScannerTest {
    private fun scan(
        source: String,
        vararg keys: String,
    ) = I18nKeyUsageScanner(keys.toSet()).keysUsedIn(source)

    @Test
    fun `finds a camelCase key passed as an argument instead of to stringResource`() {
        val source =
            """
            enum class Section(val labelKey: String) {
                LOCAL("agents.workspace.gitRepo.branches.local"),
            }
            """.trimIndent()

        assertEquals(
            setOf("agents.workspace.gitRepo.branches.local"),
            scan(source, "agents.workspace.gitRepo.branches.local", "agents.workspace.gitRepo.branches.remote"),
        )
    }

    @Test
    fun `ignores keys in comments and is not thrown off by quote characters`() {
        val source =
            """
            // stringResource("in.line.comment")
            /* stringResource("in.block.comment") /* nested */ "still.comment" */
            val quote = '"'
            val apostrophe = '\''
            val label = stringResource("real.key")
            """.trimIndent()

        assertEquals(
            setOf("real.key"),
            scan(source, "in.line.comment", "in.block.comment", "still.comment", "real.key"),
        )
    }

    @Test
    fun `matches a template with several interpolations and nested strings`() {
        val source =
            "fun verb(kind: Kind, isRunning: Boolean) = stringResource(\"tool.call.verb.\${kind.name.lowercase()}" +
                ".\${if (isRunning) \"running\" else \"done\"}\")"

        assertEquals(
            setOf("tool.call.verb.web_search.running", "tool.call.verb.read.done"),
            scan(source, "tool.call.verb.web_search.running", "tool.call.verb.read.done", "tool.call.verb.read"),
        )
    }

    @Test
    fun `matches a template that starts with a variable holding a literal from the same file`() {
        val source =
            """
            val prefix = if (isMerge) "agents.operation.merge" else "agents.operation.rebase"
            val title = stringResource("${'$'}prefix.abort.confirm")
            """.trimIndent()

        assertEquals(
            setOf("agents.operation.merge.abort.confirm", "agents.operation.rebase.abort.confirm"),
            scan(
                source,
                "agents.operation.merge.abort.confirm",
                "agents.operation.rebase.abort.confirm",
                "agents.other.abort.confirm",
            ),
        )
    }

    @Test
    fun `matches a template that starts with a call building a key from a template in the same file`() {
        val source =
            """
            fun labelKey(mode: Mode) = "agents.mode.${'$'}{mode.name.lowercase()}"
            fun descriptionKey(mode: Mode) = "${'$'}{labelKey(mode)}.description"
            """.trimIndent()

        assertEquals(
            setOf("agents.mode.plan", "agents.mode.plan.description"),
            scan(source, "agents.mode.plan", "agents.mode.plan.description", "agents.mode.plan.confirm.title"),
        )
    }
}
