/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.providers.ChatClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.milliseconds

/**
 * The routing decision returned by [RAGIntentClassifier].
 *
 * - [RAG]    – semantic vector+keyword search over the knowledge base
 * - [SEARCH] – structural/pattern grep search over knowledge source paths
 * - [SKIP]   – no retrieval needed; answer directly
 */
enum class RAGIntent { RAG, SEARCH, SKIP }

/**
 * Result of [RAGIntentClassifier.classify]: the routing decision plus, when [intent] is
 * [RAGIntent.RAG] and query expansion is enabled (`rag.md` Section 5), up to two additional
 * query rewrites extracted from the same classification response (no extra LLM call):
 *
 * @property intent How the user's message should be answered: with retrieval, search, or directly.
 * @property paraphrase Same question, reworded with different vocabulary (synonym/terminology
 *   mismatch, e.g. "retry logic" ↔ "backoff policy").
 * @property docStyle Declarative, heading/summary-style rewrite of the query's topic — the way
 *   a document heading or the Section 1b document summary would describe it, dropping question
 *   framing (HyDE/Query2Doc-style). Both are `null` when absent, disabled, or the model didn't
 *   produce one (tolerated, not an error).
 */
data class RagClassification(
    val intent: RAGIntent,
    val paraphrase: String? = null,
    val docStyle: String? = null,
)

/**
 * Determines how to retrieve project context for the user's message.
 * Returns a tri-state [RAGIntent] instead of a boolean so that pattern queries
 * (find all X, list all Y) can be routed to grep-based search rather than
 * semantic vector retrieval.
 */
