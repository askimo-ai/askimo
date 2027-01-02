/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.rag.content.Content
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.rag.query.Query
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.providers.ChatClient
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Decorator that adds intelligent RAG routing to content retrieval.
 *
 * Routes to one of three strategies based on [RAGIntentClassifier]:
 * - [RAGIntent.RAG]    → semantic hybrid search (HybridContentRetriever)
 * - [RAGIntent.SEARCH] → ripgrep over [knowledgeSourcePaths] for pattern/structural queries
 * - [RAGIntent.SKIP]   → empty list, no retrieval
 *
 * @param delegate              The wrapped semantic retriever (HybridContentRetriever).
 * @param classifierChatClient  Chat client used by the [RAGIntentClassifier] to classify each query.
 * @param knowledgeSourcePaths  Root paths of the project's knowledge sources, used for grep search.
 */
class RAGContentProcessor(
    private val delegate: ContentRetriever,
    classifierChatClient: ChatClient,
    private val knowledgeSourcePaths: List<String> = emptyList(),
) : ContentRetriever {

    private val log = logger<RAGContentProcessor>()
    private val classifier = RAGIntentClassifier(classifierChatClient)

    companion object {
        /** Max characters of grep output returned as a single Content chunk. */
        private const val GREP_OUTPUT_LIMIT = 8_000
    }

    override fun retrieve(query: Query): List<Content> {
        val userMessage = query.text()
        val metadata = query.metadata()
        val rawChatMemory = metadata?.chatMemory().orEmpty()
        val conversationHistory = rawChatMemory.filterNot { it is SystemMessage }

        log.debug(
            "Evaluating RAG intent for query: ${userMessage.take(100)}... " +
                "(${conversationHistory.size} conversation messages)",
        )

        val classificationStartTime = System.currentTimeMillis()
        val classification = runBlocking {
            classifier.classify(userMessage, conversationHistory, knowledgeSourcePaths)
        }
        val classificationDuration = System.currentTimeMillis() - classificationStartTime
        log.debug("RAG classification took ${classificationDuration}ms, intent=${classification.intent}")

        return when (classification.intent) {
            RAGIntent.RAG -> {
                log.info("RAG triggered — semantic retrieval")
                retrieveForRag(query, classification)
            }

            RAGIntent.SEARCH -> {
                log.info("SEARCH triggered — grep over ${knowledgeSourcePaths.size} path(s)")
                grepSearch(userMessage, knowledgeSourcePaths)
            }

            RAGIntent.SKIP -> {
                log.info("RAG skipped — direct chat without retrieval")
                emptyList()
            }
        }
    }

    /**
     * Retrieves for a [RAGIntent.RAG]-routed query, expanding into multiple query variants
     * when [classification] carries a paraphrase and/or doc-style rewrite —
     * reusing the one classification LLM call rather than issuing a second one. Falls back to a
     * single-query [ContentRetriever.retrieve] when there are no variants, expansion is disabled,
     * or [delegate] isn't a [HybridContentRetriever] (e.g. a stub in tests).
     */
    private fun retrieveForRag(query: Query, classification: RagClassification): List<Content> {
        if (!AppConfig.rag.isQueryExpansionEnabled) return delegate.retrieve(query)

        val variants = listOfNotNull(classification.paraphrase, classification.docStyle)
            .take(AppConfig.rag.queryExpansionVariants)
        if (variants.isEmpty()) return delegate.retrieve(query)

        val hybrid = delegate as? HybridContentRetriever ?: return delegate.retrieve(query)
        val metadata = query.metadata()
        val allQueries = listOf(query) + variants.map { if (metadata != null) Query.from(it, metadata) else Query.from(it) }
        log.debug("Query expansion: ${variants.size} variant(s) added to the original query")
        return hybrid.retrieveMulti(allQueries)
    }

    /**
     * Searches [paths] for [userMessage]'s key identifier.
     *
     * Strategy (in order):
     * 1. ripgrep (`rg`) via [ProcessBuilderExt] — fastest, cross-platform PATH resolution
     * 2. `grep` via [ProcessBuilderExt] — universal fallback
     * 3. Pure-Kotlin file walk — works even when no external tools are available
     *       (e.g. sandboxed environment, Windows without grep)
     */
    private fun grepSearch(userMessage: String, paths: List<String>): List<Content> {
        if (paths.isEmpty()) return emptyList()

        val searchTerm = extractSearchTerm(userMessage)
        if (searchTerm.isBlank()) return emptyList()

        log.debug("SEARCH: term='$searchTerm' paths=${paths.size}")

        // Try external tools first (rg → grep), fall back to pure Kotlin
        val output = runExternalSearch(searchTerm, paths)
            ?: kotlinSearch(searchTerm, paths)

        return if (output.isBlank()) {
            log.debug("SEARCH: no matches found for '$searchTerm'")
            emptyList()
        } else {
            log.debug("SEARCH: returning ${output.lines().size} match line(s) for '$searchTerm'")
            listOf(Content.from("Search results for \"$searchTerm\" across project files:\n\n$output"))
        }
    }

    /**
     * Attempts to run `rg` or `grep` via [ProcessBuilderExt].
     * Returns stdout on success, null if the tool is unavailable or execution fails.
     */
    private fun runExternalSearch(searchTerm: String, paths: List<String>): String? {
        // Prefer ripgrep; fall back to grep
        val (tool, args) = if (toolAvailable("rg")) {
            "rg" to listOf("--no-heading", "-n", "-i", "--max-count", "5", "--max-filesize", "1M", searchTerm)
        } else if (toolAvailable("grep")) {
            "grep" to listOf("-rn", "-i", "-m", "5", searchTerm)
        } else {
            return null
        }

        return try {
            val cmd = listOf(tool) + args + paths
            val process = ProcessBuilderExt(cmd)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText().take(GREP_OUTPUT_LIMIT)
            process.waitFor()
            output.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            log.debug("SEARCH: external tool '$tool' failed: ${e.message ?: e.javaClass.simpleName}")
            null
        }
    }

    /** Checks whether [toolName] is on PATH using [ProcessBuilderExt]'s resolver. */
    private fun toolAvailable(toolName: String): Boolean = runCatching {
        val resolved = ProcessBuilderExt.resolveCommand(listOf(toolName)).first()
        File(resolved).exists() || resolved == toolName // resolveCommand may return the plain name as fallback
    }.getOrDefault(false)

    /**
     * Pure-Kotlin recursive file search — no external processes.
     * Walks each root in [paths], reads every file (skipping binaries and large
     * files), and collects lines containing [searchTerm] (case-insensitive).
     * Caps at [GREP_OUTPUT_LIMIT] characters and 200 match lines.
     */
    private fun kotlinSearch(searchTerm: String, paths: List<String>): String {
        val matches = KotlinSearchMatches(searchTerm.lowercase())
        for (rootPath in paths) {
            val root = File(rootPath)
            if (!root.exists()) continue
            val files = if (root.isDirectory) root.walkTopDown().filter { it.isFile } else sequenceOf(root)

            for (file in files.filter { it.length() <= 1_048_576L && !isBinaryFile(it) }) {
                matches.scan(file)
                if (matches.isLimitReached()) break
            }
            if (matches.isLimitReached()) break
        }
        return matches.result()
    }

    private class KotlinSearchMatches(private val termLower: String) {
        private val matchLines = mutableListOf<String>()
        private var totalChars = 0

        fun isLimitReached(): Boolean = matchLines.size >= 200 || totalChars >= GREP_OUTPUT_LIMIT

        fun result(): String = matchLines.joinToString("\n")

        fun scan(file: File) {
            try {
                file.bufferedReader().useLines { lines ->
                    for ((lineIdx, line) in lines.withIndex()) {
                        if (line.lowercase().contains(termLower)) {
                            val entry = "${file.absolutePath}:${lineIdx + 1}: $line"
                            matchLines.add(entry)
                            totalChars += entry.length + 1
                            if (isLimitReached()) break
                        }
                    }
                }
            } catch (_: Exception) { /* skip unreadable files */ }
        }
    }

    /** Heuristic binary detection: check first 512 bytes for null bytes. */
    private fun isBinaryFile(file: File): Boolean = runCatching {
        file.inputStream().use { stream ->
            val buf = ByteArray(512)
            val read = stream.read(buf)
            buf.take(read).any { it == 0.toByte() }
        }
    }.getOrDefault(false)

    /**
     * Extracts a compact search term from the user's natural language message.
     * Prefers camelCase/PascalCase identifiers, annotation names, or quoted strings.
     * Falls back to the longest word if none found.
     */
    private fun extractSearchTerm(message: String): String {
        // 1. Quoted string: "groupId" or 'groupId'
        val quoted = Regex("""["']([^"']{2,60})["']""").find(message)?.run { groupValues[1] }
        if (!quoted.isNullOrBlank()) return quoted

        // 2. @Annotation or annotation-like token
        val annotation = Regex("""@(\w{2,40})""").find(message)?.run { groupValues[1] }
        if (!annotation.isNullOrBlank()) return annotation

        // 3. CamelCase / PascalCase identifier (e.g. KafkaConsumer, groupId)
        val camel = Regex("""\b([A-Z][a-z]+[A-Za-z0-9]{1,40}|[a-z]+[A-Z][A-Za-z0-9]{1,40})\b""")
            .findAll(message).maxByOrNull { it.value.length }?.value
        if (!camel.isNullOrBlank()) return camel

        // 4. Longest plain word ≥ 4 chars
        return message.split(Regex("\\W+"))
            .filter { it.length >= 4 }
            .maxByOrNull { it.length }.orEmpty()
    }
}
