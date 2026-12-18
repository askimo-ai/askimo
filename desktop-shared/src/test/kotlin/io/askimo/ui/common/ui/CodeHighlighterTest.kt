/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CodeHighlighterTest {

    @Test
    fun `syntax highlighting preserves source text for editor caret mapping`() {
        val samples = mapOf(
            "kotlin" to "fun main() { val message = \"hello\" // comment\n}",
            "python" to "def greet(name):\n    return f\"hello {name}\"",
            "typescript" to "const value: number = 42;",
            "json" to """{"name":"Askimo","enabled":true}""",
            "xml" to """<item name="value">text</item>""",
        )

        samples.forEach { (language, source) ->
            assertEquals(source, CodeHighlighter.highlight(source, language, CodeHighlighter.darkTheme()).text)
        }
    }
}
