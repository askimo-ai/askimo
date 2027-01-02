/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing.splitter

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeAwareSplitterTest {

    private val splitter = CodeAwareSplitter(maxCharsPerChunk = 1000, chunkOverlap = 50)

    private val kotlinFixture = """
        package com.example

        import kotlin.math.max

        /**
         * Adds two numbers.
         */
        fun add(a: Int, b: Int): Int {
            return a + b
        }

        /**
         * Subtracts two numbers.
         */
        fun subtract(a: Int, b: Int): Int {
            return a - b
        }

        class Calculator {
            fun multiply(a: Int, b: Int): Int {
                return a * b
            }
        }
    """.trimIndent()

    @Test
    fun `blank input yields no chunks`() {
        assertEquals(emptyList(), splitter.split(""))
        assertEquals(emptyList(), splitter.split("   \n  "))
    }

    @Test
    fun `each declaration body lands in exactly one chunk alongside its signature`() {
        val chunks = splitter.split(kotlinFixture)

        fun chunkContaining(snippet: String) = chunks.filter { it.text.contains(snippet) }

        val addChunks = chunkContaining("return a + b")
        assertEquals(1, addChunks.size)
        assertTrue(addChunks.single().text.contains("fun add"))

        val subtractChunks = chunkContaining("return a - b")
        assertEquals(1, subtractChunks.size)
        assertTrue(subtractChunks.single().text.contains("fun subtract"))

        val multiplyChunks = chunkContaining("return a * b")
        assertEquals(1, multiplyChunks.size)
        assertTrue(multiplyChunks.single().text.contains("class Calculator"))
    }

    @Test
    fun `no chunk exceeds the configured budget when nothing is oversized`() {
        val chunks = splitter.split(kotlinFixture)
        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.all { it.text.length <= 1000 })
    }

    @Test
    fun `a nested method stays part of its enclosing class declaration, not split separately`() {
        val chunks = splitter.split(kotlinFixture)
        val classChunk = chunks.single { it.text.contains("class Calculator") }
        assertTrue(classChunk.text.contains("fun multiply"))
        assertTrue(classChunk.text.contains("return a * b"))
    }

    @Test
    fun `braces inside strings and comments do not confuse declaration boundaries`() {
        val fixture = """
            fun tricky(): String {
                // a brace in a comment: { not a real one }
                val s = "a { fake brace } here"
                return s
            }

            fun plain(): Int {
                return 42
            }
        """.trimIndent()

        val chunks = splitter.split(fixture)

        val trickyChunks = chunks.filter { it.text.contains("fun tricky") }
        assertEquals(1, trickyChunks.size)
        assertTrue(trickyChunks.single().text.contains("return s"))

        val plainChunks = chunks.filter { it.text.contains("fun plain") }
        assertEquals(1, plainChunks.size)
        assertTrue(plainChunks.single().text.contains("return 42"))
    }

    @Test
    fun `escaped quotes and multiline comments do not hide later declarations`() {
        val fixture = """
            fun first() {
                val s = "escaped \" } still string"
                val c = '\''
                /* comment with }
                   and another } */
                println(s)
            }
            fun second() {
                println("done")
            }
        """.trimIndent()

        val chunks = CodeAwareSplitter(maxCharsPerChunk = 160, chunkOverlap = 0).split(fixture)
        assertEquals(1, chunks.count { it.text.contains("fun first") })
        assertEquals(1, chunks.count { it.text.contains("fun second") })
        assertTrue(chunks.single { it.text.contains("fun first") }.text.contains("println(s)"))
        assertTrue(chunks.single { it.text.contains("fun second") }.text.contains("println(\"done\")"))
    }

    @Test
    fun `an oversized declaration falls back to recursive splitting but keeps its name`() {
        val bigBody = (1..200).joinToString("\n") { "    println(\"line $it of a very long function body\")" }
        val fixture = "fun hugeFunction(): Unit {\n$bigBody\n}\n"
        val splitterSmallBudget = CodeAwareSplitter(maxCharsPerChunk = 500, chunkOverlap = 50)

        val chunks = splitterSmallBudget.split(fixture)

        assertTrue(chunks.size > 1, "expected the oversized declaration to be split into multiple chunks")
        assertTrue(chunks.all { it.sectionPath == "hugeFunction" })
        assertTrue(chunks.all { it.text.length <= 500 })
    }

    @Test
    fun `python indentation-based declarations capture nested methods under the enclosing class`() {
        val fixture = """
            import os


            def helper():
                return os.getcwd()


            class Greeter:
                def __init__(self, name):
                    self.name = name

                def greet(self):
                    return f"hello {'{'}self.name{'}'}"
        """.trimIndent()

        val chunks = splitter.split(fixture, isIndentationBased = true)

        val helperChunks = chunks.filter { it.text.contains("def helper") }
        assertEquals(1, helperChunks.size)

        val classChunks = chunks.filter { it.text.contains("class Greeter") }
        assertEquals(1, classChunks.size)
        assertTrue(classChunks.single().text.contains("def __init__"))
        assertTrue(classChunks.single().text.contains("def greet"))
    }
}
