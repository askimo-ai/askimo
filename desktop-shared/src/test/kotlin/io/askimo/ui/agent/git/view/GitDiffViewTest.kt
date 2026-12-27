/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import io.askimo.core.language.CodeLanguage
import io.askimo.ui.agent.git.model.parseGitDiffLines
import io.askimo.ui.common.ui.CodeHighlighter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GitDiffViewTest {

    @Test
    fun `old and new sides of a hunk are highlighted separately`() {
        val theme = CodeHighlighter.darkTheme()
        val lines = parseGitDiffLines("@@ -1,3 +1,2 @@\n-/*\n val x = 1\n-*/\n+val y = 2\n")

        val highlighted = highlightGitDiffLines(lines, CodeLanguage.KOTLIN, theme, FontFamily.Monospace)!!

        assertNull(highlighted[0])
        lines.forEachIndexed { index, line ->
            if (index > 0) assertEquals(line.text, highlighted[index]?.text)
        }
        assertEquals(theme.comment, highlighted[1]!!.colorAt(0))
        // The removed "/*" opens a comment only in the old version; the context line is code.
        assertEquals(theme.keyword, highlighted[2]!!.colorAt(0))
        assertEquals(theme.keyword, highlighted[4]!!.colorAt(0))
        assertNull(highlightGitDiffLines(lines, null, theme, FontFamily.Monospace))
    }

    private fun AnnotatedString.colorAt(index: Int): Color? = spanStyles
        .lastOrNull { index >= it.start && index < it.end && it.item.color != Color.Unspecified }
        ?.item
        ?.color
}
