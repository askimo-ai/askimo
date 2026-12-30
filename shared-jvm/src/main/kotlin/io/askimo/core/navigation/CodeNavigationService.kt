/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import io.askimo.core.logging.logger
import io.askimo.core.search.workspace.OpenBufferSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import java.nio.file.Path
import java.util.ServiceLoader
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The single entry point for Go to Definition and Find Usages. Each request goes to the
 * highest-priority provider that supports the file's language; a provider that is
 * unavailable passes the request to the next one. Text search is built in, and more
 * providers (such as language servers) can be added with [register] or a [ServiceLoader]
 * entry for [CodeNavigationProvider].
 */
class CodeNavigationService(providers: List<CodeNavigationProvider> = emptyList()) {
    private val log = logger<CodeNavigationService>()
    private val providers = CopyOnWriteArrayList(providers)

    /** Adds [provider], replacing any provider with the same id. */
    fun register(provider: CodeNavigationProvider) {
        providers.removeIf { it.id == provider.id }
        providers += provider
    }

    fun unregister(id: String) {
        providers.removeIf { it.id == id }
    }

    /** Providers that support [language] in [root], best first. */
    fun providersFor(language: CodeLanguage?, root: Path): List<CodeNavigationProvider> = providers
        .filter { runCatching { it.supports(language, root) }.getOrDefault(false) }
        .sortedByDescending { it.priority }

    /**
     * A request for the symbol at [offset] in [text], the editor's copy of [file], or null when
     * the caret is not on a symbol. [openBuffers] are other unsaved editor documents.
     */
    fun request(
        root: Path,
        file: Path,
        text: String,
        offset: Int,
        openBuffers: List<OpenBufferSnapshot> = emptyList(),
    ): NavigationRequest? {
        val normalizedFile = file.toAbsolutePath().normalize()
        val language = CodeLanguage.fromPath(normalizedFile)?.takeIf { it.isNavigable }
        val symbol = CodeSymbols.at(text, offset, language) ?: return null
        val caret = offset.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', caret - 1) + 1
        val line = 1 + (0 until lineStart).count { text[it] == '\n' }
        return NavigationRequest(
            root = root.toAbsolutePath().normalize(),
            file = normalizedFile,
            text = text,
            offset = caret,
            line = line,
            column = caret - lineStart,
            symbol = symbol,
            language = language,
            openBuffers = openBuffers,
        )
    }

    fun findUsages(request: NavigationRequest, scope: UsageScope = UsageScope.FAMILY): Flow<UsageEvent> = flow {
        emitUsages(request, scope)
    }

    private suspend fun FlowCollector<UsageEvent>.emitUsages(request: NavigationRequest, scope: UsageScope) {
        var reason: String? = null
        for (provider in providersFor(request.language, request.root)) {
            var unavailable: UsageEvent.Unavailable? = null
            provider.findUsages(request, scope).transformWhile { event ->
                if (event is UsageEvent.Unavailable) {
                    unavailable = event
                    false
                } else {
                    emit(event)
                    true
                }
            }.collect { emit(it) }
            val skipped = unavailable ?: return
            log.debug("Find Usages: provider {} is unavailable: {}", provider.id, skipped.reason)
            reason = skipped.reason
        }
        emit(UsageEvent.Unavailable(reason ?: NO_PROVIDER))
    }

    suspend fun findDefinitions(request: NavigationRequest): DefinitionResult {
        var reason: String? = null
        for (provider in providersFor(request.language, request.root)) {
            val result = try {
                provider.findDefinitions(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Go to Definition failed in provider ${provider.id}", e)
                DefinitionResult.Failed(e.message ?: e.javaClass.simpleName, e)
            }
            if (result !is DefinitionResult.Unavailable) return result
            log.debug("Go to Definition: provider {} is unavailable: {}", provider.id, result.reason)
            reason = result.reason
        }
        return DefinitionResult.Unavailable(reason ?: NO_PROVIDER)
    }

    companion object {
        private const val NO_PROVIDER = "No code navigation provider supports this file."

        /** Text search plus any providers found with [ServiceLoader]. */
        val shared: CodeNavigationService by lazy {
            CodeNavigationService(listOf(TextCodeNavigationProvider())).also { service ->
                runCatching { ServiceLoader.load(CodeNavigationProvider::class.java).forEach(service::register) }
                    .onFailure { service.log.warn("Could not load code navigation providers", it) }
            }
        }
    }
}
