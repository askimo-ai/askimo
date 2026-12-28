/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.language

import io.askimo.core.navigation.DeclarationPatterns
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeLanguageTest {
    @Test
    fun `every name, extension and file name belongs to one language`() {
        val owners = mutableMapOf<String, MutableSet<CodeLanguage>>()
        CodeLanguage.entries.forEach { language ->
            (language.aliases + language.extensions + language.id).forEach {
                owners.getOrPut("name:${it.lowercase()}") { mutableSetOf() } += language
            }
            language.fileNames.forEach { owners.getOrPut("file:${it.lowercase()}") { mutableSetOf() } += language }
        }
        assertEquals(emptyMap(), owners.filterValues { it.size > 1 })
    }

    @Test
    fun `navigable languages and only those have declaration rules`() {
        CodeLanguage.entries.forEach { language ->
            assertEquals(language.isNavigable, DeclarationPatterns.hasRules(language), language.name)
        }
    }

    @Test
    fun `brace-indented languages use C-style comments, which the re-indenter relies on`() {
        CodeLanguage.entries.filter { it.formatting == Formatting.BRACE_INDENT }.forEach { language ->
            assertEquals("//", language.comments?.line, language.name)
            assertEquals("/*", language.comments?.blockStart, language.name)
            assertTrue(FoldStyle.BRACKETS in language.folding, language.name)
        }
    }

    @Test
    fun `file names and extensions are matched case-insensitively`() {
        assertEquals(CodeLanguage.RUBY, CodeLanguage.fromFileName("Rakefile"))
        assertEquals(CodeLanguage.RUBY, CodeLanguage.fromFileName("gemfile"))
        assertEquals(CodeLanguage.CPP, CodeLanguage.fromFileName("widget.H"))
        assertEquals(CodeLanguage.JAVASCRIPT, CodeLanguage.fromFileName("module.MJS"))
        assertNull(CodeLanguage.fromFileName("README"))
        assertNull(CodeLanguage.fromFileName("archive.unknown"))
    }

    @Test
    fun `resolve accepts ids, aliases, extensions, file names and fence info`() {
        assertEquals(CodeLanguage.GO, CodeLanguage.resolve("golang"))
        assertEquals(CodeLanguage.GO, CodeLanguage.resolve("go title=main.go"))
        assertEquals(CodeLanguage.CSHARP, CodeLanguage.resolve("C#"))
        assertEquals(CodeLanguage.SHELL, CodeLanguage.resolve("shell"))
        assertEquals(CodeLanguage.SHELL, CodeLanguage.resolve("shellscript"))
        assertEquals(CodeLanguage.SQL, CodeLanguage.resolve("postgresql"))
        assertEquals(CodeLanguage.BATCH, CodeLanguage.resolve("batch"))
        assertEquals(CodeLanguage.KOTLIN, CodeLanguage.resolve("kts"))
        assertEquals(CodeLanguage.KOTLIN, CodeLanguage.resolve("kotlin{1,3}"))
        assertEquals(CodeLanguage.RUBY, CodeLanguage.resolve("Gemfile"))
        assertNull(CodeLanguage.resolve(" "))
        assertNull(CodeLanguage.resolve("unknown"))
    }

    @Test
    fun `family globs come from the family's languages`() {
        val jvm = CodeLanguageFamily.JVM.includeGlobs
        assertTrue(listOf("*.kt", "*.kts", "*.java", "*.scala", "*.groovy", "*.gradle").all { it in jvm })
        assertFalse("*.js" in jvm)
        assertTrue(listOf("*.vue", "*.svelte", "*.astro").all { it in CodeLanguageFamily.WEB.includeGlobs })
        assertTrue(listOf("*.erb", "Gemfile", "Rakefile").all { it in CodeLanguageFamily.RUBY.includeGlobs })
        assertTrue(listOf("*.m", "*.mm").all { it in CodeLanguageFamily.C_FAMILY.includeGlobs })
        assertTrue(listOf("*.fs", "*.vb", "*.razor", "*.cshtml").all { it in CodeLanguageFamily.DOTNET.includeGlobs })
    }
}
