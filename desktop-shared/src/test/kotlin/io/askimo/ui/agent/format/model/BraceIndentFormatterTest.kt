/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BraceIndentFormatterTest {
    private fun reindented(text: String, language: CodeLanguage): String = when (val result = formatDocument(text, language)) {
        is FormatResult.Formatted -> result.text
        FormatResult.Unchanged -> text
        else -> error("Expected formatted text but was $result")
    }

    /** Formats [input], by default [expected] with every indent removed, and checks [expected] is then stable. */
    private fun assertReindents(expected: String, language: CodeLanguage, input: String = flatten(expected)) {
        assertEquals(expected, reindented(input, language))
        assertEquals(FormatResult.Unchanged, formatDocument(expected, language))
    }

    private fun flatten(text: String): String = text.split('\n').joinToString("\n") { it.trimStart() }

    @Test
    fun `indents nested blocks and closes them at their opener's indent`() {
        assertReindents(
            """
            class A {
                fun f(x: Int): Int {
                    if (x > 0) {
                        return listOf(
                            1,
                            2,
                        ).sum()
                    } else {
                        return 0
                    }
                }
            }
            """.trimIndent(),
            CodeLanguage.KOTLIN,
        )
    }

    @Test
    fun `indents continued statements once`() {
        assertReindents(
            """
            val result = items
                .filter { it > 0 }
                .map {
                    it * 2
                }
                .sum()
            val total = first +
                second +
                third
            val next = when (total) {
                1 ->
                    one()
                else -> other()
            }
            """.trimIndent(),
            CodeLanguage.KOTLIN,
        )
    }

    @Test
    fun `indents bodies without braces and switch labels`() {
        assertReindents(
            """
            class A {
                void f(int x) {
                    if (x > 0)
                        x--;
                    else
                        x++;
                    for (int i = 0; i < x; i++)
                        if (i % 2 == 0)
                            g(i);
                    switch (x) {
                        case 1:
                            g(1);
                            break;
                        case 2 -> g(2);
                        default:
                            g(0);
                    }
                    do
                        x--;
                    while (x > 0);
                }
            }
            """.trimIndent(),
            CodeLanguage.JAVA,
        )
    }

    @Test
    fun `puts Go and Swift case labels at the switch's indent`() {
        assertReindents(
            "func f(x int) {\n\tswitch x {\n\tcase 1:\n\t\tg()\n\tdefault:\n\t\th()\n\t}\n}",
            CodeLanguage.GO,
        )
        assertReindents(
            """
            switch value {
            case .a:
                f()
            @unknown default:
                g()
            }
            """.trimIndent(),
            CodeLanguage.SWIFT,
        )
    }

    @Test
    fun `keeps a multi-line condition and its block at the statement's indent`() {
        assertReindents(
            """
            if (a &&
                b) {
                c();
            }
            fetch(url, {
                method: "POST",
            }).then((response) => {
                return response.json();
            });
            """.trimIndent(),
            CodeLanguage.JAVASCRIPT,
        )
    }

    @Test
    fun `indents Allman braces and Rust where clauses`() {
        assertReindents(
            """
            int main(void)
            {
                if (x)
                {
                    y();
                }
                return 0;
            }
            """.trimIndent(),
            CodeLanguage.C,
        )
        assertReindents(
            """
            fn f<'a, T>(x: &'a str) -> &'a str
            where
                T: Clone,
            {
                let s = r#"{"#;
                let c = '{';
                x
            }
            """.trimIndent(),
            CodeLanguage.RUST,
        )
    }

    @Test
    fun `puts C++ access specifiers at the class's indent and keeps preprocessor lines`() {
        assertReindents(
            """
            #include <vector>
            class A {
            public:
                A();
            #ifdef DEBUG
                void debug() {
            #else
                void release() {
            #endif
                    run();
                }
            private:
                int x;
            };
            """.trimIndent(),
            CodeLanguage.CPP,
        )
    }

    @Test
    fun `keeps macro continuation lines and Swift conditional compilation`() {
        assertReindents(
            "#define MAX(a, b) \\\n  ((a) > (b) ? (a) : (b))\nint f() {\n    return 1;\n}",
            CodeLanguage.C,
            input = "#define MAX(a, b) \\\n  ((a) > (b) ? (a) : (b))\nint f() {\nreturn 1;\n}",
        )
        assertReindents(
            """
            func f() {
            #if DEBUG
                print("\(value) {")
            #endif
            }
            """.trimIndent(),
            CodeLanguage.SWIFT,
        )
    }

    @Test
    fun `ignores brackets in strings, comments and regular expressions`() {
        assertReindents(
            """
            const re = /[{(]/g;
            const s = `a ${'$'}{x({
            }) } {`;
            function f() { // {
                return "{" + '(' + /* [ */ g();
            }
            """.trimIndent(),
            CodeLanguage.JAVASCRIPT,
        )
        assertReindents(
            """
            fun f() {
                val s = ""${'"'}
                    {{ not code
                ""${'"'}.trimIndent()
                val t = "${'$'}{map["}"]} {"
                g()
            }
            """.trimIndent(),
            CodeLanguage.KOTLIN,
            input = """
            fun f() {
            val s = ""${'"'}
                    {{ not code
                ""${'"'}.trimIndent()
            val t = "${'$'}{map["}"]} {"
            g()
            }
            """.trimIndent(),
        )
        assertReindents(
            """
            class A
            {
                string a = @"{ ""quoted"" ";
                string b = ${'$'}"{x} {{";
                string c = ""${'"'}
            { raw
            ""${'"'};
            }
            """.trimIndent(),
            CodeLanguage.CSHARP,
        )
    }

    @Test
    fun `moves block comments and JSX elements with their first line`() {
        assertReindents(
            """
            class A {
                // line comment
                /**
                 * Doc.
                 */
                fun f() = 1
            }
            """.trimIndent(),
            CodeLanguage.KOTLIN,
            input = "class A {\n// line comment\n/**\n * Doc.\n */\nfun f() = 1\n}",
        )
        assertReindents(
            """
            function f() {
                return (
                    <div className="a">
                      {items.map(i => <span>{i}</span>)}
                    </div>
                );
            }
            """.trimIndent(),
            CodeLanguage.JAVASCRIPT,
            input = "function f() {\nreturn (\n<div className=\"a\">\n  {items.map(i => <span>{i}</span>)}\n</div>\n);\n}",
        )
    }

    @Test
    fun `indents PHP code from its opening tag and keeps the HTML around it`() {
        assertReindents(
            """
            <div>
                <?php
                foreach (${'$'}items as ${'$'}item) {
                    echo "<b>{${'$'}item}</b>";
                }
                ?>
            </div>
            """.trimIndent(),
            CodeLanguage.PHP,
            input = "<div>\n    <?php\nforeach (\$items as \$item) {\necho \"<b>{\$item}</b>\";\n}\n    ?>\n</div>",
        )
    }

    @Test
    fun `keeps the file's indent unit and empties whitespace-only lines`() {
        assertEquals(
            "fun f() {\n  if (x) {\n    g()\n\n  }\n}",
            reindented("fun f() {\n  if (x) {\n  g()\n   \n  }\n}", CodeLanguage.KOTLIN),
        )
        assertEquals(
            "fun f() {\n\tif (x) {\n\t\tg()\n\t}\n}",
            reindented("fun f() {\n\tif (x) {\ng()\n\t}\n}", CodeLanguage.KOTLIN),
        )
    }

    @Test
    fun `keeps carriage returns`() {
        assertEquals("f {\r\n    g()\r\n}\r\n", reindented("f {\r\ng()\r\n}\r\n", CodeLanguage.KOTLIN))
    }

    @Test
    fun `tracks code after multiline comments and strings on the same line`() {
        val input = "f {\r\n/* { ignored\r\n */ g(\r\n1)\r\nval s = \"\"\"[\r\n]\"\"\"; h()\r\n}"
        val expected = "f {\r\n    /* { ignored\r\n     */ g(\r\n         1)\r\n    val s = \"\"\"[\r\n]\"\"\"; h()\r\n}"
        assertEquals(expected, reindented(input, CodeLanguage.KOTLIN))
        assertEquals(FormatResult.Unchanged, formatDocument(expected, CodeLanguage.KOTLIN))
    }

    @Test
    fun `reports unbalanced brackets and unclosed literals`() {
        assertEquals(
            FormatResult.Problem(1, 9, 8, FormatProblemKind.UNCLOSED_BRACKET, "{"),
            formatDocument("fun f() {\n  g()\n", CodeLanguage.KOTLIN),
        )
        assertEquals(
            FormatResult.Problem(2, 1, 4, FormatProblemKind.UNEXPECTED, "}"),
            formatDocument("g()\n}\n", CodeLanguage.KOTLIN),
        )
        assertEquals(
            FormatResult.Problem(1, 5, 4, FormatProblemKind.UNEXPECTED, "]"),
            formatDocument("foo(]", CodeLanguage.JAVA),
        )
        assertEquals(
            FormatResult.Problem(1, 9, 8, FormatProblemKind.UNCLOSED_STRING, null),
            formatDocument("val s = \"\"\"abc\n", CodeLanguage.KOTLIN),
        )
        assertEquals(
            FormatResult.Problem(2, 1, 2, FormatProblemKind.UNCLOSED_COMMENT, null),
            formatDocument("{\n/* abc\n}", CodeLanguage.JAVA),
        )
    }

    @Test
    fun `tolerates a single-line string left open`() {
        assertEquals("f {\n    val s = \"abc\n}", reindented("f {\nval s = \"abc\n}", CodeLanguage.KOTLIN))
    }
}