class RAGIntentClassifier(
    private val classifierChatClient: ChatClient,
) {
    private val log = logger<RAGIntentClassifier>()

    companion object {
        private const val CLASSIFICATION_TIMEOUT_MS = 5000L
    }

    /**
     * Classifies the retrieval intent for [userMessage], and — when query expansion is enabled
     * (`AppConfig.rag.queryExpansionEnabled`) and the intent is [RAGIntent.RAG] — extracts the
     * additional PARAPHRASE/DOC_STYLE query rewrites from the same response (`rag.md` Section 5).
     *
     * @param userMessage            The current user message.
     * @param conversationHistory    Recent conversation context.
     * @param knowledgeSourcePaths   Searchable root paths from the active project (used to inform SEARCH routing).
     * @return [RagClassification] routing decision plus optional query rewrites.
     */
    suspend fun classify(
        userMessage: String,
        conversationHistory: List<ChatMessage>,
        knowledgeSourcePaths: List<String> = emptyList(),
    ): RagClassification = try {
        val prompt = buildPrompt(userMessage, conversationHistory, knowledgeSourcePaths)

        val response = withTimeout(CLASSIFICATION_TIMEOUT_MS.milliseconds) {
            classifierChatClient.sendMessage(prompt)
        }

        val result = parseClassification(response)

        log.debug("RAG Classification: ${result.intent} (response: $response)")
        result
    } catch (e: Exception) {
        if (e is CancellationException) currentCoroutineContext().ensureActive()
        // Still active => it was our withTimeout() expiring, handled below like any other failure.
        log.warn("Intent classification failed: ${e.message ?: e.javaClass.simpleName}. Defaulting to RAG", e)
        RagClassification(RAGIntent.RAG)
    }

    /**
     * Parses the classifier's full response into a [RagClassification]: the intent (tolerating
     * both the new `INTENT: <word>` labeled line and the legacy bare-word format — see
     * [parseIntent]), plus `PARAPHRASE:`/`DOC_STYLE:` labeled lines when present. Never throws —
     * any missing/malformed piece simply resolves to `null` (or [RAGIntent.RAG] for the intent).
     */
    private fun parseClassification(response: String): RagClassification {
        val lines = response.lines()
        val intentLine = lines.firstOrNull { it.trim().uppercase().startsWith("INTENT:") }
        val intent = if (intentLine != null) {
            parseIntent(intentLine.substringAfter(":"))
        } else {
            parseIntent(response)
        }

        // Rewrites are only meaningful for RAG-routed queries — a model occasionally echoing
        // them alongside SEARCH/SKIP (it shouldn't, per the prompt) is ignored rather than
        // surfaced, since nothing downstream consumes them for those intents anyway.
        if (intent != RAGIntent.RAG) return RagClassification(intent)

        return RagClassification(
            intent = intent,
            paraphrase = extractLabeledLine(lines, "PARAPHRASE"),
            docStyle = extractLabeledLine(lines, "DOC_STYLE"),
        )
    }

    /** Finds the first line starting with `"$label:"` (case-insensitive) and returns its
     *  trimmed value, or `null` if absent/blank. */
    private fun extractLabeledLine(lines: List<String>, label: String): String? {
        val line = lines.firstOrNull { it.trim().uppercase().startsWith("$label:") } ?: return null
        return line.substringAfter(":").trim().takeIf { it.isNotBlank() }
    }

    /**
     * Parses the classifier model's raw response into a [RAGIntent], tolerating the kind of
     * chatty/non-compliant output smaller local models (e.g. via `llama-server`) tend to produce
     * instead of the requested single word — e.g. "I'll classify this as RAG because..." or
     * "**SEARCH**". Falls back to [RAGIntent.RAG] (the safest option — it still runs the real
     * hybrid retriever) when no intent keyword can be found at all, rather than silently
     * skipping retrieval or misrouting to a raw grep dump.
     */
    private fun parseIntent(response: String): RAGIntent {
        val normalized = response.trim().uppercase()

        // Fast path: exact match (what well-behaved models return).
        when (normalized) {
            "RAG" -> return RAGIntent.RAG
            "SEARCH" -> return RAGIntent.SEARCH
            "SKIP" -> return RAGIntent.SKIP
        }

        // Fallback: find every standalone keyword occurrence (handles "**SEARCH**",
        // "Intent: RAG.", markdown, trailing punctuation, etc.). Only accept it when exactly
        // one *distinct* keyword appears — taking the first match would misclassify responses
        // that restate all options before answering (e.g. "Options: RAG, SEARCH, SKIP. Answer:
        // SEARCH" would wrongly resolve to RAG).
        val matches = Regex("""\b(RAG|SEARCH|SKIP)\b""").findAll(normalized)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
        val match = matches.singleOrNull()

        return when (match) {
            "RAG" -> RAGIntent.RAG

            "SEARCH" -> RAGIntent.SEARCH

            "SKIP" -> RAGIntent.SKIP

            else -> {
                log.warn("Could not parse RAG intent from classifier response, defaulting to RAG: $response")
                RAGIntent.RAG
            }
        }
    }

    private fun buildPrompt(
        userMessage: String,
        history: List<ChatMessage>,
        knowledgeSourcePaths: List<String>,
    ): String {
        val recentContext = if (history.isEmpty()) {
            "No previous conversation"
        } else {
            history.takeLast(4).joinToString("\n") { message ->
                val role = when {
                    message.type().name.contains("USER") -> "User"
                    message.type().name.contains("AI") -> "AI"
                    else -> message.type().name
                }
                val text = message.getTextContent()
                val content = text.take(150)
                "$role: $content${if (text.length > 150) "..." else ""}"
            }
        }

        val pathsSection = if (knowledgeSourcePaths.isEmpty()) {
            ""
        } else {
            "\nSearchable knowledge source paths:\n" +
                knowledgeSourcePaths.joinToString("\n") { "- $it" } + "\n"
        }

        val responseInstructions = if (AppConfig.rag.isQueryExpansionEnabled) {
            """
            Respond in this format:
            INTENT: <RAG, SEARCH, or SKIP>
            If classifying as RAG, also provide:
            PARAPHRASE: <same question, reworded with different terminology>
            DOC_STYLE: <rewrite as a short declarative phrase, the way a document heading or
                       summary would describe this topic — no question words, no "I"/"you">

            Example:
            Message: "How do I handle my account payments?"
            INTENT: RAG
            PARAPHRASE: What is the process for managing payments on my account?
            DOC_STYLE: Payment processing steps for account holders
            """.trimIndent()
        } else {
            "Respond with exactly one word: RAG, SEARCH, or SKIP"
        }

        return """
            You are a retrieval router. Classify how to retrieve context for the user's message.

            The knowledge base contains: project-specific code, documentation, configs, and domain content.
            It does NOT contain: general programming knowledge, math, world facts, or language tasks.
            $pathsSection
            Recent conversation (last 4 turns):
            $recentContext

            Current message: "$userMessage"

            Classify as exactly one of: RAG, SEARCH, or SKIP

            SKIP when:
            - Casual chat, greetings, thanks ("ok", "got it", "thanks")
            - Pure math or logic ("calculate", "sort", "convert")
            - Universally known concepts any engineer/user would know regardless of project
              ("what is a HashMap?", "what is a design pattern?", "explain what a coroutine is")
            - Modifying, summarizing, or reformatting the AI's previous response
            - The answer was clearly given in the last 2 AI turns above
            - Creative writing, jokes, unrelated tasks

            SEARCH when (pattern/structural queries over project files):
            - "find all X", "list all Y", "which files contain Z"
            - "where is annotation/decorator X used?"
            - "how many classes implement X?"
            - "show all usages of X"
            - Looking for a specific pattern, token, or identifier across the codebase

            RAG when (semantic/conceptual queries):
            - "How does [project-specific thing] work?"
            - "Where is [feature] implemented?" (needs understanding, not just grep)
            - "What configuration does X use?"
            - "Explain [concept in the project]"
            - Any question where the answer requires understanding context, not just finding text
            - The message uses a specific named term, feature, or product (e.g. "sales ready
              product") that is NOT universal/dictionary knowledge — treat unfamiliar jargon as
              likely project-specific even when no project/context name is mentioned explicitly

            Examples:
            Message: "How does the payment service handle retries?" → RAG
            Message: "Find all Kafka consumer group IDs" → SEARCH
            Message: "List all classes that implement RetryPolicy" → SEARCH
            Message: "What is a design pattern?" → SKIP
            Message: "Can you make that shorter?" → SKIP
            Message: "Where is the Kafka consumer configured?" → RAG
            Message: "Thanks, that helps" → SKIP
            Message: "What does OrderService.process() do?" → RAG
            Message: "Which files use @Transactional?" → SEARCH
            Message: "Explain what a coroutine is" → SKIP
            Message: "Explain me what is the sales ready product" → RAG

            $responseInstructions
        """.trimIndent()
    }

    private fun ChatMessage.getTextContent(): String = when (this) {
        is UserMessage -> this.singleText() ?: ""
        is AiMessage -> this.text() ?: ""
        is SystemMessage -> this.text() ?: ""
        else -> ""
    }
}
