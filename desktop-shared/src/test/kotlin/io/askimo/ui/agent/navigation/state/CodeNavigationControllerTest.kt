/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation.state

import androidx.compose.ui.unit.IntOffset
import io.askimo.core.language.CodeLanguage
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.navigation.CodeLocationKind
import io.askimo.core.navigation.CodeNavigationProvider
import io.askimo.core.navigation.CodeNavigationService
import io.askimo.core.navigation.DefinitionResult
import io.askimo.core.navigation.NavigationRequest
import io.askimo.core.navigation.TextCodeNavigationProvider
import io.askimo.core.navigation.UsageEvent
import io.askimo.core.navigation.UsageScope
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.WorkspaceSearchBuffer
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.CodeNavigationNotice
import io.askimo.ui.agent.navigation.model.DefinitionChooser
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.navigation.model.UsagesStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class CodeNavigationControllerTest {

    @TempDir
    lateinit var root: Path

    private val text = "class Foo\nval x = Foo()\n"
    private val usageOffset = text.indexOf("Foo()") + 1
    private val declarationOffset = text.indexOf("Foo") + 1

    @Test
    fun `go to definition opens a single candidate without showing usages`() {
        val declaration = location("src/Foo.kt", line = 1, column = 6)
        val opened = mutableListOf<CodeLocation>()
        withController(FakeProvider(definitions = { found(declaration) })) { controller, _ ->
            assertTrue(controller.goToDefinition(target(usageOffset), opened::add))
            awaitUntil { opened.isNotEmpty() }

            assertEquals(listOf(declaration), opened)
            assertFalse(controller.isUsagesVisible)
            assertFalse(controller.hasUsages)
            assertNull(controller.chooser)
            assertFalse(controller.isResolvingDefinition)
        }
    }

    @Test
    fun `go to definition with several candidates offers a chooser at the caret`() {
        val candidates = listOf(location("a/Foo.kt", 1, 6), location("b/Foo.kt", 3, 6))
        val opened = mutableListOf<CodeLocation>()
        withController(FakeProvider(definitions = { found(*candidates.toTypedArray()) })) { controller, _ ->
            controller.goToDefinition(target(usageOffset, anchor = IntOffset(10, 20)), opened::add)
            awaitUntil { controller.chooser != null }

            assertEquals(DefinitionChooser("Foo", candidates, IntOffset(10, 20)), controller.chooser)
            assertTrue(opened.isEmpty())

            controller.dismissChooser()
            assertNull(controller.chooser)
        }
    }

    @Test
    fun `without a declaration go to definition shows usages with a notice, caret file first`() {
        val provider = FakeProvider(
            definitions = { DefinitionResult.None },
            usages = { _, _ ->
                emit(UsageEvent.Started("fake", isExact = false))
                emit(UsageEvent.FileUsages(root.resolve("a/B.kt"), listOf(location("a/B.kt", 4, 2, CodeLocationKind.USAGE))))
                emit(
                    UsageEvent.FileUsages(
                        root.resolve(MAIN),
                        listOf(location(MAIN, 1, 6), location(MAIN, 2, 8, CodeLocationKind.USAGE)),
                    ),
                )
                emit(UsageEvent.Completed(count = 3, isTruncated = false))
            },
        )
        withController(provider) { controller, _ ->
            controller.goToDefinition(target(usageOffset)) { error("Nothing to open") }
            awaitUntil { controller.status == UsagesStatus.COMPLETED && controller.results.isNotEmpty() }

            assertEquals(CodeNavigationNotice.NoDeclaration("Foo"), controller.notice)
            assertTrue(controller.isUsagesVisible)
            assertEquals(listOf(MAIN, "a/B.kt"), controller.results.map { it.relativePath })
            assertEquals(3, controller.usageCount)
            val mainResult = controller.results.first()
            assertTrue(controller.isDeclaration(mainResult.path, mainResult.matches[0]))
            assertFalse(controller.isDeclaration(mainResult.path, mainResult.matches[1]))
            assertEquals(listOf(UsageScope.FAMILY), provider.usageScopes)
        }
    }

    @Test
    fun `go to definition on the declaration itself shows its usages`() {
        withController(FakeProvider(definitions = { found(location(MAIN, line = 1, column = 6)) })) { controller, _ ->
            controller.goToDefinition(target(declarationOffset)) { error("Already on the declaration") }
            awaitUntil { controller.status == UsagesStatus.COMPLETED && controller.hasUsages }

            assertTrue(controller.isUsagesVisible)
            assertNull(controller.notice)
        }
    }

    @Test
    fun `a failed lookup falls back to usages and keeps the reason`() {
        withController(FakeProvider(definitions = { DefinitionResult.Failed("index broken") })) { controller, _ ->
            controller.goToDefinition(target(usageOffset)) { error("Nothing to open") }
            awaitUntil { controller.hasUsages && controller.status == UsagesStatus.COMPLETED }

            assertEquals(CodeNavigationNotice.DefinitionFailed("Foo", "index broken"), controller.notice)
        }
    }

    @Test
    fun `hover preview says where the declaration is, how many there are, or that there is none`() {
        val declaration = location("src/Foo.kt", line = 1, column = 6)
        val several = listOf(declaration, location("b/Foo.kt", 3, 6))
        fun preview(result: DefinitionResult, offset: Int = usageOffset): DefinitionPreview {
            var preview: DefinitionPreview? = null
            withController(FakeProvider(definitions = { result })) { controller, _ -> preview = controller.previewDefinition(target(offset)) }
            return preview!!
        }

        assertEquals(DefinitionPreview.Found(listOf(declaration), "src/Foo.kt"), preview(found(declaration)))
        assertEquals(several, (preview(found(*several.toTypedArray())) as DefinitionPreview.Found).locations)
        assertEquals(DefinitionPreview.None, preview(DefinitionResult.None))
        assertEquals(DefinitionPreview.None, preview(found()))
        assertEquals(DefinitionPreview.Unknown, preview(DefinitionResult.Failed("index broken")))
        assertEquals(DefinitionPreview.Unknown, preview(DefinitionResult.Unavailable("starting")))
        // The hovered name is the declaration found.
        assertEquals(DefinitionPreview.Unknown, preview(found(location(MAIN, line = 1, column = 6)), declarationOffset))
        assertEquals(DefinitionPreview.Unknown, preview(DefinitionResult.None, offset = text.length))
    }

    @Test
    fun `go to definition reuses the lookup of a hover preview, finished or still running`() {
        val declaration = location("src/Foo.kt", line = 1, column = 6)
        val provider = FakeProvider(definitions = { found(declaration) })
        val opened = mutableListOf<CodeLocation>()
        withController(provider) { controller, _ ->
            controller.previewDefinition(target(usageOffset))
            controller.goToDefinition(target(usageOffset), opened::add)

            // Answered from the cache before returning.
            assertEquals(listOf(declaration), opened)
            assertEquals(1, provider.definitionRequests)
        }

        val gate = CompletableDeferred<Unit>()
        val slow = FakeProvider(
            definitions = {
                gate.await()
                found(declaration)
            },
        )
        opened.clear()
        withController(slow) { controller, _ ->
            val hover = launch(start = CoroutineStart.UNDISPATCHED) { controller.previewDefinition(target(usageOffset)) }
            awaitUntil { slow.definitionRequests == 1 }
            controller.goToDefinition(target(usageOffset), opened::add)
            // The pointer leaves the symbol after the click; the click still needs the lookup.
            hover.cancel()
            gate.complete(Unit)
            awaitUntil { opened.isNotEmpty() }

            assertEquals(listOf(declaration), opened)
            assertEquals(1, slow.definitionRequests)
        }
    }

    @Test
    fun `a lookup nobody waits for any more is cancelled`() {
        val cancelled = CompletableDeferred<Unit>()
        val provider = FakeProvider(
            definitions = {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            },
        )
        withController(provider) { controller, _ ->
            val hover = launch(start = CoroutineStart.UNDISPATCHED) { controller.previewDefinition(target(usageOffset)) }
            awaitUntil { provider.definitionRequests == 1 }
            hover.cancel()
            withTimeout(TIMEOUT_MILLIS) { cancelled.await() }

            // Hovering again starts over instead of waiting on the cancelled lookup.
            launch(start = CoroutineStart.UNDISPATCHED) { controller.previewDefinition(target(usageOffset)) }
            awaitUntil { provider.definitionRequests == 2 }
        }
    }

    @Test
    fun `an unsaved edit or an old answer starts a new lookup`() {
        val provider = FakeProvider(definitions = { found(location("src/Foo.kt", line = 1, column = 6)) })
        var buffers = listOf(WorkspaceSearchBuffer(root.resolve("src/Foo.kt").toString(), "class Foo\n", emptyFlow()))
        var now = 0L
        withController(provider, openBuffers = { buffers }, clock = { now }) { controller, _ ->
            controller.previewDefinition(target(usageOffset))
            controller.previewDefinition(target(usageOffset))
            assertEquals(1, provider.definitionRequests)

            buffers = listOf(WorkspaceSearchBuffer(root.resolve("src/Foo.kt").toString(), "class Foo(val id: Int)\n", emptyFlow()))
            controller.previewDefinition(target(usageOffset))
            assertEquals(2, provider.definitionRequests)

            now += DEFINITION_CACHE_TTL_MILLIS + 1
            controller.previewDefinition(target(usageOffset))
            assertEquals(3, provider.definitionRequests)
        }
    }

    @Test
    fun `nothing happens when the caret is not on a symbol`() {
        val provider = FakeProvider()
        withController(provider) { controller, _ ->
            val blank = target(offset = text.length)

            assertFalse(controller.goToDefinition(blank) { error("No symbol") })
            assertFalse(controller.findUsages(blank))
            assertFalse(controller.hasUsages)
            assertEquals(0, controller.searchCount)
            assertEquals(0, provider.definitionRequests)
        }
    }

    @Test
    fun `changing the scope searches again and closing forgets the usages`() {
        val provider = FakeProvider()
        withController(provider) { controller, _ ->
            controller.findUsages(target(usageOffset))
            awaitUntil { controller.status == UsagesStatus.COMPLETED }

            controller.changeScope(UsageScope.ALL)
            awaitUntil { provider.usageScopes.size == 2 && controller.status == UsagesStatus.COMPLETED }
            assertEquals(listOf(UsageScope.FAMILY, UsageScope.ALL), provider.usageScopes)
            assertEquals(2, controller.searchCount)

            controller.closeUsages()
            assertFalse(controller.hasUsages)
            assertFalse(controller.isUsagesVisible)
            controller.showUsages()
            assertFalse(controller.isUsagesVisible)
        }
    }

    @Test
    fun `stopping a running search keeps it stopped`() {
        val provider = FakeProvider(
            usages = { _, _ ->
                emit(UsageEvent.Started("fake", isExact = false))
                awaitCancellation()
            },
        )
        withController(provider) { controller, _ ->
            controller.findUsages(target(usageOffset))
            awaitUntil { provider.usageScopes.isNotEmpty() }
            assertEquals(UsagesStatus.SEARCHING, controller.status)

            controller.stop()
            assertEquals(UsagesStatus.STOPPED, controller.status)
            delay(50)
            assertEquals(UsagesStatus.STOPPED, controller.status)
        }
    }

    @Test
    fun `go to definition finds the declaration in another file with the text provider`() {
        val declarationFile = root.resolve("src/Foo.kt")
        Files.createDirectories(declarationFile.parent)
        Files.writeString(declarationFile, "package demo\n\nclass Foo\n")
        val usageText = "val x = Foo()\n"
        Files.writeString(root.resolve(MAIN), usageText)
        val opened = mutableListOf<CodeLocation>()
        withController(TextCodeNavigationProvider()) { controller, _ ->
            val usage = AgentEditorNavigationTarget(root.resolve(MAIN).toString(), usageText, usageText.indexOf("Foo"))
            controller.goToDefinition(usage, opened::add)
            awaitUntil { opened.isNotEmpty() }

            assertEquals(declarationFile.toAbsolutePath().normalize(), opened.single().file)
            assertEquals(3, opened.single().match.line)
            assertFalse(controller.hasUsages)
        }
    }

    private fun target(offset: Int, anchor: IntOffset? = null) = AgentEditorNavigationTarget(root.resolve(MAIN).toString(), text, offset, anchor)

    private fun location(
        path: String,
        line: Int,
        column: Int,
        kind: CodeLocationKind = CodeLocationKind.DECLARATION,
    ) = CodeLocation(
        file = root.resolve(path).toAbsolutePath().normalize(),
        match = SearchMatch(
            line = line,
            startColumn = column,
            endColumn = column + 3,
            matchedText = "Foo",
            preview = SearchPreview("class Foo", matchStart = 6, matchEnd = 9, isCutAtStart = false, isCutAtEnd = false),
        ),
        kind = kind,
    )

    private fun found(vararg locations: CodeLocation) = DefinitionResult.Found("fake", isExact = false, locations.toList())

    private fun withController(
        provider: CodeNavigationProvider,
        openBuffers: (Path) -> List<WorkspaceSearchBuffer> = { emptyList() },
        clock: () -> Long = System::currentTimeMillis,
        block: suspend CoroutineScope.(CodeNavigationController, CodeNavigationService) -> Unit,
    ) = runBlocking {
        // Same thread as the test, like the UI thread in the app; not a child, so runBlocking doesn't wait for it.
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val service = CodeNavigationService(listOf(provider))
        val controller = CodeNavigationController(root.toFile(), scope, service, openBuffers, clock)
        try {
            scope.block(controller, service)
        } finally {
            controller.dispose()
            scope.cancel()
        }
    }

    private suspend fun awaitUntil(condition: () -> Boolean) {
        withTimeout(TIMEOUT_MILLIS) { while (!condition()) delay(POLL_MILLIS) }
    }

    /** A provider that answers every language with canned results. */
    class FakeProvider(
        private val definitions: suspend (NavigationRequest) -> DefinitionResult = { DefinitionResult.None },
        private val usages: suspend FlowCollector<UsageEvent>.(NavigationRequest, UsageScope) -> Unit = { _, _ ->
            emit(UsageEvent.Started("fake", isExact = false))
            emit(UsageEvent.Completed(count = 0, isTruncated = false))
        },
    ) : CodeNavigationProvider {
        override val id = "fake"
        override val priority = 0
        override val isExact = false
        val usageScopes = mutableListOf<UsageScope>()
        var definitionRequests = 0
            private set

        override fun supports(language: CodeLanguage?, root: Path) = true

        override fun findUsages(request: NavigationRequest, scope: UsageScope): Flow<UsageEvent> = flow {
            usageScopes += scope
            usages(request, scope)
        }

        override suspend fun findDefinitions(request: NavigationRequest): DefinitionResult {
            definitionRequests++
            return definitions(request)
        }
    }

    private companion object {
        const val MAIN = "src/Main.kt"
        const val TIMEOUT_MILLIS = 5_000L
        const val POLL_MILLIS = 5L
    }
}
