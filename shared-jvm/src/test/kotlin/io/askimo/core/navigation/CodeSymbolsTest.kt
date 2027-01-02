/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeSymbolsTest {
    /** The symbol at the `|` caret in [marked]. */
    private fun at(marked: String, language: CodeLanguage? = CodeLanguage.KOTLIN): CodeSymbol? {
        val offset = marked.indexOf('|')
        return CodeSymbols.at(marked.removeRange(offset, offset + 1), offset, language)
    }

    @Test
    fun `finds the identifier around or just before the caret`() {
        assertEquals(CodeSymbol("greet", 4, 9), at("val gr|eet = 1"))
        assertEquals("greet", at("val |greet = 1")?.name)
        assertEquals("greet", at("val greet| = 1")?.name)
        assertEquals("greet", at("greet|")?.name)
    }

    @Test
    fun `ignores whitespace, punctuation, numbers, and keywords`() {
        assertNull(at("val greet =| 1"))
        assertNull(at("val x = 1|2"))
        assertNull(at("re|turn x"))
        assertNull(CodeSymbols.at("", 0, CodeLanguage.KOTLIN))
        assertEquals("data", at("val da|ta = 1")?.name, "soft keywords stay navigable")
    }

    @Test
    fun `marks member access after dot, arrow, and type qualifier`() {
        assertTrue(at("user.na|me")!!.isMemberAccess)
        assertTrue(at("user?.na|me")!!.isMemberAccess)
        assertTrue(at("\$this->na|me", CodeLanguage.PHP)!!.isMemberAccess)
        assertTrue(at("std::vec|tor", CodeLanguage.CPP)!!.isMemberAccess)
        assertFalse(at("na|me")!!.isMemberAccess)
        assertFalse(at("for (i in 0..li|mit)")!!.isMemberAccess, "a range is not member access")
        assertFalse(at("::na|me", CodeLanguage.CPP)!!.isMemberAccess, "the global namespace is not a receiver")
    }

    @Test
    fun `keeps language-specific identifier characters`() {
        assertEquals("\$el", at("const \$e|l = 1", CodeLanguage.JAVASCRIPT)?.name)
        assertEquals("el", at("val \$e|l", CodeLanguage.KOTLIN)?.name, "\$ starts a template in Kotlin")
        assertEquals("\$name", at("echo \$na|me;", CodeLanguage.PHP)?.name)
        assertEquals("@cache", at("@ca|che ||= {}", CodeLanguage.RUBY)?.name)
        assertEquals("@@count", at("@@cou|nt += 1", CodeLanguage.RUBY)?.name)
        assertEquals("valid?", at("user.val|id?", CodeLanguage.RUBY)?.name)
        assertEquals("save!", at("user.sa|ve!", CodeLanguage.RUBY)?.name)
        assertEquals("a", at("|a != b", CodeLanguage.RUBY)?.name)
    }

    @Test
    fun `keeps exact boundaries for language prefixes and ruby suffixes`() {
        assertEquals(CodeSymbol("\$name", 5, 10), at("echo \$na|me;", CodeLanguage.PHP))
        assertEquals(CodeSymbol("@@count", 0, 7), at("@@cou|nt += 1", CodeLanguage.RUBY))
        assertEquals(CodeSymbol("\$global", 0, 7), at("\$glo|bal", CodeLanguage.RUBY))
        assertEquals(CodeSymbol("save!", 5, 10, true), at("user.sa|ve!", CodeLanguage.RUBY))
        assertEquals(CodeSymbol("name", 0, 4), at("na|me!=other", CodeLanguage.RUBY))
        assertNull(at("12na|me", CodeLanguage.RUBY))
        assertEquals(CodeSymbol("first", 0, 5), CodeSymbols.at("first", -5, CodeLanguage.KOTLIN))
        assertEquals(CodeSymbol("last", 0, 4), CodeSymbols.at("last", 50, CodeLanguage.KOTLIN))
    }

    private fun hint(marked: String, language: CodeLanguage? = CodeLanguage.KOTLIN): SymbolHint? {
        val offset = marked.indexOf('|')
        return CodeSymbols.hintAt(marked.removeRange(offset, offset + 1), offset, language)
    }

    @Test
    fun `hint tells a declaration from a usage by the symbol's line`() {
        val text = "class Greeter {\n    fun gr|eet() = 1\n}\nfun main() = Greeter().greet()\n"
        assertEquals(SymbolHint(CodeSymbol("greet", 24, 29), isDeclaration = true, canGoToDefinition = true), hint(text))
        assertFalse(hint("class Greeter {\n    fun greet() = 1\n}\nfun main() = Greeter().gr|eet()\n")!!.isDeclaration)
        assertTrue(hint("\uFEFFclass Gree|ter {")!!.isDeclaration, "a leading BOM is not part of the line")
        assertTrue(hint("fun gr|eet() {\r\n}\r\n")!!.isDeclaration)
        assertNull(hint("re|turn x"))
        assertNull(hint("val x =| 1"))
    }

    @Test
    fun `hint cannot go to definition in languages without declaration rules`() {
        val json = hint("{\"na|me\": 1}", CodeLanguage.JSON)!!
        assertFalse(json.canGoToDefinition)
        assertFalse(json.isDeclaration)
        assertFalse(hint("class Gree|ter", language = null)!!.canGoToDefinition)
    }
}
