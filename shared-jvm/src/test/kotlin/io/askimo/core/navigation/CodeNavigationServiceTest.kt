/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import io.askimo.core.search.workspace.DefaultWorkspaceSearcher
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.RipgrepLocation
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.core.search.workspace.WorkspaceSearchSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeNavigationServiceTest {
    @TempDir
    lateinit var root: Path

    private val textProvider = TextCodeNavigationProvider(
        DefaultWorkspaceSearcher({ WorkspaceSearchSettings() }) { RipgrepLocation.Unavailable("test") },
    )
    private val service = CodeNavigationService(listOf(textProvider))

    private fun write(relative: String, text: String): Path = root.resolve(relative).also {
        it.parent.createDirectories()
        it.writeText(text)
    }

    /** A request for the first `|`-marked caret in [file], whose text is [marked] (or the file's text). */
    private fun request(file: Path, marked: String = file.readText(), openBuffers: List<OpenBufferSnapshot> = emptyList()): NavigationRequest {
        val offset = marked.indexOf('|')
        return service.request(root, file, marked.removeRange(offset, offset + 1), offset, openBuffers)!!
    }

    private fun usages(request: NavigationRequest, scope: UsageScope = UsageScope.FAMILY) = runBlocking {
        withTimeout(30_000) { service.findUsages(request, scope).toList() }
    }

    private fun relative(path: Path) = root.toAbsolutePath().normalize().relativize(path).invariantSeparatorsPathString

    /** "path:line:column kind" for each location, sorted. */
    private fun List<UsageEvent>.locations(): List<String> = filterIsInstance<UsageEvent.FileUsages>()
        .flatMap { it.locations }
        .map { "${relative(it.file)}:${it.match.line}:${it.match.column} ${it.kind}" }
        .sorted()

    @Test
    fun `request finds the symbol, line, and column at the caret`() {
        val file = write("a.kt", "")
        val request = service.request(root, file, "val a = 1\nval greet = a", 18)!!
        assertEquals("greet", request.symbol.name)
        assertEquals(2, request.line)
        assertEquals(8, request.column)
        assertEquals(CodeLanguage.KOTLIN, request.language)
        assertNull(service.request(root, file, "val a = 1", 7), "no symbol on punctuation")
        val json = write("a.json", "")
        assertNull(service.request(root, json, "{\"name\": 1}", 3)!!.language, "JSON has no navigation rules")
    }

    @Test
    fun `finds usages in the language family and classifies declarations`() {
        val greeter = write("src/Greeter.kt", "class Greeter {\n    fun greet(name: String) = name\n}\n")
        write("src/Main.java", "class Main {\n    void run() { new Greeter().greet(\"x\"); }\n}\n")
        write("docs/notes.md", "Call greet to say hello.\n")
        write("src/Other.kt", "val greeting = 1 // greetings\n")

        val events = usages(request(greeter, "class Greeter {\n    fun gr|eet(name: String) = name\n}\n"))

        assertEquals(UsageEvent.Started(TextCodeNavigationProvider.ID, isExact = false), events.first())
        assertEquals(listOf("src/Greeter.kt:2:9 DECLARATION", "src/Main.java:2:32 USAGE"), events.locations())
        assertEquals(2, assertIs<UsageEvent.Completed>(events.last()).count)

        val everywhere = usages(request(greeter, "class Greeter {\n    fun gr|eet(name: String) = name\n}\n"), UsageScope.ALL)
        assertTrue("docs/notes.md:1:6 USAGE" in everywhere.locations())
    }

    @Test
    fun `searches the editor text instead of the saved file`() {
        val file = write("a.kt", "fun greet() {}\n")
        val events = usages(request(file, "fun greet() {}\n\nfun main() { gr|eet() }\n"))
        assertEquals(listOf("a.kt:1:5 DECLARATION", "a.kt:3:14 USAGE"), events.locations())
    }

    @Test
    fun `skips matches that continue the identifier`() {
        val file = write("app.js", "const el = 1;\nconst \$el = \$('#x');\nconsole.log(el, \$el);\n")
        val events = usages(request(file, "const e|l = 1;\nconst \$el = \$('#x');\nconsole.log(el, \$el);\n"))
        assertEquals(listOf("app.js:1:7 DECLARATION", "app.js:3:13 USAGE"), events.locations())

        val dollar = usages(request(file, "const el = 1;\nconst \$e|l = \$('#x');\nconsole.log(el, \$el);\n"))
        assertEquals(listOf("app.js:2:7 DECLARATION", "app.js:3:17 USAGE"), dollar.locations())
    }

    @Test
    fun `classifies lines longer than the preview`() {
        val padding = "x".repeat(300)
        val file = write("a.kt", "val padding = \"$padding\"; val greet = 1\nfun main() = greet\n")
        val events = usages(request(file, "val padding = \"$padding\"; val greet = 1\nfun main() = gr|eet\n"))
        assertEquals(listOf("a.kt:1:323 DECLARATION", "a.kt:2:14 USAGE"), events.locations())
    }

    @Test
    fun `hover hint classifies each match like the text provider`() {
        val text = "class Greeter {\n    fun greet(name: String) = name\n}\nfun main() {\n    Greeter().greet(\"x\")\n    val greet = 2\n}\n"
        val file = write("src/Greeter.kt", text)
        val locations = usages(request(file, text.replaceFirst("greet", "gr|eet")))
            .filterIsInstance<UsageEvent.FileUsages>()
            .flatMap { it.locations }
        assertEquals(3, locations.size)
        val lineStarts = listOf(0) + text.indices.filter { text[it] == '\n' }.map { it + 1 }
        locations.forEach { location ->
            val offset = lineStarts[location.match.line - 1] + location.match.startColumn
            val hint = CodeSymbols.hintAt(text, offset, CodeLanguage.KOTLIN)!!
            assertEquals(location.kind == CodeLocationKind.DECLARATION, hint.isDeclaration, "line ${location.match.line}")
        }
    }

    @Test
    fun `goes to the declaration in another file`() {
        write("src/Greeter.kt", "class Greeter {\n    fun greet(name: String) = name\n}\n")
        val main = write("src/Main.kt", "fun main() {\n    Greeter().greet(\"x\")\n}\n")

        val result = runBlocking { service.findDefinitions(request(main, "fun main() {\n    Greeter().gr|eet(\"x\")\n}\n")) }

        val found = assertIs<DefinitionResult.Found>(result)
        assertFalse(found.isExact)
        assertEquals(listOf("src/Greeter.kt:2"), found.locations.map { "${relative(it.file)}:${it.match.line}" })
    }

    @Test
    fun `prefers same-file declarations for unqualified names`() {
        write("b.kt", "val total = 2\n")
        val file = write("a.kt", "fun a() {\n    val total = 1\n    println(total)\n}\n")

        val result = runBlocking { service.findDefinitions(request(file, "fun a() {\n    val total = 1\n    println(to|tal)\n}\n")) }

        assertEquals(listOf("a.kt:2"), assertIs<DefinitionResult.Found>(result).locations.map { "${relative(it.file)}:${it.match.line}" })
    }

    @Test
    fun `reports no definition for unknown languages or missing declarations`() {
        val notes = write("notes.txt", "greet\n")
        val code = write("a.kt", "fun main() = greet()\n")
        runBlocking {
            assertEquals(DefinitionResult.None, service.findDefinitions(request(notes, "gr|eet\n")))
            assertEquals(DefinitionResult.None, service.findDefinitions(request(code, "fun main() = gr|eet()\n")))
        }
    }

    @Test
    fun `ranks same-file candidates nearest above the caret first`() {
        val file = root.resolve("src/a.kt")
        val request = NavigationRequest(root, file, "", 0, line = 10, column = 0, CodeSymbol("x", 0, 1), CodeLanguage.KOTLIN)
        fun at(path: Path, line: Int) = CodeLocation(path, SearchMatch(line, 0, 1, "x", SearchPreview("x", 0, 1, false, false)), CodeLocationKind.DECLARATION)
        val other = root.resolve("lib/z.kt")
        val sibling = root.resolve("src/b.kt")

        val ranked = TextCodeNavigationProvider.rankDefinitions(
            request,
            listOf(at(other, 1), at(file, 12), at(sibling, 3), at(file, 2), at(file, 8)),
        )

        assertEquals(
            listOf("src/a.kt:8", "src/a.kt:2", "src/a.kt:12", "src/b.kt:3", "lib/z.kt:1"),
            ranked.map { "${relative(it.file)}:${it.match.line}" },
        )
    }

    @Test
    fun `whole-symbol check follows each language's identifier rules`() {
        assertFalse(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.JAVASCRIPT, "el", "\$", ""))
        assertTrue(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.KOTLIN, "name", "\"\$", "\""))
        assertFalse(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.RUBY, "valid", "", "?"))
        assertTrue(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.RUBY, "a", "", "!= b"))
        assertFalse(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.RUBY, "cache", "@", ""))
        assertFalse(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.PHP, "name", "echo \$", ";"))
        assertTrue(TextCodeNavigationProvider.isWholeSymbol(CodeLanguage.PHP, "name", "private \$", ";"))
    }

    @Test
    fun `falls through providers that are unavailable`() {
        val file = write("a.kt", "fun greet() = greet()\n")
        val unavailable = FakeProvider("lsp", priority = 10, usages = flowOf(UsageEvent.Unavailable("starting")), definitions = DefinitionResult.Unavailable("starting"))
        val withService = CodeNavigationService(listOf(textProvider, unavailable))
        val request = withService.request(root, file, "fun greet() = greet()\n", 15)!!

        val events = runBlocking { withService.findUsages(request).toList() }
        val definitions = runBlocking { withService.findDefinitions(request) }

        assertEquals(UsageEvent.Started(TextCodeNavigationProvider.ID, false), events.first())
        assertFalse(events.any { it is UsageEvent.Unavailable })
        assertEquals(TextCodeNavigationProvider.ID, assertIs<DefinitionResult.Found>(definitions).providerId)
    }

    @Test
    fun `uses the highest-priority provider that supports the language`() {
        val file = write("a.kt", "fun greet() = 1\n")
        val exact = FakeProvider(
            "lsp",
            priority = 10,
            usages = flowOf(UsageEvent.Started("lsp", true), UsageEvent.Completed(0, false)),
            definitions = DefinitionResult.None,
            languages = setOf(CodeLanguage.KOTLIN),
        )
        val withService = CodeNavigationService(listOf(textProvider))
        withService.register(exact)
        val request = withService.request(root, file, "fun greet() = 1\n", 5)!!

        assertEquals(listOf("lsp", TextCodeNavigationProvider.ID), withService.providersFor(CodeLanguage.KOTLIN, root).map { it.id })
        assertEquals(listOf(TextCodeNavigationProvider.ID), withService.providersFor(CodeLanguage.GO, root).map { it.id })
        assertEquals(UsageEvent.Started("lsp", true), runBlocking { withService.findUsages(request).toList() }.first())
        assertEquals(DefinitionResult.None, runBlocking { withService.findDefinitions(request) })

        withService.unregister("lsp")
        assertEquals(listOf(TextCodeNavigationProvider.ID), withService.providersFor(CodeLanguage.KOTLIN, root).map { it.id })
    }

    @Test
    fun `reports unavailable when no provider answers`() {
        val file = write("a.kt", "fun greet() = 1\n")
        val empty = CodeNavigationService()
        val request = empty.request(root, file, "fun greet() = 1\n", 5)!!
        assertIs<UsageEvent.Unavailable>(runBlocking { empty.findUsages(request).toList() }.single())
        assertIs<DefinitionResult.Unavailable>(runBlocking { empty.findDefinitions(request) })
    }

    private class FakeProvider(
        override val id: String,
        override val priority: Int,
        private val usages: Flow<UsageEvent>,
        private val definitions: DefinitionResult,
        private val languages: Set<CodeLanguage>? = null,
    ) : CodeNavigationProvider {
        override val isExact = true

        override fun supports(language: CodeLanguage?, root: Path) = languages == null || language in languages

        override fun findUsages(request: NavigationRequest, scope: UsageScope) = usages

        override suspend fun findDefinitions(request: NavigationRequest) = definitions
    }
}
