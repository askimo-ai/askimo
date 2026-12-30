/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.ChatMessageType
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.memory.ChatMemory
import io.askimo.core.chat.domain.SessionMemory
import io.askimo.core.chat.repository.SessionMemoryRepository
import io.askimo.core.chat.repository.UserMemoryRepository
import io.askimo.core.config.AppConfig
import io.askimo.core.config.MemoryConfig
import io.askimo.core.context.AppContext
import io.askimo.core.context.MessageRole
import io.askimo.core.logging.logger
import io.askimo.core.providers.ModelCapabilitiesCache
import io.askimo.core.providers.getSummary
import io.askimo.core.providers.getUserMemoryFacts
import io.askimo.core.util.JsonUtils.json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock

/**
 * Memory pressure level — updated reactively after every add(), batch load, and post-summarization.
 *
 * - [NORMAL]   — below 70 % of the effective budget; no action needed.
 * - [WARNING]  — 70–90 %; UI shows a soft dismissible banner and highlights the memory chip.
 * - [CRITICAL] — above 90 %; UI shows a persistent banner; manual compress is strongly advised.
 */
enum class MemoryPressureLevel { NORMAL, WARNING, CRITICAL }

/**
 * Structured summary format for conversation analysis
 */
@Serializable
data class SessionConversationSummary(
    val keyFacts: Map<String, String> = emptyMap(),
    val mainTopics: List<String> = emptyList(),
    val recentContext: String = "",
)

/**
 * Compact summary of stable facts about the user, extracted from conversations.
 * Accumulated across all sessions — project-agnostic.
 *
 * @property facts Stable user facts: role, preferences, tech stack, constraints, etc.
 *                 Max [MAX_USER_FACTS] entries. Oldest entries are dropped when full.
 */
@Serializable
data class UserMemorySummary(
    val facts: Map<String, String> = emptyMap(),
) {
    /**
     * Merge [incoming] facts into this summary.
     *
     * - New keys are added directly.
     * - Existing keys always **append** the new value as comma-separated if not already present.
     * - If total entries exceed [MAX_USER_FACTS], oldest (by insertion order) are dropped.
     */
    fun merge(incoming: Map<String, String>): UserMemorySummary {
        val merged = LinkedHashMap<String, String>(facts)
        incoming.forEach { (k, v) ->
            val existing = merged[k]
            merged[k] = if (existing != null) {
                val existingItems = existing.split(",").map { it.trim().lowercase() }
                val newItems = v.split(",").map { it.trim() }.filter { it.isNotBlank() }
                val toAdd = newItems.filter { it.lowercase() !in existingItems }
                if (toAdd.isEmpty()) existing else "$existing, ${toAdd.joinToString(", ")}"
            } else {
                v
            }
        }
        val trimmed = if (merged.size > MAX_USER_FACTS) {
            merged.entries.drop(merged.size - MAX_USER_FACTS).associate { it.toPair() }
        } else {
            merged
        }
        return copy(facts = trimmed)
    }

    companion object {
        const val MAX_USER_FACTS = 20
    }
}

/**
 * Token-aware summarizing memory that keeps recent messages verbatim while compressing
 * older history into a structured summary to stay within model context limits.
 *
 * ## Memory budget
 *
 * The total context window is split into three fixed allocations:
 *
 * ```
 * ┌─────────────────────────────────────────────────────────┐
 * │  Context window  (e.g. 128 000 tokens)                  │
 * ├──────────────────┬──────────────────┬───────────────────┤
 * │  History memory  │  Current request │  AI response      │
 * │  40 %  (51 200)  │  40 %  (51 200)  │  20 %  (25 600)   │
 * └──────────────────┴──────────────────┴───────────────────┘
 * ```
 *
 * ## Summarization trigger
 *
 * Summarization fires when the in-memory token estimate exceeds
 * `maxTokens × summarizationThreshold` (default **0.4** = 16 % of the full
 * context window). Firing at 40 % of the memory budget keeps the usage curve
 * flat and avoids large spikes just before each summarization cycle.
 *
 * ## What gets summarized
 *
 * The last `protectedRecentTurns` messages are always kept verbatim so the AI
 * always sees full-fidelity context for the most recent exchanges. Of the
 * remaining candidates, `summarizationPruneFraction` are compressed
 * and pruned oldest-first each cycle, creating generous breathing room before
 * the next trigger fires.
 *
 * Example with 20 messages:
 * ```
 * Messages:  1  2  3  4  5  6  7  8  9 | 10 11 12 13 14 | 15 16 17 18 19 20
 *            ←──── pruned this cycle ───→  ←── deferred ──→  ←── protected ──→
 * ```
 * - Protected (always verbatim): messages 15–20  (last 6)
 * - Candidates (eligible for pruning): messages 1–14  (20 − 6)
 * - Pruned this cycle: messages 1–9  (65 % of 14 ≈ 9, oldest first)
 * - Deferred to next cycle: messages 10–14  (the remaining 35 % of candidates
 *   that the 65 % fraction did not reach — they will be first in line next time)
 *
 * ## Token estimator
 *
 * Uses `word_count × 1.75` — a conservative multiplier that accounts for code
 * blocks, JSON, URLs, and non-ASCII content which tokenize at much higher ratios
 * than plain prose. Overshooting slightly is safe; undershooting silently exceeds
 * the budget.
 *
 * @param appContext The application context for accessing model information
 * @param sessionId The session ID this memory belongs to (required for persistence)
 * @param sessionMemoryRepository Repository for persisting memory state (required)
 * @param userMemoryRepository Optional store that stable user facts extracted during summarization are merged into; null disables it
 * @param tokenEstimator Function to estimate token count for a message (default: words × 1.75)
 * @param asyncSummarization Whether to run summarization asynchronously (default true; set false in tests only)
 * @param summarizationTimeoutSeconds Timeout for summarization operations in seconds (default 300)
 */
