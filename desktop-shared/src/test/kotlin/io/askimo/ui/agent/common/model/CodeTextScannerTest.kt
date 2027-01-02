/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CodeTextScannerTest {

    /** The text of every span that isn't code, as `KIND text`, after checking the spans cover the text. */
    private fun nonCode(text: String, language: CodeLanguage, isMarkup: Boolean = false): List<String> {
        val spans = scanCodeText(text, language, isMarkup).spans
        assertEquals(text.length, spans.sumOf { it.end - it.start })
        spans.zipWithNext().forEach { (a, b) -> assertEquals(a.end, b.start) }
        return spans.filter { it.kind != CodeSpanKind.CODE }.map { "${it.kind} ${text.substring(it.start, it.end)}" }
    }

    @Test
    fun `finds strings and comments that hide brackets`() {
        assertEquals(
            listOf("STRING \"a { b\"", "COMMENT // }", "COMMENT /* a /* b */ c */"),
            nonCode("val s = \"a { b\" // }\n/* a /* b */ c */ x", CodeLanguage.KOTLIN),
        )
    }

    @Test
    fun `keeps template expressions inside their string`() {
        assertEquals(
            listOf("STRING \"\"\"x \${ \"}\" } y\"\"\""),
            nonCode("val s = \"\"\"x \${ \"}\" } y\"\"\"", CodeLanguage.KOTLIN),
        )
        assertEquals(listOf("STRING `a \${ `}` } c`"), nonCode("x = `a \${ `}` } c`", CodeLanguage.JAVASCRIPT))
        assertEquals(listOf("STRING \"a \\(f(\")\")) c\""), nonCode("let s = \"a \\(f(\")\")) c\"", CodeLanguage.SWIFT))
        assertEquals(listOf("STRING \$\"{{ {x} }}\""), nonCode("s = \$\"{{ {x} }}\";", CodeLanguage.CSHARP))
    }

    @Test
    fun `reads raw strings`() {
        assertEquals(listOf("STRING r#\"a \"}\" b\"#"), nonCode("let s = r#\"a \"}\" b\"#;", CodeLanguage.RUST))
        assertEquals(listOf("STRING R\"x(a )\" })x\""), nonCode("auto s = R\"x(a )\" })x\";", CodeLanguage.CPP))
        assertEquals(listOf("STRING @\"a \"\"}\"\" b\""), nonCode("s = @\"a \"\"}\"\" b\";", CodeLanguage.CSHARP))
    }

    @Test
    fun `tells Rust lifetimes from character literals`() {
        assertEquals(listOf("STRING '}'"), nonCode("fn f<'a>(x: &'a str) { let c = '}'; }", CodeLanguage.RUST))
    }

    @Test
    fun `tells a regular expression from division`() {
        assertEquals(listOf("STRING /}/g"), nonCode("x = /}/g; y = a / b / c", CodeLanguage.JAVASCRIPT))
    }

    @Test
    fun `finds JSX and PHP template text only when asked`() {
        val jsx = "const a = <div title=\"}\">{b}</div>;"
        assertEquals(listOf("MARKUP <div title=\"}\">{b}</div>"), nonCode(jsx, CodeLanguage.TYPESCRIPT, isMarkup = true))
        assertEquals(listOf("STRING \"}\""), nonCode(jsx, CodeLanguage.TYPESCRIPT))

        val php = "<p>{</p>\n<?php if (\$a) { # }\n?>\n<b>\n<?php } ?>"
        assertEquals(
            listOf("TEMPLATE_TEXT <p>{</p>\n<?php", "COMMENT # }", "TEMPLATE_TEXT ?>\n<b>\n<?php", "TEMPLATE_TEXT ?>"),
            nonCode(php, CodeLanguage.PHP, isMarkup = true),
        )
        assertEquals(listOf("COMMENT # }"), nonCode("#[Attr]\nfunction f() { # }\n}", CodeLanguage.PHP))
    }

    @Test
    fun `reports a block comment or multi-line string the text ends inside`() {
        assertEquals(CodeSpan(CodeSpanKind.COMMENT, 2, 8), scanCodeText("x /* abc", CodeLanguage.KOTLIN).unclosed)
        assertEquals(CodeSpan(CodeSpanKind.STRING, 0, 6), scanCodeText("\"\"\"abc", CodeLanguage.KOTLIN).unclosed)
        assertNull(scanCodeText("\"abc\nx", CodeLanguage.KOTLIN).unclosed)
        assertEquals(
            listOf("STRING \"abc"),
            nonCode("\"abc\n{ }", CodeLanguage.KOTLIN),
        )
    }

    @Test
    fun `tracks prefixed literals and nested template expressions without emitting their inner spans`() {
        val text = "val x = \"\${listOf(\"}\", mapOf(\"x\" to 1))}\"; val y = 2"
        assertEquals(listOf("STRING \"\${listOf(\"}\", mapOf(\"x\" to 1))}\""), nonCode(text, CodeLanguage.KOTLIN))

        val raw = "let value = r##\"unclosed"
        assertEquals(CodeSpan(CodeSpanKind.STRING, 12, raw.length), scanCodeText(raw, CodeLanguage.RUST).unclosed)
        assertEquals(listOf("STRING r##\"unclosed"), nonCode(raw, CodeLanguage.RUST))
    }

    @Test
    fun `keywords and comments preserve expression context for regular expressions`() {
        val text = "return /* comment */ /a/; value / divisor; return /b/"
        assertEquals(listOf("COMMENT /* comment */", "STRING /a/", "STRING /b/"), nonCode(text, CodeLanguage.JAVASCRIPT))
    }
}
