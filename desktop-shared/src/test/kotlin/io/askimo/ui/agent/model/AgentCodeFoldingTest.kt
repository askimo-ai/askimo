/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentCodeFoldingTest {
    @Test
    fun `bracket folds match nested blocks and ignore strings and comments`() {
        val source = """
            fun main() {
                val brace = "}"
                /*
                }
                */
                if (true) {
                    println(brace)
                }
            }
        """.trimIndent()

        val regions = findEditorFoldRegions(source, CodeLanguage.KOTLIN)

        assertEquals(listOf(0, 5), regions.map(EditorFoldRegion::startLine))
        assertEquals(listOf(8, 7), regions.map(EditorFoldRegion::endLine))
    }

    @Test
    fun `Rust lifetimes are not treated as character literals`() {
        val source = "fn borrow<'a>(value: &'a str) {\n    let close = \"}\";\n}\n"

        assertEquals(1, findEditorFoldRegions(source, CodeLanguage.RUST).size)
    }

    @Test
    fun `python and yaml discover indentation folds but markdown does not`() {
        val python = """
            def greet(name):
                if name:
                    print(name)
                return
            print("done")
        """.trimIndent()
        val yaml =
            "service:\n  api:\n    port: 8080\n  name: askimo\n  script: |\n    echo '# not a comment'\n    # script comment\nother: true"

        assertEquals(listOf(0, 1), findEditorFoldRegions(python, CodeLanguage.PYTHON).map(EditorFoldRegion::startLine))
        assertEquals(listOf(0, 1, 4), findEditorFoldRegions(yaml, CodeLanguage.YAML).map(EditorFoldRegion::startLine))
        assertTrue(findEditorFoldRegions("# heading:\n- item\n", CodeLanguage.MARKDOWN).isEmpty())
    }

    @Test
    fun `indent folding ignores comments and Python docstrings`() {
        val python = listOf(
            "def greet(name):  # function",
            "    \"\"\"",
            "    fake:",
            "        not_a_block:",
            "    \"\"\"",
            "    if name:  # nested",
            "        print(name)",
        ).joinToString("\n")

        assertEquals(
            listOf(0, 5),
            findEditorFoldRegions(python, CodeLanguage.PYTHON).map(EditorFoldRegion::startLine),
        )
    }

    @Test
    fun `folded display hides source lines and maps offsets in both directions`() {
        val source = "fun main() {\n  val value = 1\n}\nnext()\n"
        val region = findEditorFoldRegions(source, CodeLanguage.KOTLIN).single()
        val transformation = foldEditorText(
            source = AnnotatedString(source),
            regions = listOf(region),
            foldedRegionIds = setOf(region.id),
            placeholderStyle = SpanStyle(color = Color.Gray),
        )
        val nextSourceOffset = source.indexOf("next()")
        val nextDisplayOffset = transformation.text.text.indexOf("next()")
        val placeholderOffset = transformation.placeholderOffsets.getValue(region.id)

        assertEquals("fun main() { ⋯ }\nnext()\n", transformation.text.text)
        assertEquals(
            transformation.text.text,
            transformation.replacements.asReversed().fold(StringBuilder(source)) { text, replacement ->
                text.replace(replacement.start, replacement.end, replacement.text)
            }.toString(),
        )
        assertEquals(region.hiddenStartOffset, transformation.offsetMapping.transformedToOriginal(placeholderOffset))
        assertEquals(placeholderOffset, transformation.offsetMapping.originalToTransformed(region.hiddenStartOffset))
        assertEquals(nextDisplayOffset, transformation.offsetMapping.originalToTransformed(nextSourceOffset))
        assertEquals(nextSourceOffset, transformation.offsetMapping.transformedToOriginal(nextDisplayOffset))
        assertTrue(
            (0 until source.length).all { offset ->
                transformation.offsetMapping.originalToTransformed(offset) <=
                    transformation.offsetMapping.originalToTransformed(offset + 1)
            },
        )
        assertTrue(
            (0 until transformation.text.length).all { offset ->
                transformation.offsetMapping.transformedToOriginal(offset) <=
                    transformation.offsetMapping.transformedToOriginal(offset + 1)
            },
        )
    }

    @Test
    fun `clicking the ellipsis maps the caret into the folded region so it can expand`() {
        val source = "fun main() {\n  val value = 1\n}\n"
        val region = findEditorFoldRegions(source, CodeLanguage.KOTLIN).single()
        val transformation = foldEditorText(
            source = AnnotatedString(source),
            regions = listOf(region),
            foldedRegionIds = setOf(region.id),
            placeholderStyle = SpanStyle(color = Color.Gray),
        )
        val clickedPlaceholderOffset = transformation.placeholderOffsets.getValue(region.id)
        val sourceSelection = TextRange(
            transformation.offsetMapping.transformedToOriginal(clickedPlaceholderOffset),
        )

        assertEquals(
            setOf(region.id),
            foldedRegionsContainingSelection(listOf(region), setOf(region.id), sourceSelection),
        )
    }

    @Test
    fun `nested fold remains available after its parent is expanded`() {
        val source = "fun outer() {\n    if (ready) {\n        run()\n    }\n}\nafter()\n"
        val regions = findEditorFoldRegions(source, CodeLanguage.KOTLIN)
        val outer = regions.first { it.startLine == 0 }
        val inner = regions.first { it.startLine == 1 }

        val parentCollapsed = foldEditorText(
            AnnotatedString(source),
            regions,
            setOf(outer.id, inner.id),
            SpanStyle(color = Color.Gray),
        )
        val childCollapsed = foldEditorText(
            AnnotatedString(source),
            regions,
            setOf(inner.id),
            SpanStyle(color = Color.Gray),
        )

        assertEquals(1, parentCollapsed.text.text.count { it == '⋯' })
        assertFalse(parentCollapsed.visibleRegions.any { it.id == inner.id })
        assertEquals(1, childCollapsed.text.text.count { it == '⋯' })
        assertTrue(childCollapsed.visibleRegions.any { it.id == inner.id })
    }

    @Test
    fun `bracket folds keep the closing delimiter visible while indentation folds do not`() {
        fun fold(source: String, language: CodeLanguage, startLine: Int): String {
            val regions = findEditorFoldRegions(source, language)
            val region = regions.first { it.startLine == startLine }
            return foldEditorText(
                AnnotatedString(source),
                regions,
                setOf(region.id),
                SpanStyle(color = Color.Gray),
            ).text.text
        }

        val ifElse = "if (ready) {\n    run()\n} else {\n    stop()\n}\n"
        val json = "{\n  \"items\": [\n    1,\n    2\n  ]\n}"
        val python = "def greet():\n    print('hi')\nafter()"

        assertEquals("if (ready) { ⋯ } else {\n    stop()\n}\n", fold(ifElse, CodeLanguage.KOTLIN, startLine = 0))
        assertEquals("{\n  \"items\": [ ⋯ ]\n}", fold(json, CodeLanguage.JSON, startLine = 1))
        assertEquals("def greet(): ⋯\nafter()", fold(python, CodeLanguage.PYTHON, startLine = 0))
    }

    @Test
    fun `block opening on a collapsed closing line has no separate gutter toggle`() {
        val source = "if (ready) {\n    run()\n    } else {\n    stop()\n}\n"
        val regions = findEditorFoldRegions(source, CodeLanguage.KOTLIN)
        val ifRegion = regions.first { it.startLine == 0 }
        val elseRegion = regions.first { it.startLine == 2 }

        val transformation = foldEditorText(
            AnnotatedString(source),
            regions,
            setOf(ifRegion.id, elseRegion.id),
            SpanStyle(color = Color.Gray),
        )

        assertEquals("if (ready) { ⋯ } else {\n    stop()\n}\n", transformation.text.text)
        assertEquals(listOf(ifRegion.id), transformation.visibleRegions.map(EditorFoldRegion::id))
    }

    @Test
    fun `unfolded display keeps identity text and offset mapping`() {
        val source = "fun main() {\n}\n"
        val region = findEditorFoldRegions(source, CodeLanguage.KOTLIN).single()
        val transformation = foldEditorText(
            source = AnnotatedString(source),
            regions = listOf(region),
            foldedRegionIds = emptySet(),
            placeholderStyle = SpanStyle(color = Color.Gray),
        )

        assertEquals(source, transformation.text.text)
        assertEquals(region.hiddenStartOffset, transformation.offsetMapping.originalToTransformed(region.hiddenStartOffset))
    }

    @Test
    fun `deleting a placeholder reverts the edit and expands the fold`() {
        val replacement = foldedReplacement("fun main() {\n  val value = 1\n}\nnext()\n", CodeLanguage.KOTLIN)

        assertEquals(
            EditorFoldEditImpact(isRevertEdit = true, regionIdsToExpand = setOf(replacement.regionId)),
            foldEditImpact(
                listOf(replacement),
                originalSelection = TextRange(replacement.end),
                changedRanges = listOf(TextRange(replacement.start, replacement.end)),
            ),
        )
    }

    @Test
    fun `replacing a selection that covers a fold keeps the edit`() {
        val source = "fun main() {\n  val value = 1\n}\nnext()\n"
        val replacement = foldedReplacement(source, CodeLanguage.KOTLIN)

        assertEquals(
            EditorFoldEditImpact(isRevertEdit = false, regionIdsToExpand = emptySet()),
            foldEditImpact(
                listOf(replacement),
                originalSelection = TextRange(0, source.length),
                changedRanges = listOf(TextRange(0, source.length)),
            ),
        )
    }

    @Test
    fun `typing at a fold edge keeps the edit and expands the fold`() {
        val bracket = foldedReplacement("fun main() {\n  val value = 1\n}\n", CodeLanguage.KOTLIN)
        val indent = foldedReplacement("def greet():\n    print('hi')\nafter()", CodeLanguage.PYTHON)

        assertEquals(
            EditorFoldEditImpact(isRevertEdit = false, regionIdsToExpand = setOf(bracket.regionId)),
            foldEditImpact(listOf(bracket), TextRange(bracket.start), listOf(TextRange(bracket.start))),
        )
        assertEquals(
            EditorFoldEditImpact(isRevertEdit = false, regionIdsToExpand = setOf(bracket.regionId)),
            foldEditImpact(listOf(bracket), TextRange(bracket.end), listOf(TextRange(bracket.end))),
        )
        assertEquals(
            EditorFoldEditImpact(isRevertEdit = false, regionIdsToExpand = emptySet()),
            foldEditImpact(listOf(indent), TextRange(indent.end), listOf(TextRange(indent.end))),
        )
    }

    private fun foldedReplacement(source: String, language: CodeLanguage): EditorFoldReplacement {
        val region = findEditorFoldRegions(source, language).first { it.startLine == 0 }
        return foldEditorText(
            AnnotatedString(source),
            listOf(region),
            setOf(region.id),
            SpanStyle(color = Color.Gray),
        ).replacements.single()
    }
}