class TokenAwareSummarizingMemory(
    private val appContext: AppContext,
    private val sessionId: String,
    private val sessionMemoryRepository: SessionMemoryRepository,
    private val userMemoryRepository: UserMemoryRepository? = null,
    private val tokenEstimator: (ChatMessage) -> Int = defaultTokenEstimator(),
    asyncSummarization: Boolean = true,
    private val summarizationTimeoutSeconds: Long = 300,
) : ChatMemory,
    AutoCloseable {

    private val chatClient = appContext.createUtilityClient()

    private val executorService: ExecutorService = if (asyncSummarization) {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "memory-summarizer").apply {
                isDaemon = true
            }
        }
    } else {
        Executors.newSingleThreadExecutor()
    }
    private val messages = Collections.synchronizedList(mutableListOf<ChatMessage>())

    @Volatile private var structuredSummary: SessionConversationSummary? = null

    @Volatile private var basicSummary: String? = null

    // AtomicBoolean is used as the cross-thread "in progress" guard.
    // Using AtomicBoolean.compareAndSet avoids the permanent-lock bug.
    private val summarizationInProgress = AtomicBoolean(false)

    /**
     * Counts messages added since the last successful summarization cycle (or since load).
     * Zero means the in-memory state is already fully summarized; no AI call is needed on eviction.
     */
    private val messagesSinceLastSummary = AtomicInteger(0)

    private val _pressureLevel = MutableStateFlow(MemoryPressureLevel.NORMAL)

    /**
     * Reactive memory pressure — updated after every [add], [loadFromFilteredMemory],
     * [importState], and after each summarization cycle completes.
     *
     * Collect this in the UI layer (e.g. ChatViewModel) to drive banners and chip colour.
     */
    val pressureLevel: StateFlow<MemoryPressureLevel> = _pressureLevel.asStateFlow()

    private val _utilization = MutableStateFlow(0f)
    val utilization: StateFlow<Float> = _utilization.asStateFlow()

    private val _usedTokens = MutableStateFlow(0)

    /** Reactive estimated token count currently held in memory. Updated on every mutation. */
    val usedTokens: StateFlow<Int> = _usedTokens.asStateFlow()

    private val _budgetTokens = MutableStateFlow(0)

    /** Reactive effective token budget (maxTokens minus emergency reserve). Updated on every mutation. */
    val budgetTokens: StateFlow<Int> = _budgetTokens.asStateFlow()

    private val _isSummarizing = MutableStateFlow(false)

    /**
     * Reactive flag reflecting whether a summarization cycle (normal threshold-triggered or
     * user-initiated [forceCompact]) is currently running in the background.
     *
     * Collect this in the UI layer to drive "Compressing…" spinners accurately — it stays
     * true for the entire duration of the async cycle, not just an arbitrary delay.
     */
    val isSummarizing: StateFlow<Boolean> = _isSummarizing.asStateFlow()

    private val _isContextSizeLearned = MutableStateFlow(false)

    /**
     * Whether the context size used for memory budgeting has been verified at runtime
     * (loaded from the persistent capabilities cache or from a context-reduction cycle).
     *
     * When false the system is using the provider's default value, which may be very
     * different from the actual model limit — especially for small local models.
     * The UI should show an indeterminate "?" state instead of a potentially misleading %.
     */
    val isContextSizeLearned: StateFlow<Boolean> = _isContextSizeLearned.asStateFlow()

    private val log = logger<TokenAwareSummarizingMemory>()

    init {
        loadFromDatabase()
    }

    /**
     * Raw maximum tokens for memory, dynamically calculated from model's context size.
     * This is a computed property that recalculates every time to ensure it always
     * reflects the latest context size from ModelCapabilitiesCache (which may be updated
     * as the system learns the actual model capabilities).
     *
     * Uses `AppConfig.memory.memoryBudgetFraction` of the model's context window,
     * leaving room for the current request and AI response.
     */
    private val maxTokens: Int
        get() = calculateMaxTokensFromCurrentModel()

    /**
     * Effective token budget = [maxTokens] minus a small permanent emergency reserve
     * ([EMERGENCY_RESERVE_FRACTION]). The reserve keeps a safe headroom so that a
     * large paste arriving during an active summarization cycle never silently overflows
     * the model's hard context limit.
     *
     * All internal threshold calculations and pressure-level measurements use this value
     * instead of the raw [maxTokens].
     */
    private val effectiveMaxTokens: Int
        get() = (maxTokens * (1.0 - EMERGENCY_RESERVE_FRACTION)).toInt()

    private fun calculateMaxTokensFromCurrentModel(): Int {
        val provider = appContext.getActiveProvider()
        val model = appContext.params.model
        val modelKey = ModelCapabilitiesCache.modelKey(provider, model)
        val contextSize = ModelCapabilitiesCache.get(modelKey).contextSize

        val budgetFraction = AppConfig.memory.memoryBudgetFraction
        val memoryAllocation = (contextSize * budgetFraction).toInt()

        log.debug(
            "Calculated maxTokens for memory: {} ({}% of {} tokens from {})",
            memoryAllocation,
            (budgetFraction * 100).toInt(),
            contextSize,
            modelKey,
        )

        return memoryAllocation
    }

    override fun id(): Any = this.hashCode()

    /**
     * Returns true when at least one new message has been added since the last completed
     * summarization (or since this memory was loaded from the database).
     */
    fun hasNewMessagesSinceLastSummary(): Boolean = messagesSinceLastSummary.get() > 0

    /**
     * Add message to memory. Non-blocking - triggers async summarization if needed.
     * Automatically persists to database if configured with sessionId and repository.
     *
     * Deduplicates a consecutive identical [UserMessage] — see [isDuplicateRetryMessage]'s doc
     * for why this is necessary: `ChatClientExtensions.sendStreamingMessageWithCallback`'s
     * context-length retry loop is Askimo's own code (not LangChain4j's), so on a
     * `ContextLengthException` it just loops back and calls `sendMessageStreaming(userContents)`
     * again with the same content. LangChain4j's generated `AiServices` method unconditionally
     * calls `chatMemory.add(UserMessage)` on every invocation — it has no notion of "this is a
     * retry" — so without this guard, every context-length retry would permanently duplicate the
     * user's turn in memory (and in the persisted DB history), inflating token usage and showing
     * the same message twice in exported/replayed conversations.
     */
    override fun add(message: ChatMessage) {
        var hasPrunedToolCallUnits = false
        synchronized(messages) {
            if (isDuplicateRetryMessage(message)) {
                log.debug(
                    "Skipping duplicate consecutive UserMessage add — likely a context-length " +
                        "retry re-sending the same user turn (see add()'s doc).",
                )
                return
            }
            messages.add(message)

            // Once a turn's terminal AiMessage lands, its now-redundant tool-call round-trip
            // can be collapsed. Only the current turn is scanned — earlier turns were already
            // pruned when they finalized, so rescanning the whole history on every add() would
            // be wasted work.
            if (message is AiMessage && !message.hasToolExecutionRequests()) {
                val turnStart = messages.indexOfLast { it is UserMessage }.coerceAtLeast(0)
                hasPrunedToolCallUnits = pruneCurrentTurnIfFinalized(turnStart) > 0
            }
        }
        messagesSinceLastSummary.incrementAndGet()
        addMessageToDb(message, forcePersist = hasPrunedToolCallUnits)
    }

    /** True if [message] is a turn's terminal [AiMessage] — a real answer, no pending tool calls. */
    private fun isTerminalAnswer(message: ChatMessage): Boolean = message is AiMessage && !message.hasToolExecutionRequests()

    /** True if [message] is part of a tool-call round-trip (tool-call [AiMessage] or [ToolExecutionResultMessage]). */
    private fun isToolCallUnitMember(message: ChatMessage): Boolean = message is ToolExecutionResultMessage || (message is AiMessage && message.hasToolExecutionRequests())

    /**
     * Returns [source] with every *finalized* tool-call round-trip collapsed away.
     *
     * A turn's tool-call [AiMessage]s/[ToolExecutionResultMessage]s become redundant once it
     * has a terminal [AiMessage] (the answer already captures what the model needed). A turn
     * still mid tool-call loop is left untouched — a `tool_use`/`tool_result` pair must never be
     * split (see [groupIntoToolCallUnits]). The audit `ChatMessage` table is unaffected either way.
     *
     * Turns are delimited by [dev.langchain4j.data.message.UserMessage] and pruned independently.
     * Pure and idempotent. Used for the one-time whole-history sweep in [importState]; [add] uses
     * the cheaper tail-anchored [pruneCurrentTurnIfFinalized] instead.
     */
    private fun pruneFinalizedToolCallUnits(source: List<ChatMessage>): List<ChatMessage> {
        if (source.isEmpty()) return source

        val result = ArrayList<ChatMessage>(source.size)
        var turnStart = 0

        fun flushTurn(endExclusive: Int) {
            val turn = source.subList(turnStart, endExclusive)
            if (turn.any(::isTerminalAnswer)) {
                turn.filterNotTo(result, ::isToolCallUnitMember)
            } else {
                result.addAll(turn)
            }
        }

        for (index in source.indices) {
            if (index != turnStart && source[index] is UserMessage) {
                flushTurn(index)
                turnStart = index
            }
        }
        flushTurn(source.size)

        return result
    }

    /**
     * Tail-anchored counterpart to [pruneFinalizedToolCallUnits], used by [add]. Prunes only
     * the current turn — [messages] from [turnStart] to the end — in place, instead of
     * rescanning the whole history. Caller must already hold the [messages] lock.
     *
     * @return the number of messages removed, so [add] can tell its caller that the in-memory
     *   state changed even when the triggering terminal [AiMessage] itself has blank text (e.g.
     *   an image-only response) and would otherwise be skipped by [addMessageToDb]'s blank-text
     *   short-circuit — without this, the pruned round-trip would never be flushed to the
     *   database or reflected in [pressureLevel].
     */
    private fun pruneCurrentTurnIfFinalized(turnStart: Int): Int {
        if (turnStart !in messages.indices) return 0
        val hasTerminalAnswer = (turnStart until messages.size).any { isTerminalAnswer(messages[it]) }
        if (!hasTerminalAnswer) return 0

        var removed = 0
        for (idx in messages.size - 1 downTo turnStart) {
            if (isToolCallUnitMember(messages[idx])) {
                messages.removeAt(idx)
                removed++
            }
        }
        if (removed > 0) {
            log.debug("Pruned {} finalized tool-call round-trip message(s) for session: {}", removed, sessionId)
        }
        return removed
    }

    /**
     * True if [message] is a [UserMessage] identical to the last message currently in memory.
     * Scoped to [UserMessage] only — [dev.langchain4j.data.message.AiMessage] /
     * [dev.langchain4j.data.message.ToolExecutionResultMessage] can legitimately repeat (e.g. a
     * tool genuinely returning the same result twice) and must never be silently dropped. Two
     * distinct user turns happening to have identical text (not back-to-back) are unaffected
     * since this only compares against the immediately-preceding message. Must be called while
     * holding the [messages] lock (see [add]).
     */
    private fun isDuplicateRetryMessage(message: ChatMessage): Boolean {
        if (message !is UserMessage) return false
        val last = messages.lastOrNull() ?: return false
        return last == message
    }

    private fun addMessageToDb(
        message: ChatMessage,
        forcePersist: Boolean = false,
    ) {
        if (message.getTextContent().isBlank() && !forcePersist) {
            return
        }
        log.debug("Added message {}, type {}. Total messages: {}", message.getTextContent().take(100), message.type(), messages.size)
        // Persist to database after adding message
        persistToDatabase()

        val totalTokens = estimateTotalTokens()
        val threshold = (effectiveMaxTokens * AppConfig.memory.summarizationThreshold).toInt()

        log.debug("Current tokens: $totalTokens, Threshold: $threshold, EffectiveMax: $effectiveMaxTokens")

        if (totalTokens > threshold && !summarizationInProgress.get()) {
            log.info("Token count ($totalTokens) exceeded threshold ($threshold). Triggering async summarization.")
            triggerAsyncSummarization()
        }

        updatePressure()
    }

    override fun messages(): List<ChatMessage> = buildList {
        // Add session conversation summary (if any)
        structuredSummary?.let { summary ->
            add(SystemMessage.from(buildStructuredSummaryMessage(summary)))
        } ?: basicSummary?.let { summary ->
            add(
                SystemMessage.from(
                    """
                    |Previous conversation summary:
                    |$summary
                    |
                    |Continue the conversation below with this context in mind.
                    """.trimMargin(),
                ),
            )
        }

        // Add user memory prefix dynamically (always fresh, updated in real-time)
        val userMemoryPrefix = appContext.buildUserMemoryPrefix()
        if (userMemoryPrefix.isNotBlank()) {
            add(SystemMessage.from(userMemoryPrefix))
        }

        // Strip base64 image data before sending to the AI so images are never
        // re-uploaded on every subsequent request (cost + latency).
        // Synchronize to prevent ConcurrentModificationException if the summarizer
        // prunes messages on its background thread while LangChain4j reads here.
        synchronized(messages) {
            val lastIndex = messages.size - 1
            messages.forEachIndexed { index, message ->
                // Only the most recent message may legitimately carry a thinking block into
                // the next request (Anthropic's extended-thinking + tool-use continuation).
                // Every earlier message has already been superseded by something newer, so its
                // thinking/signature is stripped here — see ChatMessage.stripThinking()'s doc
                // for why this prevents "thinking block is bound to a different conversation".
                val sanitized = message.stripImages().let { stripped ->
                    if (index != lastIndex) stripped.stripThinking() else stripped
                }
                add(sanitized)
            }
        }
    }

    override fun clear() {
        log.info("Clearing memory. Removing ${messages.size} messages and summary.")
        messages.clear()
        structuredSummary = null
        basicSummary = null
    }

    /**
     * Load messages from filtered memory list (used after message deletion/retry).
     * Implements token limit guardrails like add() but optimized for batch processing.
     * If messages exceed token threshold, triggers summarization before persisting.
     *
     * @param filteredMessages List of MemoryMessage to load
     */
    fun loadFromFilteredMemory(filteredMessages: List<MemoryMessage>) {
        log.debug("Loading {} filtered memory messages for session: {}", filteredMessages.size, sessionId)

        messages.clear()
        structuredSummary = null
        basicSummary = null

        // Keep only rows that toChatMessage() can actually reconstruct: plain text messages,
        // assistant tool-call messages, and TOOL_EXECUTION_RESULT_MESSAGE rows that have both a
        // non-blank toolCallId AND toolName (see MemoryMessage.toChatMessage() for why both are
        // required). Mirroring that predicate here — rather than the looser `toolCallId != null`
        // check — keeps the "filtered out N blank messages" log below accurate, instead of
        // undercounting rows that are dropped later by toChatMessage() for other reasons.
        val validMessages = filteredMessages
            .filter { message ->
                message.content.isNotBlank() ||
                    message.toolExecutionRequests.isNotEmpty() ||
                    (!message.toolCallId.isNullOrBlank() && !message.toolName.isNullOrBlank())
            }
            .mapNotNull { it.toChatMessage() }

        messages.addAll(validMessages)

        log.debug(
            "Loaded {} valid messages from filtered memory (filtered out {} blank messages)",
            validMessages.size,
            filteredMessages.size - validMessages.size,
        )

        val totalTokens = estimateTotalTokens()
        val threshold = (effectiveMaxTokens * AppConfig.memory.summarizationThreshold).toInt()

        log.debug(
            "After batch load - Total tokens: {}, Threshold: {}, EffectiveMax: {}",
            totalTokens,
            threshold,
            effectiveMaxTokens,
        )

        persistToDatabase()

        // Reset dirty counter — reloaded from DB/filtered state, nothing unsummarized yet.
        messagesSinceLastSummary.set(0)

        if (totalTokens > threshold && !summarizationInProgress.get()) {
            log.info(
                "Token count ({}) exceeded threshold ({}) after batch load. Triggering async summarization.",
                totalTokens,
                threshold,
            )
            triggerAsyncSummarization()
        }

        updatePressure()
    }

    /**
     * Shutdown executor and wait for pending summarization
     */
    override fun close() {
        log.info("Closing memory, waiting for pending summarization...")
        executorService.shutdown()
        try {
            if (!executorService.awaitTermination(30, TimeUnit.SECONDS)) {
                executorService.shutdownNow()
                log.warn("Forced shutdown of summarization executor")
            }
        } catch (e: InterruptedException) {
            executorService.shutdownNow()
            Thread.currentThread().interrupt()
            log.warn("Interrupted during shutdown, forced shutdown of summarization executor", e)
        }
    }

    /**
     * Groups [messages] into atomic "tool-call units": a [ToolExecutionResultMessage] always
     * stays attached to the immediately preceding unit. Mirrors
     * [io.askimo.core.providers.ChatRequestTransformers]'s private `groupIntoToolCallUnits` —
     * duplicated here (rather than shared) since the two live in different packages and this
     * copy only needs to protect summarization pruning, not request-time truncation.
     *
     * Without this, slicing conversation history by a raw message count (as summarization
     * pruning used to do) can cut between an assistant `tool_use` AiMessage and its matching
     * ToolExecutionResultMessage — pruning the AiMessage while leaving the
     * ToolExecutionResultMessage behind as the new oldest message. Anthropic then rejects the
     * next request with "unexpected tool_use_id found in tool_result blocks ... must have a
     * corresponding tool_use block in the previous message."
     */
    private fun groupIntoToolCallUnits(messages: List<ChatMessage>): List<List<ChatMessage>> {
        val groups = mutableListOf<MutableList<ChatMessage>>()
        for (msg in messages) {
            if (msg is ToolExecutionResultMessage && groups.isNotEmpty()) {
                groups.last().add(msg)
            } else {
                groups.add(mutableListOf(msg))
            }
        }
        return groups
    }

    /**
     * Removes exactly the given message instances (by reference/identity) from the list
     * and persists to database. Using identity comparison ensures that messages added
     * *after* the AI summarization call started are never accidentally pruned.
     */
    private fun pruneMessages(messagesToRemove: List<ChatMessage>) {
        val identitySet = IdentityHashMap<ChatMessage, Unit>(messagesToRemove.size)
        messagesToRemove.forEach { identitySet[it] = Unit }
        synchronized(messages) {
            messages.removeIf { it in identitySet }
        }
        persistToDatabase()
    }

    /**
     * Estimates total token count of all messages in memory (thread-safe).
     * Base64 image data is stripped before counting so images don't inflate the estimate.
     */
    private fun estimateTotalTokens(): Int = synchronized(messages) {
        messages
            .map { it.stripImages() }
            .filter { it.getTextContent().isNotBlank() }
            .sumOf { message ->
                tokenEstimator(message)
            }
    }

    /**
     * Trigger async summarization without blocking caller.
     * Uses AtomicBoolean.compareAndSet as the entry guard — safe across threads.
     */
    internal fun triggerAsyncSummarization() {
        // Only one summarization at a time. compareAndSet(false, true) returns false if
        // another task already set it to true, so we skip without touching the lock.
        if (!summarizationInProgress.compareAndSet(false, true)) {
            log.debug("Summarization already in progress, skipping")
            return
        }
        _isSummarizing.value = true

        CompletableFuture.runAsync({
            val startTime = System.currentTimeMillis()
            try {
                summarizeAndPruneWithParams(
                    protectedTurns = AppConfig.memory.protectedRecentTurns,
                    pruneFraction = AppConfig.memory.summarizationPruneFraction,
                )
                val elapsedSec = (System.currentTimeMillis() - startTime) / 1000.0
                log.debug("Summarization completed in {}s", String.format(Locale.ROOT, "%.1f", elapsedSec))
            } catch (e: Exception) {
                log.error("Async summarization failed", e)
                // On any error, fall back to basic summary to ensure memory is managed
                try {
                    val conversationMessages = synchronized(messages) {
                        messages.filterNot { it.type() == ChatMessageType.SYSTEM }
                    }
                    if (conversationMessages.isNotEmpty()) {
                        val units = groupIntoToolCallUnits(conversationMessages)
                        val summarizableCandidateUnits = (units.size - AppConfig.memory.protectedRecentTurns).coerceAtLeast(0)
                        val unitsToSummarizeCount = (summarizableCandidateUnits * AppConfig.memory.summarizationPruneFraction).toInt()
                            .coerceAtLeast(if (summarizableCandidateUnits > 0) 1 else units.size)
                        val messagesToSummarize = units.take(unitsToSummarizeCount).flatten()
                        generateBasicSummary(messagesToSummarize)
                        pruneMessages(messagesToSummarize)
                        log.info("Fallback basic summarization complete. Remaining: ${messages.size}")
                    }
                } catch (fallbackError: Exception) {
                    log.error("Fallback summarization also failed", fallbackError)
                }
            } finally {
                updatePressure()
                _isSummarizing.value = false
                summarizationInProgress.set(false)
                val totalTime = (System.currentTimeMillis() - startTime) / 1000.0
                if (totalTime > summarizationTimeoutSeconds) {
                    log.warn("Summarization took {}s, exceeding timeout of {}s", String.format(Locale.ROOT, "%.1f", totalTime), summarizationTimeoutSeconds)
                }
            }
        }, executorService)
        // Fire-and-forget: no orTimeout. Task is daemon and will be cleaned up in close().
    }

    /**
     * Manually trigger an aggressive summarization cycle using COMPACT-mode parameters,
     * bypassing the normal threshold check.
     *
     * Called when the user presses "Compress" from the UI at [MemoryPressureLevel.WARNING]
     * or [MemoryPressureLevel.CRITICAL] pressure.
     * Runs asynchronously; [pressureLevel] updates when the cycle completes, and
     * [isSummarizing] stays true for the whole duration so the UI can show accurate progress.
     *
     * No-op if a summarization cycle is already in progress.
     */
    fun forceCompact() {
        if (!summarizationInProgress.compareAndSet(false, true)) {
            log.debug("forceCompact: summarization already in progress, skipping")
            return
        }
        log.info("forceCompact: triggering aggressive (COMPACT) summarization for session $sessionId")
        _isSummarizing.value = true

        CompletableFuture.runAsync({
            try {
                summarizeAndPruneWithParams(
                    protectedTurns = MemoryConfig.COMPACT.protectedRecentTurns,
                    pruneFraction = MemoryConfig.COMPACT.summarizationPruneFraction,
                )
            } catch (e: Exception) {
                log.error("forceCompact summarization failed", e)
            } finally {
                // Same ordering requirement as triggerAsyncSummarization()'s finally — see its
                // comment for why the guard must be released last.
                updatePressure()
                _isSummarizing.value = false
                summarizationInProgress.set(false)
            }
        }, executorService)
    }

    /**
     * Core summarize-and-prune logic parameterized by [protectedTurns] and [pruneFraction].
     *
     * Used both by the normal threshold-triggered path ([triggerAsyncSummarization]) and
     * the user-initiated aggressive path ([forceCompact]).
     *
     * System messages are excluded from summarization as they contain instructions,
     * not conversation content. They are preserved in the message list.
     */
    private fun summarizeAndPruneWithParams(protectedTurns: Int, pruneFraction: Double) {
        // Get only user and AI messages (exclude system messages from conversation)
        val conversationMessages = synchronized(messages) {
            messages.filterNot { it.type() == ChatMessageType.SYSTEM }
        }

        if (conversationMessages.isEmpty()) return

        // Group into tool-call units first so a prune boundary can never split an assistant
        // tool_use AiMessage from its ToolExecutionResultMessage (see groupIntoToolCallUnits'
        // doc for why this matters). Always protect the most recent units verbatim. Summarize
        // the configured fraction of the remaining candidate units (oldest first) so each cycle
        // creates significant breathing room before the next trigger fires.
        val units = groupIntoToolCallUnits(conversationMessages)
        val summarizableCandidateUnits = (units.size - protectedTurns).coerceAtLeast(0)
        val unitsToSummarizeCount = (summarizableCandidateUnits * pruneFraction).toInt().coerceAtLeast(
            if (summarizableCandidateUnits > 0) 1 else 0,
        )

        if (unitsToSummarizeCount == 0) {
            log.debug("Not enough non-protected messages to summarize yet (total: ${conversationMessages.size}, protected: $protectedTurns)")
            return
        }

        // Copy messages to avoid holding lock during AI call
        val messagesToSummarize = units.take(unitsToSummarizeCount).flatten()

        log.info("Summarizing ${messagesToSummarize.size} out of ${conversationMessages.size} conversation messages (protected last $protectedTurns)")

        try {
            generateStructuredSummary(messagesToSummarize)
        } catch (e: Exception) {
            log.error("Summarization failed, using basic fallback", e)
            generateBasicSummary(messagesToSummarize)
        }

        // Remove exactly the messages that were summarized — not by count, to avoid
        // pruning messages that arrived during the async AI call.
        pruneMessages(messagesToSummarize)

        // Reset dirty counter — everything new has been summarized.
        messagesSinceLastSummary.set(0)

        log.info("Summarization complete. Remaining: ${messages.size}, Tokens: ${estimateTotalTokens()}")
    }

    /**
     * Generate structured summary using the provided summarizer function
     */
    private fun generateStructuredSummary(messagesToSummarize: List<ChatMessage>) {
        try {
            val conversationText = buildConversationText(messagesToSummarize)
            val secondaryModel = appContext.createSecondaryModel()
            val newSummary = secondaryModel.getSummary(conversationText)

            structuredSummary = mergeWithExistingSummary(newSummary)
            log.info("Generated structured summary with ${newSummary.keyFacts.size} facts, ${newSummary.mainTopics.size} topics")

            // Merge stable user facts into the persistent user memory store
            mergeIntoUserMemory(conversationText)
        } catch (e: Exception) {
            log.error("Structured summarization failed for session $sessionId", e)
        }
    }

    /**
     * Extract stable user facts from the conversation and merge them into
     * the persistent [UserMemoryRepository]. No-op when repository is not configured.
     */
    private fun mergeIntoUserMemory(conversationText: String) {
        val repo = userMemoryRepository ?: return
        try {
            val extracted = chatClient.getUserMemoryFacts(conversationText)
            if (extracted.isEmpty()) return

            val existing = repo.get()
            val current = if (existing != null) {
                json.decodeFromString(UserMemorySummary.serializer(), existing.memoryJson)
            } else {
                UserMemorySummary()
            }

            val merged = current.merge(extracted)
            repo.save(json.encodeToString(UserMemorySummary.serializer(), merged))
            // Invalidate cached user memory in AppContext so next call picks up the update
            appContext.invalidateUserMemoryCache()
            log.debug("Merged {} user memory facts for session {}", extracted.size, sessionId)
        } catch (e: Exception) {
            log.warn("Failed to merge user memory for session {}: {}", sessionId, e.message)
        }
    }

    private fun mergeWithExistingSummary(newSummary: SessionConversationSummary): SessionConversationSummary {
        val existing = structuredSummary ?: return newSummary

        // Merge keyFacts using LRU-by-relevance
        val mergedFacts = LinkedHashMap<String, String>(existing.keyFacts)
        newSummary.keyFacts.forEach { (k, v) ->
            mergedFacts.remove(k)
            mergedFacts[k] = v
        }
        val cappedFacts = if (mergedFacts.size > AppConfig.memory.maxKeyFacts) {
            mergedFacts.entries
                .drop(mergedFacts.size - AppConfig.memory.maxKeyFacts)
                .associate { it.toPair() }
        } else {
            mergedFacts.toMap()
        }

        // Cap mainTopics — takeLast keeps the most recently observed topics.
        val mergedTopics = (existing.mainTopics + newSummary.mainTopics)
            .distinct()
            .takeLast(AppConfig.memory.maxMainTopics)

        return SessionConversationSummary(
            keyFacts = cappedFacts,
            mainTopics = mergedTopics,
            recentContext = newSummary.recentContext,
        )
    }

    /**
     * Generate basic extractive summary (no AI required).
     * Replaces the previous basic summary entirely to avoid stale content accumulating.
     */
    private fun generateBasicSummary(messagesToSummarize: List<ChatMessage>) {
        val newSummary = buildString {
            append("Earlier conversation (${messagesToSummarize.size} messages):\n")

            val keyMessages = if (messagesToSummarize.size <= 6) {
                messagesToSummarize
            } else {
                messagesToSummarize.take(2) + messagesToSummarize.takeLast(2)
            }

            keyMessages.forEach { message ->
                val text = message.getTextContent()
                val truncated = if (text.length > 150) text.take(150) + "..." else text
                appendLine("• ${message.type()}: $truncated")
            }

            if (messagesToSummarize.size > 6) {
                appendLine("... (${messagesToSummarize.size - 4} more messages)")
            }
        }.take(AppConfig.memory.maxSummaryLength)

        basicSummary = newSummary
        log.info("Generated basic summary (${newSummary.length} chars)")
    }

    /**
     * Build conversation text from messages for AI summarization.
     * Only includes User and AI messages, excluding system messages as they are instructions.
     * Base64 image data is stripped and replaced with placeholders.
     */
    private fun buildConversationText(messages: List<ChatMessage>): String = buildString {
        messages.filterNot { it.type() == ChatMessageType.SYSTEM }.forEach { message ->
            appendLine("${message.type()}: ${MemoryMessage.stripBase64Images(message.getTextContent())}")
            appendLine()
        }
    }

    private fun buildStructuredSummaryMessage(summary: SessionConversationSummary): String = buildString {
        appendLine("=== CONVERSATION CONTEXT ===")
        appendLine()

        if (summary.keyFacts.isNotEmpty()) {
            appendLine("Key Facts:")
            summary.keyFacts.forEach { (key, value) ->
                appendLine("  • $key: $value")
            }
            appendLine()
        }

        if (summary.mainTopics.isNotEmpty()) {
            appendLine("Main Topics: ${summary.mainTopics.joinToString(", ")}")
            appendLine()
        }

        if (summary.recentContext.isNotBlank()) {
            appendLine("Recent Context:")
            appendLine(summary.recentContext)
            appendLine()
        }

        appendLine("Continue the conversation below with this context in mind.")
    }

    /**
     * Export the current memory state for persistence.
     *
     * @return MemoryState containing messages and summary
     */
    fun exportState(): MemoryState = MemoryState(
        messages = messages.map { it.toMemoryMessage() },
        summary = structuredSummary,
    )

    /**
     * Import a previously saved memory state.
     *
     * @param state The memory state to restore
     */
    fun importState(state: MemoryState) {
        messages.clear()
        messages.addAll(state.messages.mapNotNull { it.toChatMessage() })
        structuredSummary = state.summary
        basicSummary = null // Clear basic summary when importing

        // One-time cleanup for legacy sessions persisted before per-turn pruning existed in
        // add(): collapse any already-finalized tool-call round-trips across the whole
        // restored history. See pruneFinalizedToolCallUnits()'s doc.
        val pruned = pruneFinalizedToolCallUnits(messages)
        if (pruned.size != messages.size) {
            messages.clear()
            messages.addAll(pruned)
        }

        updatePressure()
    }

    /**
     * Data class representing the complete memory state for persistence.
     */
    data class MemoryState(
        val messages: List<MemoryMessage>,
        val summary: SessionConversationSummary?,
    )

    /**
     * Load memory state from database.
     * Called automatically during initialization.
     */
    private fun loadFromDatabase() {
        try {
            val savedMemory = sessionMemoryRepository.getBySessionId(sessionId)
            if (savedMemory != null) {
                val state = deserializeMemoryState(savedMemory)
                val sizeBeforeImport = state.messages.size
                importState(state)
                // importState() may have pruned legacy, now-finalized tool-call round-trips
                // (see its doc) — persist that cleanup back so it doesn't get redone (and
                // doesn't keep bloating memoryMessages) on every future load of this session.
                if (messages.size != sizeBeforeImport) {
                    log.info(
                        "Pruned {} finalized tool-call round-trip message(s) while loading legacy memory for session: {}",
                        sizeBeforeImport - messages.size,
                        sessionId,
                    )
                    persistToDatabase()
                }
                // Reset dirty counter — state is fully persisted, nothing new to summarize.
                messagesSinceLastSummary.set(0)
                log.debug("Loaded memory from database for session: $sessionId (${messages.size} messages)")
            } else {
                log.debug("No existing memory found in database for session: $sessionId")
            }
        } catch (e: Exception) {
            log.error("Failed to load memory from database for session: $sessionId", e)
        }
    }

    /**
     * Persist current memory state to database.
     * Called automatically after adding messages or summarizing.
     */
    private fun persistToDatabase() {
        try {
            val state = exportState()
            val sessionMemory = serializeMemoryState(sessionId, state)
            sessionMemoryRepository.saveMemory(sessionMemory)
            log.debug("Persisted memory to database for session: $sessionId")
        } catch (e: Exception) {
            log.error("Failed to persist memory to database for session: $sessionId", e)
        }
    }

    /**
     * Serialize memory state to SessionMemory domain object for database storage.
     * System messages are excluded as they are instructions, not conversation history.
     */
    private fun serializeMemoryState(
        sessionId: String,
        state: MemoryState,
    ): SessionMemory {
        val summaryJson = state.summary?.let { conversationSummary ->
            json.encodeToString(
                SessionConversationSummary.serializer(),
                conversationSummary,
            )
        }

        val conversationMessages = state.messages.filterNot { it.type == MessageRole.SYSTEM.value }

        val messagesJson = json.encodeToString(
            ListSerializer(MemoryMessage.serializer()),
            conversationMessages,
        )

        return SessionMemory(
            sessionId = sessionId,
            memorySummary = summaryJson,
            memoryMessages = messagesJson,
            lastUpdated = Clock.System.now(),
        )
    }

    /**
     * Deserialize SessionMemory from database to MemoryState.
     */
    private fun deserializeMemoryState(
        sessionMemory: SessionMemory,
    ): MemoryState {
        val summary = sessionMemory.memorySummary?.let { summaryJson ->
            json.decodeFromString(
                SessionConversationSummary.serializer(),
                summaryJson,
            )
        }

        val messages = json.decodeFromString(
            ListSerializer(MemoryMessage.serializer()),
            sessionMemory.memoryMessages,
        )

        return MemoryState(messages = messages, summary = summary)
    }

    /**
     * Recomputes [pressureLevel] from the current token count relative to [effectiveMaxTokens].
     * Must be called from the same thread that mutated [messages] (or any thread after the
     * mutation is visible, since [estimateTotalTokens] is synchronized).
     */
    private fun updatePressure() {
        val tokens = estimateTotalTokens()
        val max = effectiveMaxTokens
        val ratio = if (max > 0) tokens.toDouble() / max else 0.0
        _pressureLevel.value = when {
            ratio >= CRITICAL_FRACTION -> MemoryPressureLevel.CRITICAL
            ratio >= WARNING_FRACTION -> MemoryPressureLevel.WARNING
            else -> MemoryPressureLevel.NORMAL
        }
        log.debug("Pressure updated: {} ({}/{} {}%)", _pressureLevel.value, tokens, max, String.format(Locale.ROOT, "%.1f", ratio * 100))
        _utilization.value = ratio.toFloat().coerceIn(0f, 1f)
        _usedTokens.value = tokens
        _budgetTokens.value = max
        // Reflect whether the cache has a learned (non-default) context size for this model.
        val modelKey = ModelCapabilitiesCache.modelKey(appContext.getActiveProvider(), appContext.params.model)
        _isContextSizeLearned.value = ModelCapabilitiesCache.isContextSizeLearned(modelKey)
    }

    /**
     * Returns the current token utilization as a fraction in [0, 1] against [effectiveMaxTokens].
     * Used by the UI chip arc to visually represent how full the session context is.
     */
    fun currentUtilization(): Float {
        val max = effectiveMaxTokens
        return if (max > 0) (estimateTotalTokens().toFloat() / max).coerceIn(0f, 1f) else 0f
    }

    companion object {

        /** Fraction of [maxTokens] permanently reserved as emergency headroom.
         *  Subtracted before any threshold or pressure calculation. */
        const val EMERGENCY_RESERVE_FRACTION = 0.05 // 5 % of the 40 % slice

        /** Utilization ratio at which pressure transitions to [MemoryPressureLevel.WARNING]. */
        const val WARNING_FRACTION = 0.70

        /** Utilization ratio at which pressure transitions to [MemoryPressureLevel.CRITICAL]. */
        const val CRITICAL_FRACTION = 0.90

        /**
         * Default token estimator: word count × 1.75.
         *
         * The 1.75 multiplier is intentionally conservative to account for
         * code blocks, JSON payloads, URLs, and non-ASCII text that tokenize
         * at much higher ratios than plain English prose. Overshooting slightly
         * means summarization fires a little earlier than strictly necessary —
         * which is safe. Undershooting would allow the actual token budget to be
         * silently exceeded.
         */
        fun defaultTokenEstimator(): (ChatMessage) -> Int = { message ->
            // getTextContent() (defined in MemoryMessage.kt, same package) also handles
            // ToolExecutionResultMessage — without it, tool results were estimated as 0
            // tokens, silently undercounting budget usage for tool-heavy conversations.
            val text = message.getTextContent()
            (text.split("\\s+".toRegex()).size * 1.75).toInt()
        }
    }
}
