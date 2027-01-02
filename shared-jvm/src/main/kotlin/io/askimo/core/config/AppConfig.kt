/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import com.fasterxml.jackson.databind.deser.std.StdDeserializer
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.fasterxml.jackson.module.kotlin.KotlinFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.context.AppContextParams
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.providers.HasTransientCredential
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderSettings
import io.askimo.core.rag.MetadataAwareContentInjector
import io.askimo.core.security.SecureKeyManager
import io.askimo.core.security.SecureKeyManager.StorageMethod
import io.askimo.core.security.SecureSessionManager
import io.askimo.core.util.AskimoHome
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.writeText

private val log = currentFileLogger()

data class EmbeddingConfig(
    val maxCharsPerChunk: Int = 3000,
    val chunkOverlap: Int = 100,
)

data class RetryConfig(
    val attempts: Int = 4,
    val baseDelayMs: Long = 150,
)

data class ThrottleConfig(
    val perRequestSleepMs: Long = 30,
)

/** A detectable project type (Gradle, Maven, Node.js, ...) used to seed sensible exclude paths during indexing. */
data class ProjectType(
    val name: String,
    val markers: Set<String>,
    val excludePaths: Set<String>,
)

/** Toggles for which exclude strategies are applied when filtering files for indexing. */
data class FilterConfig(
    @param:JsonProperty("gitignore") val useGitignoreFilter: Boolean = true,
    @param:JsonProperty("dockerignore") val useDockerignoreFilter: Boolean = false,
    @param:JsonProperty("projecttype") val useProjectTypeFilter: Boolean = true,
    @param:JsonProperty("binary") val useBinaryFilter: Boolean = true,
    @param:JsonProperty("filesize") val useFileSizeFilter: Boolean = true,
    @param:JsonProperty("custom") val useCustomFilter: Boolean = true,
)

/**
 * Splits a comma-separated YAML string or YAML sequence into a list of tokens.
 * Handles both `"java,kt,py"` and proper YAML sequences.
 */
private fun parseCommaSeparated(p: JsonParser): List<String> = when (p.currentToken) {
    JsonToken.VALUE_STRING -> {
        val raw = p.text.trim()
        if (raw.isEmpty()) {
            emptyList()
        } else {
            raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    JsonToken.START_ARRAY -> {
        val items = mutableListOf<String>()
        while (p.nextToken() != JsonToken.END_ARRAY) items.add(p.text.trim())
        items
    }

    else -> emptyList()
}

private class CommaSeparatedSetDeserializer : StdDeserializer<Set<String>>(Set::class.java) {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Set<String> = parseCommaSeparated(p).toSet()
}

data class IndexingConfig(
    val maxFileBytes: Long = 5_000_000,
    val concurrentIndexingThreads: Int = 3,
    val embeddingBatchSize: Int = 50,
    val filters: FilterConfig = FilterConfig(),
    val customExcludes: Set<String> = emptySet(),
    @field:JsonDeserialize(using = CommaSeparatedSetDeserializer::class)
    val supportedExtensions: Set<String> = setOf(
        "java", "kt", "kts", "py", "js", "ts", "jsx", "tsx", "go", "rs", "c", "cpp", "h", "hpp",
        "cs", "rb", "php", "swift", "scala", "groovy", "sh", "bash", "yaml", "yml", "json", "xml",
        "md", "txt", "gradle", "properties", "toml", "pdf", "docx", "xlsx", "pptx",
    ),
    @field:JsonDeserialize(using = CommaSeparatedSetDeserializer::class)
    val binaryExtensions: Set<String> = setOf(
        "png", "jpg", "jpeg", "gif", "svg", "ico", "webp", "bmp", "mp4", "avi", "mov", "mkv",
        "mp3", "wav", "ogg", "flac", "zip", "tar", "gz", "7z", "rar", "exe", "dll", "so", "dylib",
        "bin", "db", "sqlite", "doc", "xls", "ppt", "ttf", "otf", "woff",
        "woff2", "class", "jar", "pyc", "icns",
    ),
    @field:JsonDeserialize(using = CommaSeparatedSetDeserializer::class)
    val excludeFileNames: Set<String> = setOf(
        ".DS_Store", "Thumbs.db", "desktop.ini", "package-lock.json", "yarn.lock",
        "pnpm-lock.yaml", "poetry.lock", "Gemfile.lock", ".project", ".classpath", ".factorypath",
    ),
    val projectTypes: List<ProjectType> = listOf(
        ProjectType(
            name = "Gradle",
            markers = setOf("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "gradlew"),
            excludePaths = setOf("build/", ".gradle/", "out/", "bin/", ".kotlintest/", ".kotlin/"),
        ),
        ProjectType(
            name = "Maven",
            markers = setOf("pom.xml", "mvnw"),
            excludePaths = setOf("target/", ".mvn/", "out/", "bin/"),
        ),
        ProjectType(
            name = "Node.js",
            markers = setOf("package.json", "package-lock.json", "yarn.lock", "pnpm-lock.yaml"),
            excludePaths = setOf(
                "node_modules/",
                "dist/",
                "build/",
                ".next/",
                ".nuxt/",
                "out/",
                "coverage/",
                ".cache/",
                ".parcel-cache/",
                ".turbo/",
                ".vite/",
            ),
        ),
        ProjectType(
            name = "Python",
            markers = setOf("requirements.txt", "setup.py", "pyproject.toml", "Pipfile", "poetry.lock"),
            excludePaths = setOf(
                "__pycache__/",
                "*.pyc",
                "*.pyo",
                "*.pyd",
                ".pytest_cache/",
                ".mypy_cache/",
                ".tox/",
                "venv/",
                "env/",
                ".venv/",
                ".env/",
                "dist/",
                "build/",
                "*.egg-info/",
                ".eggs/",
            ),
        ),
        ProjectType(
            name = "Go",
            markers = setOf("go.mod", "go.sum"),
            excludePaths = setOf("vendor/", "bin/", "pkg/"),
        ),
        ProjectType(
            name = "Rust",
            markers = setOf("Cargo.toml", "Cargo.lock"),
            excludePaths = setOf("target/", "Cargo.lock"),
        ),
        ProjectType(
            name = "Ruby",
            markers = setOf("Gemfile", "Gemfile.lock", "Rakefile"),
            excludePaths = setOf("vendor/", ".bundle/", "tmp/", "log/"),
        ),
        ProjectType(
            name = "PHP/Composer",
            markers = setOf("composer.json", "composer.lock"),
            excludePaths = setOf("vendor/", "var/cache/", "var/log/"),
        ),
        ProjectType(
            name = ".NET",
            markers = setOf("*.csproj", "*.sln", "*.fsproj", "*.vbproj"),
            excludePaths = setOf("bin/", "obj/", "packages/", ".vs/", "Debug/", "Release/"),
        ),
    ),
    @field:JsonDeserialize(using = CommaSeparatedSetDeserializer::class)
    val commonExcludes: Set<String> = setOf(
        ".git/", ".svn/", ".hg/", ".idea/", ".vscode/", ".DS_Store",
        "*.log", "*.tmp", "*.temp", "*.swp", "*.bak", ".history/",
        ".venv/", "__pycache__/", ".pytest_cache/", ".mypy_cache/",
        ".ruff_cache/", ".tox/", ".nox/", ".nyc_output/", ".terraform/",
    ),
)

/** Developer/debug mode toggle — gates internal diagnostic features. */
data class DeveloperConfig(
    @param:JsonProperty("enabled") val isEnabled: Boolean = true,
    @param:JsonProperty("active") val isActive: Boolean = false,
)

/** Supported outbound proxy types. */
enum class ProxyType {
    NONE,
    HTTP,
    HTTPS,
    SOCKS5,
    SYSTEM,
}

data class ProxyConfig(
    val type: ProxyType = ProxyType.NONE,
    val host: String = "",
    val port: Int = 8080,
    val username: String = "",
    val password: String = "",
) {
    companion object {
        private const val KEYCHAIN_PASSWORD_PLACEHOLDER = "***keychain***"

        /** Per-[ProxyType] key used to store/retrieve the password via [SecureKeyManager]. */
        private fun getStorageKey(proxyType: ProxyType): String = "proxy.${proxyType.name.lowercase()}.password"

        /** True if [password] is a real value, not blank and not the keychain placeholder. */
        fun isActualPassword(password: String): Boolean = password.isNotBlank() && password != KEYCHAIN_PASSWORD_PLACEHOLDER

        /** Retrieves the securely stored password for [proxyType], or null if none is stored. */
        fun getSecurePassword(proxyType: ProxyType): String? = SecureKeyManager.retrieveSecretKey(getStorageKey(proxyType))

        /** Stores (or removes, if [password] is empty) the password for [proxyType] in secure storage. */
        fun setSecurePassword(proxyType: ProxyType, password: String): SecureKeyManager.StorageResult = if (password.isEmpty()) {
            // Remove password if empty
            SecureKeyManager.removeSecretKey(getStorageKey(proxyType))
            SecureKeyManager.StorageResult(
                isSuccess = true,
                method = StorageMethod.KEYCHAIN,
            )
        } else {
            SecureKeyManager.storeSecuredKey(getStorageKey(proxyType), password)
        }

        /**
         * Get the placeholder to use in YAML for securely stored password.
         */
        fun getPasswordPlaceholder(): String = KEYCHAIN_PASSWORD_PLACEHOLDER
    }
}

data class ChatConfig(
    /** Max tokens reserved for the response. */
    val maxTokens: Int = 8000,
    /** BCP-47 locale forcing the AI to respond in a given language; null means no forced locale. */
    val defaultResponseAILocale: String? = null,
)

/**
 * Memory quality/cost preset modes.
 *
 * - [COMPACT]  – Aggressive summarization. Fires early, prunes hard, keeps small summaries.
 *               Best for long sessions or cost-sensitive models.
 * - [BALANCED] – Current defaults. Good quality/cost trade-off for general use.
 * - [DETAIL]   – Minimal summarization. Keeps more verbatim turns and richer summaries.
 *               Best for short sessions, coding, or precise recall tasks.
 */
enum class MemoryMode { COMPACT, BALANCED, DETAIL }

/**
 * Memory configuration. All fields are required and non-null.
 * Select a [mode] to load the full preset via [MemoryConfig.preset]; the mode field is
 * kept alongside the values so it can be persisted and displayed in settings.
 *
 * Preset values by mode:
 * ```
 * Field                      | COMPACT | BALANCED | DETAIL
 * ---------------------------|---------|----------|-------
 * summarizationThreshold     |  0.25   |   0.40   |  0.60
 * protectedRecentTurns       |    3    |     6    |   10
 * summarizationPruneFraction |  0.80   |   0.65   |  0.50
 * maxKeyFacts                |   15    |    30    |   50
 * maxMainTopics              |    8    |    15    |   25
 * maxSummaryLength (chars)   |  1000   |  2000    | 4000
 * memoryBudgetFraction       |  0.30   |   0.40   |  0.50
 * ```
 *
 * Preset trade-offs:
 * ```
 * Mode     | Token cost | Context quality | Best for
 * ---------|------------|-----------------|---------------------------
 * COMPACT  | Low        | Less detail     | Long sessions, cheap models
 * BALANCED | Medium     | Medium          | General use (default)
 * DETAIL   | High       | High fidelity   | Short sessions, coding
 * ```
 */
data class MemoryConfig(
    val mode: MemoryMode = MemoryMode.BALANCED,
    /**
     * Fraction of [memoryBudgetFraction] × context-window tokens at which summarization
     * is triggered. Lower values fire earlier. Range: 0.0–1.0.
     */
    val summarizationThreshold: Double = 0.40,
    /**
     * Number of the most-recent conversation messages always kept verbatim and
     * never included in a summarization batch.
     */
    val protectedRecentTurns: Int = 6,
    /**
     * Fraction of eligible (non-protected) messages pruned in each summarization cycle,
     * oldest first. Range: 0.0–1.0.
     */
    val summarizationPruneFraction: Double = 0.65,
    /**
     * Maximum number of distinct key facts retained in the structured conversation summary.
     */
    val maxKeyFacts: Int = 30,
    /**
     * Maximum number of distinct topic labels tracked across summary merges.
     */
    val maxMainTopics: Int = 15,
    /**
     * Character cap for the fallback extractive summary when AI summarization is unavailable.
     */
    val maxSummaryLength: Int = 2000,
    /**
     * Fraction of the model's total context window reserved for conversation history.
     * Range: 0.0–1.0.
     */
    val memoryBudgetFraction: Double = 0.40,
) {
    companion object {
        /** Aggressive summarization — lower token cost, less detail. */
        val COMPACT = MemoryConfig(
            mode = MemoryMode.COMPACT,
            summarizationThreshold = 0.25,
            protectedRecentTurns = 3,
            summarizationPruneFraction = 0.80,
            maxKeyFacts = 15,
            maxMainTopics = 8,
            maxSummaryLength = 1000,
            memoryBudgetFraction = 0.30,
        )

        /** Current defaults — good quality/cost trade-off. */
        val BALANCED = MemoryConfig(
            mode = MemoryMode.BALANCED,
            summarizationThreshold = 0.40,
            protectedRecentTurns = 6,
            summarizationPruneFraction = 0.65,
            maxKeyFacts = 30,
            maxMainTopics = 15,
            maxSummaryLength = 2000,
            memoryBudgetFraction = 0.40,
        )

        /** Minimal summarization — high fidelity, more tokens consumed. */
        val DETAIL = MemoryConfig(
            mode = MemoryMode.DETAIL,
            summarizationThreshold = 0.60,
            protectedRecentTurns = 10,
            summarizationPruneFraction = 0.50,
            maxKeyFacts = 50,
            maxMainTopics = 25,
            maxSummaryLength = 4000,
            memoryBudgetFraction = 0.50,
        )

        /** Returns the full preset [MemoryConfig] for the given [mode]. */
        fun preset(mode: MemoryMode): MemoryConfig = when (mode) {
            MemoryMode.COMPACT -> COMPACT
            MemoryMode.BALANCED -> BALANCED
            MemoryMode.DETAIL -> DETAIL
        }
    }
}

/**
 * RAG (Retrieval-Augmented Generation) configuration.
 * Controls how relevant documents are retrieved from the knowledge base.
 */
data class RagConfig(
    /** Maximum number of documents to retrieve from vector search */
    val vectorSearchMaxResults: Int = 20,
    /** Minimum similarity score for vector search results (0.0 to 1.0) */
    val vectorSearchMinScore: Double = 0.3,
    /** Maximum number of final documents to return after hybrid fusion */
    val hybridMaxResults: Int = 15,
    /** RRF constant for rank fusion algorithm (standard value is 60) */
    val rankFusionConstant: Int = 60,
    /** Use absolute file paths in citations (true) or relative filenames (false) */
    val useAbsolutePathInCitations: Boolean = true,
    /** How to format source citations in RAG responses (MINIMAL, COMPACT, DETAILED) */
    val citationStyle: MetadataAwareContentInjector.CitationStyle = MetadataAwareContentInjector.CitationStyle.COMPACT,
    /** Tier 1 (Document Summary Index) on by default — cheap, one LLM call per document. */
    @param:JsonProperty("document_summary_index_enabled") val isDocumentSummaryIndexEnabled: Boolean = true,
    /** Multiplicative chunk-priority boost for chunks whose document matches a Tier-1 candidate. */
    val documentSummaryBoostFactor: Double = 1.3,
    /** How many candidate documents Tier 1's own retrieval step returns. */
    val documentSummaryTopM: Int = 6,
    /** Also show the top Tier-1 summaries as extra context, not just use them to boost chunks. */
    @param:JsonProperty("inject_document_summaries") val shouldInjectDocumentSummaries: Boolean = true,
    /** LLM-summary contextual chunk-prefix toggle (consumes the Tier-1 DocumentSummarizer). Off by
     *  default — adds indexing-time latency/cost; the free heuristic prefix is always on. */
    @param:JsonProperty("contextual_chunk_summaries") val useContextualChunkSummaries: Boolean = false,
    /** Ask the RAG intent classifier for PARAPHRASE/DOC_STYLE query rewrites alongside the
     *  RAG/SEARCH/SKIP routing decision, then search with all variants. No extra LLM call —
     *  reuses the existing classification response. */
    @param:JsonProperty("query_expansion_enabled") val isQueryExpansionEnabled: Boolean = true,
    /** Max number of extra query variants (beyond the original) used per RAG-routed query. */
    val queryExpansionVariants: Int = 2,
    /** Optional reranking stage applied after RRF fusion. Off by default — [RerankerMode.LLM]
     *  adds one more LLM round-trip per RAG-routed query. */
    val reranker: RerankerMode = RerankerMode.NONE,
    /** MMR-based diversity selection as the final retrieval step, reducing redundant near-duplicate
     *  chunks in the result set. On by default — free in the common case (fast path skips
     *  re-embedding when every candidate is already from a distinct file), only pays an extra
     *  small batch-embedding call on the mixed-file-origin slow path. */
    @param:JsonProperty("diversity_selection_enabled") val isDiversitySelectionEnabled: Boolean = true,
    /** MMR relevance-vs-diversity tradeoff in `[0, 1]`: 1.0 = pure relevance, 0.0 = pure diversity. */
    val mmrLambda: Double = 0.7,
)

/** Reranking strategy applied to RRF-fused candidates. */
enum class RerankerMode { NONE, LLM }

/**
 * Minimum allowed value (in seconds) for [ModelsConfig.requestTimeoutInSeconds].
 * Prevents users from configuring a timeout so low that every AI request fails immediately.
 */
const val MIN_MODEL_TIMEOUT_SECONDS: Long = 5

/**
 * Global model execution settings.
 *
 * Per-provider model names (utility, embedding, image, vision) are now stored directly on each
 * [ProviderInstance]'s [ProviderSettings]. This class intentionally no longer contains
 * per-provider fields — they were removed in favour of instance-level configuration so that
 * multiple instances of the same provider type can each have independent model assignments.
 *
 * Existing `askimo.yml` files that still contain per-provider sub-keys (e.g.
 * `models.ollama.embedding_model`) will deserialize silently — the unknown fields are ignored
 * by Jackson (`FAIL_ON_UNKNOWN_PROPERTIES = false`). No migration or data loss occurs.
 */
data class ModelsConfig(
    val maxToolCallingRoundTrips: Int = 50,
    /**
     * Single, unified request timeout (in seconds) applied to both the secondary/utility model
     * (title generation, RAG query compression, summarization) and the primary/streaming model.
     * Set generously to accommodate slow local models and cloud reasoning models with extended
     * thinking. Clamped to a minimum of [MIN_MODEL_TIMEOUT_SECONDS].
     */
    val requestTimeoutInSeconds: Long = 600,
    /**
     * How long (in milliseconds) [io.askimo.core.providers.sendStreamingMessageWithCallback]
     * waits for a tool-approval decision (`onToolApprovalRequired`'s `approve`/`deny`) before
     * treating the request as timed out and denying it automatically.
     */
    val toolApprovalTimeoutMs: Long = 120_000,
)

/**
 * Persisted state for Askimo's built-in local LLM engine (see
 * [io.askimo.core.providers.local.LocalAIProcessManager]), so the model that was actually
 * resident in the previous session is automatically reloaded the next time the app starts
 */
data class LocalLlmConfig(
    /**
     * [io.askimo.core.providers.llama.LlamaModelEntry.fileName] of the last model that was
     * actually loaded into the `llama-server` child process. Null if no model has ever been loaded.
     */
    val lastSelectedModelFileName: String? = null,
    /** [io.askimo.core.providers.llama.LlamaModelEntry.isEmbedding] for [lastSelectedModelFileName]. */
    @param:JsonProperty("last_selected_model_is_embedding") val isLastSelectedModelEmbedding: Boolean = false,
    /**
     * Explicit context-window size (`--ctx-size`) passed to every `llama-server` launch
     */
    val ctxSize: Int = 8192,
    /**
     * Number of transformer layers offloaded to GPU (`--n-gpu-layers`). `0` = fully CPU (the
     * default, matching [io.askimo.core.providers.llama.LlamaServerCatalog]'s CPU-only release
     * builds). Dormant today since no catalog build currently ships GPU acceleration, but kept
     * configurable so it's ready the moment a GPU-enabled build variant is added — the single
     * biggest lever on inference speed once available.
     */
    val nGpuLayers: Int = 0,
    /**
     * KV-cache quantization type for the K matrix (`--cache-type-k`), e.g. `f16`, `q8_0`, `q4_0`.
     * Quantizing the KV cache shrinks its memory footprint (roughly linear in [ctxSize] ×
     * layers × heads) — directly relevant on CPU-only hardware where KV cache, not compute, is
     * often the real limiter on how large [ctxSize] can safely go. `f16` (no quantization) is the
     * safe default; llama-server requires `--flash-attn` whenever either cache type is
     * non-`f16` — see [io.askimo.core.providers.llama.LlamaBackend] for where that's
     * applied automatically.
     */
    val cacheTypeK: String = "f16",
    /** KV-cache quantization type for the V matrix (`--cache-type-v`) — see [cacheTypeK]'s doc. */
    val cacheTypeV: String = "f16",
    /**
     * Prompt-processing (prefill) batch size (`--batch-size` / `-b`). Controls how many prompt
     * tokens llama-server processes per logical batch — the main knob on "time to first token"
     * for large prompts, which matters here since Askimo feeds RAG context + system prompt +
     * conversation history on every request (see
     * [io.askimo.core.memory.TokenAwareSummarizingMemory]). Larger values process prompts faster
     * at the cost of a bigger one-time memory/compute spike; llama-server's own default (2048)
     * is a safe starting point.
     */
    val batchSize: Int = 2048,
    /**
     * Physical micro-batch size (`--ubatch-size` / `-ub`) — the actual batch size used internally
     * per compute step; must be `<= batchSize`. llama-server's own default (512) works well
     * alongside the default [batchSize]; lowering it reduces peak memory during prompt processing
     * at some further throughput cost, useful on very memory-constrained machines.
     */
    val ubatchSize: Int = 512,
    /**
     * Enables Flash Attention kernels (`--flash-attn`) — reduces both memory and latency on
     * supported builds/hardware. Default `true` since it's effectively a free speedup when
     * supported; llama-server silently falls back to standard attention if unsupported. **Always**
     * forced on regardless of this value whenever [cacheTypeK] or [cacheTypeV] is non-`f16`
     * (hard llama-server requirement — see [io.askimo.core.providers.llama.LlamaBackend]).
     */
    @param:JsonProperty("flash_attn") val isFlashAttnEnabled: Boolean = true,
    /**
     * Disables memory-mapped model loading (`--no-mmap`) — forces the whole model into RAM up
     * front instead of lazily paging it in from disk. Slower initial load, but avoids mid-generation
     * stalls from page faults on memory-constrained or slow-disk machines, where the default mmap
     * behavior can look like a random hang. Default `false` (use mmap) since it's faster to load
     * and fine on most hardware.
     */
    @param:JsonProperty("no_mmap") val isMmapDisabled: Boolean = false,
    /**
     * Locks the model into physical RAM (`--mlock`), preventing the OS from swapping it to disk
     * under memory pressure. Reduces the same class of "random hang" symptom as [isMmapDisabled] from a
     * different angle (preventing eviction rather than avoiding lazy paging); costs that much
     * RAM permanently for as long as the model is loaded. Default `false`.
     */
    @param:JsonProperty("mlock") val isMlockEnabled: Boolean = false,
    /**
     * Number of parallel request slots within a single `llama-server` child process
     * (`--parallel` / `-np`). Only relevant if more than one chat session ever hits the *same*
     * chat-slot process concurrently — see [io.askimo.core.providers.local.LocalAIProcessManager]'s
     * class doc for why chat vs. embedding contention is already eliminated by splitting into two
     * processes; this controls contention *within* one of those two processes. Default `1`
     * (serialize concurrent requests) since most desktop usage is single-session.
     */
    val numParallel: Int = 1,
    /**
     * Enables continuous batching (`--cont-batching`), letting llama-server interleave multiple
     * in-flight generations instead of fully serializing them. Only has an effect when
     * [numParallel] > 1. Default `true` (llama-server's own default) — negligible cost when
     * [numParallel] is 1.
     */
    @param:JsonProperty("cont_batching") val isContBatchingEnabled: Boolean = true,
    /**
     * Skips llama-server's internal warmup inference pass (`--no-warmup`), shaving a few seconds
     * off model load time at the cost of a slightly slower *first* real request (which then pays
     * the warmup cost instead). Default `false` (warm up during load, not during the user's first
     * message).
     */
    @param:JsonProperty("no_warmup") val isWarmupDisabled: Boolean = false,
    /**
     * NUMA optimization strategy (`--numa <mode>`) — one of `""` (not passed / disabled),
     * `distribute`, `isolate`, or `numactl`. Only matters on multi-socket/NUMA workstations;
     * harmless no-op elsewhere. Default `""` (disabled).
     */
    val numaMode: String = "",
    /**
     * Server-side cap on generated tokens per response (`--n-predict`). `-1` (the default) means
     * unlimited / not passed — generation length is instead controlled by the client request
     * (langchain4j's own max-tokens parameter) and natural stop tokens. A belt-and-suspenders
     * safety net more than a day-to-day tuning knob; most users should leave this at `-1`.
     */
    val nPredict: Int = -1,
    /**
     * RoPE frequency base override (`--rope-freq-base`) for extending a model's effective context
     * beyond its native trained length ("self-extend"). `0.0` (the default) means not passed —
     * use the model's own trained value. Generally reduces output quality the further beyond
     * native length you push, so leave at `0.0` unless you specifically need a larger [ctxSize]
     * than the model was trained for and accept the quality tradeoff.
     */
    val ropeFreqBase: Double = 0.0,
    /** RoPE frequency scale override (`--rope-freq-scale`) — paired with [ropeFreqBase] for the same self-extend use case; `0.0` means not passed. */
    val ropeFreqScale: Double = 0.0,
    /**
     * llama.cpp GitHub release tag the default download URLs below were mirrored from. **Not**
     * exposed in Settings UI — this (and every `*DownloadUrl` field below) is here purely so an
     * advanced user can see/hand-edit it directly in `askimo.yml` (`local_llm.release_tag`) if
     * they need to point at a different release or a mirror, without digging through source.
     * [io.askimo.core.providers.llama.LlamaServerDownloader.installedVersion] records whichever
     * tag was actually extracted, independent of this field.
     */
    val releaseTag: String = "b11433",
    /**
     * Base URL the default `*DownloadUrl` fields below are built from — the
     * `askimo-ai/askimo-thirdparties` repo, which mirrors upstream `ggml-org/llama.cpp` release
     * assets as a dedicated release per [releaseTag] (see `tools/bin/llama-release.sh`). Assets
     * are download exactly as-is (byte-for-byte, hence [macosSha256] etc. staying unchanged from
     * the upstream originals) — mirroring only protects against upstream GitHub release pruning
     * or asset-layout churn, not against needing re-verification of what's actually hosted.
     */
    val llamaMirrorBaseUrl: String = "https://github.com/askimo-ai/askimo-thirdparties/releases/download/llama-$releaseTag",
    /** Download URL for the macOS (arm64) `llama-server` release archive. Hand-editable in `askimo.yml` only — see [releaseTag]. */
    val macosDownloadUrl: String = "$llamaMirrorBaseUrl/llama-$releaseTag-bin-macos-arm64.tar.gz",
    /** Download URL for the Linux x86_64 `llama-server` release archive. Hand-editable in `askimo.yml` only — see [releaseTag]. */
    val linuxX86DownloadUrl: String = "$llamaMirrorBaseUrl/llama-$releaseTag-bin-ubuntu-x64.tar.gz",
    /** Download URL for the Linux aarch64 `llama-server` release archive. Hand-editable in `askimo.yml` only — see [releaseTag]. */
    val linuxArmDownloadUrl: String = "$llamaMirrorBaseUrl/llama-$releaseTag-bin-ubuntu-arm64.tar.gz",
    /** Download URL for the Windows x86_64 `llama-server` release archive. Hand-editable in `askimo.yml` only — see [releaseTag]. */
    val windowsX86DownloadUrl: String = "$llamaMirrorBaseUrl/llama-$releaseTag-bin-win-cpu-x64.zip",
    /** Download URL for the Windows aarch64 `llama-server` release archive. Hand-editable in `askimo.yml` only — see [releaseTag]. */
    val windowsArmDownloadUrl: String = "$llamaMirrorBaseUrl/llama-$releaseTag-bin-win-cpu-arm64.zip",
    /**
     * SHA-256 of the macOS (arm64) `llama-server` release archive for [releaseTag], pinned so
     * [io.askimo.core.providers.llama.LlamaServerDownloader.download] can verify archive
     * integrity before extraction — a `Content-Length` match alone only rules out truncation, not
     * a mirror/CDN serving substitute bytes of the exact expected length. Hand-editable in
     * `askimo.yml` only, alongside [macosDownloadUrl] — both must be updated together whenever
     * [releaseTag] (or a mirror URL) changes.
     */
    val macosSha256: String = "5e7b2383009facb31404f308cdb9edd1fb15131330801408fb582bd05e188f97",
    /** SHA-256 of the Linux x86_64 `llama-server` release archive for [releaseTag] — see [macosSha256]. */
    val linuxX86Sha256: String = "d6ff12a557793e302ddbba9660a0f045c403e2f67ab5dcdc1254b343c560c015",
    /** SHA-256 of the Linux aarch64 `llama-server` release archive for [releaseTag] — see [macosSha256]. */
    val linuxArmSha256: String = "9261c811ece17f236508edaa861042b40d8e673874f2eb3c3f524649dd4269fd",
    /** SHA-256 of the Windows x86_64 `llama-server` release archive for [releaseTag] — see [macosSha256]. */
    val windowsX86Sha256: String = "301943380e45deae3991d42dddd03fae65c6a4963a5d882328a60208b43aa9e0",
    /** SHA-256 of the Windows aarch64 `llama-server` release archive for [releaseTag] — see [macosSha256]. */
    val windowsArmSha256: String = "c415c3576dd673d31da874c57ef8863f9592b8f0e1f092290271cbaf619b2ade",
)

/**
 * Configuration for the Askimo business analytics system.
 * Lives under the `analytics:` key in askimo.yml.
 */
data class AnalyticsConfig(
    /** True only when the user has explicitly opted in via the consent dialog. Default false. */
    @param:JsonProperty("opted_in") val isOptedIn: Boolean = false,
    val endpoint: String = "https://analytics.$DOMAIN/ingest",
)

/**
 * Supported web search backends.
 * Resolution order: user-configured backend → DuckDuckGo fallback (zero-config).
 */
enum class WebSearchBackend {
    DUCKDUCKGO,
    SEARXNG,
    BRAVE,
    TAVILY,
    SERPLY,
}

private const val WEB_SEARCH_KEY_BRAVE = "websearch.brave.key"
private const val WEB_SEARCH_KEY_TAVILY = "websearch.tavily.key"
private const val WEB_SEARCH_KEY_SERPLY = "websearch.serply.key"
private const val WEB_SEARCH_KEY_PLACEHOLDER = "***keychain***"

/**
 * Configuration for the built-in web search feature.
 * Lives under the `web_search:` key in askimo.yml.
 *
 * API keys are stored securely via [SecureKeyManager] — the YAML holds a
 * `***keychain***` placeholder, never the raw key value.
 */
data class WebSearchConfig(
    val backend: WebSearchBackend = WebSearchBackend.DUCKDUCKGO,
    val searxngEndpoint: String = "https://searx.be",
    @param:JsonProperty("enabled") val isEnabled: Boolean = true,
    /** Raw field — may be blank or `***keychain***`. Use [AppConfig.webSearch] resolved accessors. */
    val braveApiKey: String = "",
    /** Raw field — may be blank or `***keychain***`. Use [AppConfig.webSearch] resolved accessors. */
    val tavilyApiKey: String = "",
    /** Raw field — may be blank or `***keychain***`. Use [AppConfig.webSearch] resolved accessors. */
    val serplyApiKey: String = "",
) {
    companion object {
        /** True if [value] is the keychain placeholder (i.e. not a real key). */
        fun isKeyPlaceholder(value: String): Boolean = value == WEB_SEARCH_KEY_PLACEHOLDER

        /** True if [value] is a real key — not blank and not the placeholder. */
        fun isActualKey(value: String): Boolean = value.isNotBlank() && !isKeyPlaceholder(value)

        /** Retrieves the securely stored Brave API key, or null if none is stored. */
        fun getSecureBraveKey(): String? = SecureKeyManager.retrieveSecretKey(WEB_SEARCH_KEY_BRAVE)

        /** Retrieves the securely stored Tavily API key, or null if none is stored. */
        fun getSecureTavilyKey(): String? = SecureKeyManager.retrieveSecretKey(WEB_SEARCH_KEY_TAVILY)

        /** Retrieves the securely stored Serply API key, or null if none is stored. */
        fun getSecureSerplyKey(): String? = SecureKeyManager.retrieveSecretKey(WEB_SEARCH_KEY_SERPLY)

        /** Stores (or removes, if [key] is empty) the Brave API key in secure storage. */
        fun setSecureBraveKey(key: String): SecureKeyManager.StorageResult = if (key.isEmpty()) {
            SecureKeyManager.removeSecretKey(WEB_SEARCH_KEY_BRAVE)
            SecureKeyManager.StorageResult(isSuccess = true, method = SecureKeyManager.StorageMethod.KEYCHAIN)
        } else {
            SecureKeyManager.storeSecuredKey(WEB_SEARCH_KEY_BRAVE, key)
        }

        /** Stores (or removes, if [key] is empty) the Tavily API key in secure storage. */
        fun setSecureTavilyKey(key: String): SecureKeyManager.StorageResult = if (key.isEmpty()) {
            SecureKeyManager.removeSecretKey(WEB_SEARCH_KEY_TAVILY)
            SecureKeyManager.StorageResult(isSuccess = true, method = SecureKeyManager.StorageMethod.KEYCHAIN)
        } else {
            SecureKeyManager.storeSecuredKey(WEB_SEARCH_KEY_TAVILY, key)
        }

        /** Stores (or removes, if [key] is empty) the Serply API key in secure storage. */
        fun setSecureSerplyKey(key: String): SecureKeyManager.StorageResult = if (key.isEmpty()) {
            SecureKeyManager.removeSecretKey(WEB_SEARCH_KEY_SERPLY)
            SecureKeyManager.StorageResult(isSuccess = true, method = SecureKeyManager.StorageMethod.KEYCHAIN)
        } else {
            SecureKeyManager.storeSecuredKey(WEB_SEARCH_KEY_SERPLY, key)
        }
        fun getKeyPlaceholder(): String = WEB_SEARCH_KEY_PLACEHOLDER
    }
}

/**
 * Supported speech-to-text / text-to-speech backends.
 *
 * Voice is a convenience layer on top of the existing text chat pipeline (see
 * [io.askimo.core.providers.sendStreamingMessageWithCallback]) and is resolved
 * **independently** of the active chat [io.askimo.core.providers.ModelProvider] —
 * e.g. a user can chat with Gemini while using OpenAI Whisper for transcription,
 * or a fully local/free STT+TTS stack.
 *
 * - [OPENAI]: Cloud API (Whisper for STT, OpenAI TTS for TTS). Requires an API key.
 * - [LOCAL_WHISPER_CPP]: STT-only. Talks to a user-hosted whisper.cpp/faster-whisper
 *   server exposing an OpenAI-compatible `/v1/audio/transcriptions` endpoint. Free, offline-capable.
 * - [LOCAL_WHISPER_FFM]: STT-only. Runs whisper.cpp **in-process** via the Java Foreign Function
 *   & Memory API (no separate server process) — see `io.askimo.ui.voice.impl.whispercpp` in
 *   `desktop-shared`. Requires a downloaded `ggml-*.bin` model file ([VoiceConfig.localWhisperModelPath]).
 *   Free, fully offline, lowest latency of the local options (no HTTP hop).
 * - [LOCAL_PIPER]: TTS-only. Talks to a user-hosted Piper HTTP server. Free, offline-capable.
 * - [SYSTEM]: TTS-only. Shells out to the operating system's built-in TTS engine (macOS `say`,
 *   Windows SAPI via PowerShell, Linux `espeak-ng`). Free, fully offline, zero configuration —
 *   but voice quality is more robotic than OpenAI/Piper's neural voices, and requires `espeak-ng`
 *   to be installed on Linux (macOS/Windows ship a TTS engine out of the box). The default
 *   [VoiceConfig.ttsProvider] since it requires no API keys/setup and works out of the box.
 */
enum class VoiceProvider {
    OPENAI,
    LOCAL_WHISPER_CPP,
    LOCAL_WHISPER_FFM,
    LOCAL_PIPER,
    SYSTEM,
}

private const val VOICE_OPENAI_KEY = "voice.openai.key"
private const val VOICE_KEY_PLACEHOLDER = "***keychain***"

/**
 * Configuration for the voice input/output feature.
 * Lives under the `voice:` key in askimo.yml. Enabled by default, using fully local/offline
 * providers ([VoiceProvider.LOCAL_WHISPER_FFM] for STT, [VoiceProvider.SYSTEM] for TTS) that
 * require no API keys/setup — zero-friction out of the box.
 *
 * The OpenAI API key used for voice is intentionally **separate** from any `OPENAI`
 * [io.askimo.core.providers.ProviderInstance] key — a user may chat exclusively with
 * another provider (Anthropic, Gemini, Ollama...) yet still want OpenAI Whisper/TTS for voice.
 * [useProviderKeyForVoice] offers a convenience toggle so the Settings UI can optionally
 * reuse an existing OpenAI provider instance's key instead of requiring the user to paste it again.
 *
 * API keys are stored securely via [SecureKeyManager] — the YAML holds a
 * `***keychain***` placeholder, never the raw key value.
 */
data class VoiceConfig(
    @param:JsonProperty("enabled") val isEnabled: Boolean = true,
    val sttProvider: VoiceProvider = VoiceProvider.LOCAL_WHISPER_FFM,
    val ttsProvider: VoiceProvider = VoiceProvider.SYSTEM,
    val sttModel: String = "whisper-1",
    val ttsModel: String = "tts-1",
    val ttsVoice: String = "alloy",
    /**
     * Playback speed multiplier passed to the TTS provider's `speed` parameter.
     * OpenAI's `/v1/audio/speech` accepts 0.25–4.0 (1.0 = normal speed). Applied the same way
     * for [VoiceProvider.LOCAL_PIPER] since its OpenAI-compatible endpoint accepts the same field.
     */
    val ttsSpeed: Double = 1.0,
    /**
     * When true and [openAiApiKey] is blank, Settings UI may offer to reuse the key from an
     * existing `OPENAI` provider instance instead of requiring a separate paste. Purely a UX
     * convenience flag — resolution of the actual key happens at the call site, not here.
     */
    val useProviderKeyForVoice: Boolean = true,
    /** Raw field — may be blank or `***keychain***`. Use [AppConfig.voice] for the resolved value. */
    val openAiApiKey: String = "",
    /** Base URL of a user-hosted whisper.cpp/faster-whisper server (OpenAI-compatible API). */
    val localSttEndpoint: String = "http://localhost:8081",
    /**
     * Absolute path to a downloaded `ggml-*.bin` whisper.cpp model file, used only when
     * [sttProvider] is [VoiceProvider.LOCAL_WHISPER_FFM]. Blank means no model has been
     * downloaded yet — the Settings UI shows a "Download model" prompt in that case instead
     * of allowing the provider to be used. Downloaded models live under
     * `io.askimo.core.util.AskimoHome.whisperModelsDir()` so they survive app updates/reinstalls.
     */
    val localWhisperModelPath: String = "",
    /**
     * Base URL (no trailing slash) the Settings UI downloads [io.askimo.ui.voice.impl.whispercpp.WhisperModelCatalog]
     * `ggml-*.bin` files from. Defaults to the official `ggerganov/whisper.cpp` Hugging Face repo;
     * configurable so users behind a mirror/proxy or in a region where huggingface.co is blocked
     * can point this at an alternate host serving the same filenames.
     */
    val whisperModelBaseUrl: String = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main",
    /** Base URL of a user-hosted Piper HTTP server. */
    val localTtsEndpoint: String = "http://localhost:5000",
    /**
     * When true, stopping a voice dictation recording automatically sends the transcribed
     * text as a chat message instead of just inserting it into the input field for review —
     * makes the whole record → transcribe → send flow fully hands-free. Off by default so
     * users can proofread/edit the transcript before sending.
     */
    @param:JsonProperty("auto_send_transcript") val shouldAutoSendTranscript: Boolean = false,
    /**
     * When true, a completed AI response is automatically spoken aloud (via [ttsProvider])
     * as soon as it finishes streaming — no need to click the 🔊 play button on each message.
     * Off by default; the per-message 🔊 button remains available either way.
     */
    @param:JsonProperty("auto_play_responses") val shouldAutoPlayResponses: Boolean = false,
    /**
     * When true, a voice-dictation recording automatically stops (and transcribes) once the
     * user has paused speaking for [autoStopSilenceDurationMs], instead of requiring a manual
     * click/shortcut to stop — mirrors Siri/Alexa-style "speak, then it just knows you're done."
     * Defaults on: at the default 1.5s pause threshold, false positives from normal mid-sentence
     * pauses are unlikely, and manual click-to-stop remains available at any time as an override.
     */
    @param:JsonProperty("auto_stop_on_silence") val shouldAutoStopOnSilence: Boolean = true,
    /**
     * How long (ms) the mic must stay below the RMS silence threshold before an in-progress
     * recording is auto-stopped, when [shouldAutoStopOnSilence] is enabled. Only takes effect after
     * at least one burst of actual speech was detected, so a recording that opens into silence
     * (e.g. a slow mic permission prompt) doesn't immediately auto-finalize into an empty/no-op
     * transcription.
     */
    val autoStopSilenceDurationMs: Long = 2_500L,
    /**
     * When true, a growing live transcript is written into the input field
     * while recording, for STT providers that support it (see
     * `io.askimo.ui.voice.StreamingSpeechToTextService`; currently only
     * `io.askimo.ui.voice.impl.whispercpp.WhisperCppFfmSpeechToTextService`). Defaults on, but
     * kept as a dedicated kill switch separate from [sttProvider] itself — if the incremental
     * re-transcription logic ever misbehaves (e.g. garbled/duplicated partial text) for some
     * model/platform combination, users can flip this off and fall back to the original,
     * well-tested "record → stop → transcribe once" flow without losing local whisper.cpp
     * entirely. No effect on non-streaming providers (OpenAI, local whisper.cpp server), which
     * never produce partial updates regardless of this flag.
     */
    @param:JsonProperty("live_transcription_enabled") val isLiveTranscriptionEnabled: Boolean = true,
    /**
     * Voice names accepted by OpenAI's `/v1/audio/speech` `voice` parameter — shown as a
     * dropdown (not free text) in Settings > Voice since any other value is rejected by the
     * API. Kept here (rather than hardcoded in the UI) so that when OpenAI ships a new voice,
     * users can add it to `askimo.yml` (`voice.open_ai_tts_voices`) themselves and pick it up
     * immediately, without waiting for an Askimo release.
     */
    val openAiTtsVoices: List<String> = listOf(
        "alloy", "ash", "coral", "echo", "fable", "onyx", "nova", "sage", "shimmer", "verse",
    ),
    /**
     * Max number of distinct AI messages whose synthesized TTS audio is kept in the in-memory
     * playback cache (see `VoicePlaybackController`), so replaying/stopping a recently-played
     * response (e.g. via the "toggle last response playback" shortcut) doesn't re-hit the TTS
     * API. Purely a runtime, app-lifetime cache — never persisted to disk. Oldest entry is
     * evicted first once this cap (or [ttsCacheMaxBytes]) is exceeded.
     */
    val ttsCacheMaxMessages: Int = 5,
    /** Max total bytes of synthesized audio kept across all cached messages. See [ttsCacheMaxMessages]. */
    val ttsCacheMaxBytes: Long = 4L * 1024 * 1024,
) {
    /**
     * Whether [sttProvider] is [VoiceProvider.LOCAL_WHISPER_FFM] but its required `ggml-*.bin`
     * model file ([localWhisperModelPath]) hasn't been downloaded yet (or no longer exists on
     * disk). Split out from [isSttAvailable] so callers that need to distinguish "voice is off"
     * from "voice is on, just needs a one-time model download" (e.g. to prompt the download
     * instead of just hiding the mic) can do so without re-deriving this check themselves.
     */
    fun isLocalWhisperModelMissing(): Boolean {
        if (sttProvider != VoiceProvider.LOCAL_WHISPER_FFM) return false
        return localWhisperModelPath.isBlank() ||
            !runCatching { Files.exists(Path.of(localWhisperModelPath)) }.getOrDefault(false)
    }

    /**
     * Whether STT (microphone/dictation) is actually usable, not just "configured".
     *
     * [VoiceProvider.LOCAL_WHISPER_FFM] (the default [sttProvider]) also needs a downloaded
     * `ggml-*.bin` model file ([localWhisperModelPath]) — without this check the mic would be
     * enabled out of the box and only fail after recording.
     */
    fun isSttAvailable(): Boolean = isEnabled && !isLocalWhisperModelMissing()

    companion object {
        fun isKeyPlaceholder(value: String): Boolean = value == VOICE_KEY_PLACEHOLDER
        fun isActualKey(value: String): Boolean = value.isNotBlank() && !isKeyPlaceholder(value)
        fun getSecureOpenAiKey(): String? = SecureKeyManager.retrieveSecretKey(VOICE_OPENAI_KEY)
        fun setSecureOpenAiKey(key: String): SecureKeyManager.StorageResult = if (key.isEmpty()) {
            SecureKeyManager.removeSecretKey(VOICE_OPENAI_KEY)
            SecureKeyManager.StorageResult(isSuccess = true, method = SecureKeyManager.StorageMethod.KEYCHAIN)
        } else {
            SecureKeyManager.storeSecuredKey(VOICE_OPENAI_KEY, key)
        }
        fun getKeyPlaceholder(): String = VOICE_KEY_PLACEHOLDER
    }
}

/**
 * Configuration for the optional OS-level "chat response completed" notification feature.
 * Lives under the `notifications:` key in askimo.yml.
 *
 * Enabled by default (opt-out) since it's a low-friction quality-of-life feature — unlike
 * [VoiceConfig] it requires no API keys/setup and has no meaningful side effects when on.
 */
data class NotificationsConfig(
    @param:JsonProperty("enabled") val isEnabled: Boolean = true,
    /**
     * When true (default), the OS notification is only shown while the Askimo window does not
     * have OS focus — i.e. the user has switched away to another app. When false, a notification
     * is shown every time a chat response completes, regardless of focus.
     */
    @param:JsonProperty("only_when_unfocused") val shouldNotifyOnlyWhenUnfocused: Boolean = true,
    /**
     * When true, the notification body includes a short plain-text preview of the completed
     * response (see `ChatCompletedEvent.preview`). Off by default for privacy — e.g. so a
     * response isn't shown on a locked/shared screen — leaving only a generic
     * "Response ready"/"Response failed" message.
     */
    @param:JsonProperty("show_details") val isDetailsVisible: Boolean = false,
)

/**
 * Configuration for the inline chat-input autocomplete ("ghost text") feature.
 * Lives under the `suggestions:` key in askimo.yml.
 *
 * History-based suggestions ([io.askimo.core.chat.service.HistoryBackedSuggestionService])
 * are always on — free, local-only, no AI call — so there's nothing to gate there.
 *
 * [isAiExtractionEnabled] gates the opt-in AI enhancement: when true, `PhraseHabitRefreshService`
 * periodically sends a sample of recent messages to the active AI provider — which may be a
 * cloud service — to learn generalized "typing habit" phrases, served by
 * [io.askimo.core.chat.service.PersistedPhraseSuggestionService]. Off by default — the only
 * part of this feature that sends chat content off-device.
 */
data class SuggestionsConfig(
    @param:JsonProperty("ai_extraction_enabled") val isAiExtractionEnabled: Boolean = false,
)

data class EditorConfig(
    val maxEditableFileSizeKb: Int = 2048,
    val maxSyntaxHighlightFileSizeKb: Int = 2048,
    val maxSearchMatches: Int = 1_000,
    val softWrapExtensions: List<String> = listOf("md", "txt", "rst", "adoc"),
    val undoGroupingMillis: Int = 700,
    val undoHistoryLimit: Int = 50,
    val undoHistoryMaxChars: Int = 1_000_000,
    val autosaveDelayMillis: Int = 800,
    val externalChangePollMillis: Int = 1_000,
) {
    fun isSoftWrapDefault(path: String): Boolean {
        val extension = File(path).extension
        return extension.isNotEmpty() && softWrapExtensions.any { it.equals(extension, ignoreCase = true) }
    }

    companion object {
        const val MIN_FILE_SIZE_KB = 1
        const val MAX_FILE_SIZE_KB = 8_192
        const val MIN_SEARCH_MATCHES = 1
        const val MAX_SEARCH_MATCHES = 10_000
        const val MIN_UNDO_GROUPING_MILLIS = 100
        const val MAX_UNDO_GROUPING_MILLIS = 5_000
        const val MIN_UNDO_HISTORY_LIMIT = 1
        const val MAX_UNDO_HISTORY_LIMIT = 500
        const val MIN_UNDO_HISTORY_MAX_CHARS = 1_024
        const val MAX_UNDO_HISTORY_MAX_CHARS = 10_000_000
        const val MIN_AUTOSAVE_DELAY_MILLIS = 100
        const val MAX_AUTOSAVE_DELAY_MILLIS = 60_000
        const val MIN_EXTERNAL_CHANGE_POLL_MILLIS = 250
        const val MAX_EXTERNAL_CHANGE_POLL_MILLIS = 60_000
    }
}

/**
 * Configuration for the Git status decorations shown in the Agents workspace file tree.
 * Lives under the `git_status:` key in askimo.yml.
 *
 * The feature is an add-on: when [isEnabled] is false no `git` process is started, no extra
 * file watches are registered and the tree renders without decorations. Status is computed
 * on demand for visible / open files only, so [maxConcurrentProcesses] and
 * [commandTimeoutMillis] bound the worst-case load on slower machines.
 */
data class GitStatusConfig(
    @param:JsonProperty("enabled") val isEnabled: Boolean = true,
    val maxConcurrentProcesses: Int = 2,
    val commandTimeoutMillis: Int = 5_000,
) {
    companion object {
        const val MIN_CONCURRENT_PROCESSES = 1
        const val MAX_CONCURRENT_PROCESSES = 8
        const val MIN_COMMAND_TIMEOUT_MILLIS = 500
        const val MAX_COMMAND_TIMEOUT_MILLIS = 60_000
    }
}

/**
 * Limits for Git diff views in the Agents editor. Lives under the `git_diff:` key in askimo.yml.
 * Hidden: no Settings UI and not in the default config template.
 *
 * Patches over [maxPatchLines] or [maxPatchBytes] are cut at the last full line and shown with a
 * summary. [maxEditSteps] bounds the working-tree diff that feeds both the gutter markers and
 * Compare with HEAD; its cost grows with the square of the value.
 */
data class GitDiffConfig(
    val maxPatchLines: Int = 20_000,
    val maxPatchBytes: Int = 2 * 1024 * 1024,
    val maxHighlightBytes: Int = 512 * 1024,
    val maxLineChars: Int = 2_000,
    val maxEditSteps: Int = 4_000,
) {
    companion object {
        const val MIN_PATCH_LINES = 1_000
        const val MAX_PATCH_LINES = 200_000
        const val MIN_PATCH_BYTES = 64 * 1024
        const val MAX_PATCH_BYTES = 32 * 1024 * 1024
        const val MIN_LINE_CHARS = 200
        const val MAX_LINE_CHARS = 20_000
        const val MIN_EDIT_STEPS = 500
        const val MAX_EDIT_STEPS = 6_000
    }
}

/**
 * Find in Files for the Agents workspace. Lives under the `workspace_search:` key in askimo.yml.
 *
 * Both caps count individual matches, not lines. The searchable file size is the editor's
 * [EditorConfig.maxEditableFileSizeKb], so every result can be opened and replaced.
 * [maxConcurrentScans] and [regexTimeoutMillisPerFile] apply only to the JVM fallback used
 * when the bundled ripgrep cannot start.
 */
data class WorkspaceSearchConfig(
    val maxResults: Int = 20_000,
    val maxMatchesPerFile: Int = 1_000,
    val debounceMillis: Int = 300,
    val extraExcludeGlobs: List<String> = emptyList(),
    val maxConcurrentScans: Int = 4,
    val regexTimeoutMillisPerFile: Int = 2_000,
) {
    companion object {
        const val SEARCH_HISTORY_LIMIT = 20
        const val MIN_RESULTS = 1
        const val MAX_RESULTS = 100_000
        const val MIN_MATCHES_PER_FILE = 1
        const val MAX_MATCHES_PER_FILE = 100_000
        const val MIN_DEBOUNCE_MILLIS = 0
        const val MAX_DEBOUNCE_MILLIS = 5_000
        const val MIN_CONCURRENT_SCANS = 1
        const val MAX_CONCURRENT_SCANS = 16
        const val MIN_REGEX_TIMEOUT_MILLIS = 100
        const val MAX_REGEX_TIMEOUT_MILLIS = 60_000
    }
}

/**
 * Review of the files an external agent changes during a turn. Lives under the `agent_changes:` key
 * in askimo.yml. Hidden: no Settings UI and not in the default config template.
 *
 * Git repositories are snapshotted with a temporary index; untracked files over
 * [maxUntrackedFileBytes] are left out. Folders outside any repository are copied, and a folder over
 * [maxCopyFiles], [maxCopyTotalBytes] is not tracked; single files over [maxCopyFileBytes] are skipped.
 */
data class AgentChangesConfig(
    @param:JsonProperty("enabled") val isEnabled: Boolean = true,
    val snapshotTimeoutMillis: Int = 30_000,
    val maxUntrackedFileBytes: Long = 10L * 1024 * 1024,
    val maxCopyFileBytes: Long = 5L * 1024 * 1024,
    val maxCopyFiles: Int = 20_000,
    val maxCopyTotalBytes: Long = 200L * 1024 * 1024,
) {
    companion object {
        const val MIN_SNAPSHOT_TIMEOUT_MILLIS = 1_000
        const val MAX_SNAPSHOT_TIMEOUT_MILLIS = 300_000
        const val MIN_FILE_BYTES = 1024L
        const val MAX_FILE_BYTES = 1024L * 1024 * 1024
        const val MIN_COPY_FILES = 1
        const val MAX_COPY_FILES = 1_000_000
        const val MIN_COPY_TOTAL_BYTES = 1024L * 1024
        const val MAX_COPY_TOTAL_BYTES = 10L * 1024 * 1024 * 1024
    }
}

data class AppConfigData(
    val embedding: EmbeddingConfig = EmbeddingConfig(),
    val retry: RetryConfig = RetryConfig(),
    val throttle: ThrottleConfig = ThrottleConfig(),
    val indexing: IndexingConfig = IndexingConfig(),
    val developer: DeveloperConfig = DeveloperConfig(),
    val chat: ChatConfig = ChatConfig(),
    val memory: MemoryConfig = MemoryConfig(),
    val rag: RagConfig = RagConfig(),
    val models: ModelsConfig = ModelsConfig(),
    val localLlm: LocalLlmConfig = LocalLlmConfig(),
    val proxy: ProxyConfig = ProxyConfig(),
    val analytics: AnalyticsConfig = AnalyticsConfig(),
    val webSearch: WebSearchConfig = WebSearchConfig(),
    val voice: VoiceConfig = VoiceConfig(),
    val notifications: NotificationsConfig = NotificationsConfig(),
    val suggestions: SuggestionsConfig = SuggestionsConfig(),
    val editor: EditorConfig = EditorConfig(),
    val gitStatus: GitStatusConfig = GitStatusConfig(),
    val gitDiff: GitDiffConfig = GitDiffConfig(),
    val workspaceSearch: WorkspaceSearchConfig = WorkspaceSearchConfig(),
    val agentChanges: AgentChangesConfig = AgentChangesConfig(),
    val context: AppContextParams = AppContextParams.noOp(),
    val currentLocale: String? = null,
)

object AppConfig {
    @Volatile private var cached: AppConfigData? = null

    // Lazy, thread-safe init
    private val delegate: AppConfigData
        get() =
            cached ?: synchronized(this) {
                cached ?: loadOnce().also { cached = it }
            }

    val embedding: EmbeddingConfig get() = delegate.embedding
    val retry: RetryConfig get() = delegate.retry
    val indexing: IndexingConfig get() = delegate.indexing
    val developer: DeveloperConfig get() = delegate.developer
    val chat: ChatConfig get() = delegate.chat
    val memory: MemoryConfig get() = delegate.memory
    val rag: RagConfig get() = delegate.rag
    val models: ModelsConfig get() = delegate.models
    val localLlm: LocalLlmConfig get() = delegate.localLlm
    val context: AppContextParams get() = delegate.context
    val analytics: AnalyticsConfig get() = delegate.analytics
    val editor: EditorConfig get() = delegate.editor

    /** Git status decorations in the workspace file tree. See [GitStatusConfig]. */
    val gitStatus: GitStatusConfig get() = delegate.gitStatus

    /** Limits for Git diff views in the Agents editor. See [GitDiffConfig]. */
    val gitDiff: GitDiffConfig get() = delegate.gitDiff

    /** Find in Files in the Agents workspace. See [WorkspaceSearchConfig]. */
    val workspaceSearch: WorkspaceSearchConfig get() = delegate.workspaceSearch

    /** Review of the files an external agent changes. See [AgentChangesConfig]. */
    val agentChanges: AgentChangesConfig get() = delegate.agentChanges

    /**
     * Raw web search configuration **without** keychain lookup.
     * API key fields may be blank or `***keychain***`.
     */
    val rawWebSearch: WebSearchConfig get() = delegate.webSearch

    /**
     * Web search configuration with the API key for the **currently selected** [WebSearchConfig.backend]
     * resolved from secure storage. Safe to pass directly to backends.
     *
     * Only the active backend's key is resolved — keys for other (unused) backends are left as-is
     * (blank or a `***keychain***` placeholder) to avoid unnecessary keychain/secure-storage lookups.
     */
    val webSearch: WebSearchConfig
        get() {
            val config = delegate.webSearch
            return when (config.backend) {
                WebSearchBackend.BRAVE -> {
                    if (!WebSearchConfig.isActualKey(config.braveApiKey)) {
                        val secureKey = WebSearchConfig.getSecureBraveKey()
                        if (secureKey != null) config.copy(braveApiKey = secureKey) else config
                    } else {
                        config
                    }
                }

                WebSearchBackend.TAVILY -> {
                    if (!WebSearchConfig.isActualKey(config.tavilyApiKey)) {
                        val secureKey = WebSearchConfig.getSecureTavilyKey()
                        if (secureKey != null) config.copy(tavilyApiKey = secureKey) else config
                    } else {
                        config
                    }
                }

                WebSearchBackend.SERPLY -> {
                    if (!WebSearchConfig.isActualKey(config.serplyApiKey)) {
                        val secureKey = WebSearchConfig.getSecureSerplyKey()
                        if (secureKey != null) config.copy(serplyApiKey = secureKey) else config
                    } else {
                        config
                    }
                }

                WebSearchBackend.DUCKDUCKGO, WebSearchBackend.SEARXNG -> config
            }
        }

    /**
     * Raw voice configuration **without** keychain lookup.
     * [VoiceConfig.openAiApiKey] may be blank or `***keychain***`.
     */
    val rawVoice: VoiceConfig get() = delegate.voice

    /**
     * Voice configuration with the OpenAI API key resolved from secure storage.
     * Safe to pass directly to voice STT/TTS services.
     */
    val voice: VoiceConfig
        get() {
            val config = delegate.voice
            val isOpenAiKeyNeeded = config.sttProvider == VoiceProvider.OPENAI ||
                config.ttsProvider == VoiceProvider.OPENAI
            if (!isOpenAiKeyNeeded) return config

            val apiKey = if (!VoiceConfig.isActualKey(config.openAiApiKey)) {
                VoiceConfig.getSecureOpenAiKey().orEmpty()
            } else {
                config.openAiApiKey
            }
            return if (apiKey != config.openAiApiKey) config.copy(openAiApiKey = apiKey) else config
        }

    /**
     * BCP-47 language tag of the user's selected UI locale (e.g. "ja-JP", "zh-CN").
     * Null means no preference has been saved yet — callers should treat null as English.
     * Stored in [AppConfigData.currentLocale] under the `current_locale:` YAML key.
     */
    val currentLocale: String? get() = delegate.currentLocale

    /**
     * Configuration for the optional OS-level "chat response completed" notification feature.
     * See [NotificationsConfig] for field semantics.
     */
    val notifications: NotificationsConfig get() = delegate.notifications

    /**
     * Configuration for the inline chat-input autocomplete ("ghost text") feature.
     * See [SuggestionsConfig] for field semantics.
     */
    val suggestions: SuggestionsConfig get() = delegate.suggestions

    /**
     * Raw proxy configuration **without** keychain/secure-storage lookup.
     * All fields except password are accurate; password may be a placeholder (`***keychain***`).
     */
    val rawProxy: ProxyConfig get() = delegate.proxy

    /**
     * Proxy configuration with password loaded from secure storage.
     * If password is a placeholder (***keychain***), loads actual password from keychain/encrypted storage.
     * No-op (skips the keychain lookup) when the proxy is disabled ([ProxyType.NONE]), since the
     * password is irrelevant in that case.
     */
    val proxy: ProxyConfig
        get() {
            val config = delegate.proxy

            // Proxy disabled — no need to resolve a password that will never be used.
            if (config.type == ProxyType.NONE) {
                return config
            }

            val currentPassword = config.password

            // If password is a placeholder, load from secure storage
            if (!ProxyConfig.isActualPassword(currentPassword)) {
                val securePassword = ProxyConfig.getSecurePassword(config.type)
                if (securePassword != null) {
                    return config.copy(password = securePassword)
                }
            }

            return config
        }

    @Volatile private var secureSessionManager: SecureSessionManager = SecureSessionManager()

    /**
     * Replaces the [SecureSessionManager] used by [saveContext].
     * **For testing only** — call from [AppConfig.initForTest] to prevent keychain collisions.
     */
    @Synchronized
    fun setSecureSessionManagerForTest(manager: SecureSessionManager) {
        secureSessionManager = manager
    }

    /**
     * Clears the cached configuration, forcing it to be reloaded on next access.
     * Useful for testing to ensure clean state between tests.
     */
    @Synchronized
    fun reset() {
        cached = null
        secureSessionManager = SecureSessionManager()
    }

    /**
     * Initialises AppConfig for tests by writing the DEFAULT_YAML to
     * [configDir]/askimo.yml and resetting the cache so the next access
     * reads from that file with all default values populated.
     *
     * Called automatically by @AskimoTestHome — you do not need to call this manually.
     */
    @Synchronized
    fun initForTest(configDir: Path) {
        val configFile = configDir.resolve("askimo.yml")
        writeDefaultConfig(configFile)
        cached = null
    }

    private val mapper: ObjectMapper =
        ObjectMapper(YAMLFactory().disable(YAMLGenerator.Feature.USE_NATIVE_TYPE_ID))
            .registerModule(
                KotlinModule.Builder()
                    .withReflectionCacheSize(512)
                    .configure(KotlinFeature.NullIsSameAsDefault, true)
                    .configure(KotlinFeature.NullToEmptyCollection, true)
                    .configure(KotlinFeature.NullToEmptyMap, true)
                    .build(),
            )
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)

    /**
     * Registers an additional runtime subtype for polymorphic [ProviderSettings] (de)serialization.
     *
     * [ProviderSettings]'s static `@JsonSubTypes` list only covers settings classes defined in this
     * module. Downstream editions (e.g. askimo-app's Askimo Pro provider) define their own
     * [ProviderSettings] implementations that live outside shared-jvm and therefore can't be added
     * to that static list without introducing a reverse module dependency. Those editions should
     * call this once at startup — before any [AppConfig] load/save touches YAML — so their settings
     * type round-trips correctly instead of being silently dropped.
     */
    fun registerProviderSettingsSubtype(type: Class<out ProviderSettings>, typeName: String) {
        mapper.registerSubtypes(com.fasterxml.jackson.databind.jsontype.NamedType(type, typeName))
    }
    // NOTE: sparse (overrides-only) writing is implemented manually via sparseDiff() below rather
    // than Jackson's built-in JsonInclude.Include.NON_DEFAULT — that inclusion mode needs a plain
    // no-arg Java constructor to build its internal "default instance" for comparison, which
    // Kotlin data classes with all-default constructor params don't expose (Kotlin instead
    // generates a synthetic bitmask-based constructor only usable via jackson-module-kotlin's own
    // KotlinValueInstantiator) — so NON_DEFAULT silently degrades to a null-check and doesn't
    // actually diff values, which was verified to leave entire untouched sections in the output.

    // Default YAML written on first run if no config exists

    private fun loadOnce(): AppConfigData {
        val path = resolveOrCreateConfigPath()
        val result = if (path != null && path.isRegularFile()) {
            val raw = path.readText()
            try {
                val overrideTree = mapper.readTree(raw)
                val hasMigratedProviders = AppConfigTreeMigrations.migrateLegacyProviders(overrideTree)
                val hasMigratedLocalLlm = AppConfigTreeMigrations.migrateStaleLocalLlmProvenance(overrideTree)
                val hasMigratedVoice = AppConfigTreeMigrations.migrateVoiceAlwaysOnDefaults(overrideTree)

                // Merge the current build's compiled-in defaults (base layer, always fresh — see
                // class doc) with the user's on-disk overrides (override layer, wins per-field) —
                // this is what lets a newer Askimo version's updated defaults (e.g. a bumped
                // llama.cpp mirror URL) reach existing users automatically, without ever having
                // persisted those defaults into askimo.yml in the first place. See deepMerge.
                //
                // Deliberately done BEFORE the migration write-back below: treeToValue can throw
                // (e.g. a hand-edited invalid field value), and an invalid config must never be
                // partially rewritten on disk — only a config that loads successfully end-to-end
                // gets its migration applied and persisted.
                val baseTree = mapper.valueToTree<JsonNode>(AppConfigData())
                val mergedTree = AppConfigTreeMigrations.deepMerge(baseTree, overrideTree)
                val loaded = mapper.treeToValue(mergedTree, AppConfigData::class.java)
                val normalized = loaded.copy(
                    memory = AppConfigFieldUpdates.normalizeMemoryConfig(loaded.memory),
                    editor = AppConfigFieldUpdates.normalizeEditorConfig(loaded.editor),
                    gitStatus = AppConfigFieldUpdates.normalizeGitStatusConfig(loaded.gitStatus),
                    gitDiff = AppConfigFieldUpdates.normalizeGitDiffConfig(loaded.gitDiff),
                    workspaceSearch = AppConfigFieldUpdates.normalizeWorkspaceSearchConfig(loaded.workspaceSearch),
                    agentChanges = AppConfigFieldUpdates.normalizeAgentChangesConfig(loaded.agentChanges),
                )

                if (hasMigratedProviders || hasMigratedLocalLlm || hasMigratedVoice) {
                    log.info(
                        "Migrated askimo.yml (legacy provider instances: {}, stale local_llm provenance: {}, " +
                            "voice always-on defaults: {})",
                        hasMigratedProviders,
                        hasMigratedLocalLlm,
                        hasMigratedVoice,
                    )
                    writeSparseConfig(path, normalized)
                }
                normalized
            } catch (e: Exception) {
                log.error("Config parse failed at $path ", e)
                AppConfigData()
            }
        } else {
            AppConfigData()
        }
        writeEffectiveConfigSnapshot(result)
        return result
    }

    /**
     * Returns a copy of [data] with every [HasTransientCredential] provider instance's
     * credential blanked out via [HasTransientCredential.withoutTransientCredential].
     *
     * Applied unconditionally inside [writeSparseConfig] — the single choke point every
     * disk write passes through (`saveContext`, `updateField`, ...) — rather than at each
     * call site, so a transient credential (e.g. a session JWT) can never reach askimo.yml
     * no matter which code path triggers the write. [cached] itself is left untouched by
     * this function; it's still free to hold the live credential in memory for runtime use.
     */
    private fun stripTransientCredentials(data: AppConfigData): AppConfigData {
        val context = data.context
        val hasTransientCredential = context.providerInstances.any { it.settings is HasTransientCredential }
        if (!hasTransientCredential) return data

        val sanitizedInstances = context.providerInstances
            .map { instance ->
                val settings = instance.settings
                if (settings is HasTransientCredential) {
                    instance.copy(settings = settings.withoutTransientCredential())
                } else {
                    instance
                }
            }
            .toMutableList()

        return data.copy(context = context.copy(providerInstances = sanitizedInstances))
    }

    /**
     * Serializes [data] to askimo.yml, keeping only fields that differ from [AppConfigData]'s
     * current compiled defaults (via [sparseDiff]) — so saving one setting never bakes untouched
     * sections (e.g. `local_llm`'s download URLs/checksums) into the file, which would otherwise
     * permanently freeze out a later Askimo version's updated defaults for anything the user
     * never explicitly touched. This is the write-side half of the fix; [loadOnce]'s
     * compiled-defaults merge is the read-side half. Best-effort: failures are logged, never
     * thrown — the in-memory [cached] value stays authoritative for the rest of this process
     * either way, it just won't survive a restart if the write fails.
     *
     * [stripTransientCredentials] is applied here, not by each caller, so every disk write —
     * present and future — is guaranteed to never persist a transient (e.g. JWT) credential,
     * regardless of whether [data] (often [cached] itself) still carries the live value.
     */
    private fun writeSparseConfig(configPath: Path, data: AppConfigData) {
        try {
            val sanitizedData = stripTransientCredentials(data)
            val currentTree = mapper.valueToTree<JsonNode>(sanitizedData)
            val defaultTree = mapper.valueToTree<JsonNode>(AppConfigData())
            val sparseTree = AppConfigTreeMigrations.sparseDiff(currentTree, defaultTree) ?: mapper.createObjectNode()
            configPath.writeText(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(sparseTree))
        } catch (e: Exception) {
            log.error("Failed to persist config to $configPath", e)
        }
    }

    /**
     * Writes a snapshot of the fully-resolved effective configuration (compiled defaults merged
     * with askimo.yml overrides, i.e. what [loadOnce] just computed) to `askimo.effective.yml`,
     * for human/support inspection only.
     *
     * **Never read back by the app**, so a stale/hand-edited copy can't affect runtime behavior.
     * Best-effort: failures are logged, never thrown — must not block startup.
     *
     * Sanitizes via [stripTransientCredentials] on every call, so a transient credential already
     * present in [data] (e.g. from an older askimo.yml) is never copied into this file.
     */
    private fun writeEffectiveConfigSnapshot(data: AppConfigData) {
        try {
            val sanitizedData = stripTransientCredentials(data)
            val snapshotPath = AskimoHome.base().resolve("askimo.effective.yml")
            val header =
                "# Snapshot of the currently effective Askimo configuration (compiled defaults\n" +
                    "# merged with your askimo.yml overrides) — regenerated on every launch.\n" +
                    "# DO NOT EDIT: this file is NEVER read back by the app. To override a value,\n" +
                    "# edit askimo.yml instead.\n\n"
            val body = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(sanitizedData)
            snapshotPath.writeText(header + body)
        } catch (e: Exception) {
            log.debug("Failed to write effective config snapshot: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Resolution order:
     *  1) system property: askimo.config
     *  2) env var: ASKIMO_CONFIG
     *  3) ~/.askimo/askimo.yml (will be created if missing)
     *  4) ./askimo.yml (used only if already exists; we don’t auto-create in CWD)
     *
     * If an explicit path (1 or 2) is provided and missing, we create it.
     * Otherwise, if home path is missing, we create ~/.askimo/askimo.yml.
     */
    private fun resolveOrCreateConfigPath(): Path? {
        val homeBase = AskimoHome.base()
        val homePath = homeBase.resolve("askimo.yml")
        if (!homePath.exists()) writeDefaultConfig(homePath)
        if (homePath.isRegularFile()) return homePath
        val cwdPath = Paths.get("askimo.yml")
        if (cwdPath.isRegularFile()) return cwdPath
        return null
    }

    private fun writeDefaultConfig(target: Path) {
        try {
            target.parent?.createDirectories()
            val isPosixSupported =
                try {
                    FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
                } catch (_: Exception) {
                    false
                }

            if (isPosixSupported) {
                val attrs =
                    PosixFilePermissions.asFileAttribute(
                        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    )
                Files.createFile(target, attrs)
            } else {
                Files.createFile(target)
            }
            target.writeText(DEFAULT_CONFIG_YAML)
            log.info("📝 Created default config at $target")
        } catch (e: Exception) {
            log.error("Failed to create default config at $target ", e)
        }
    }

    /**
     * Persists the given [AppContextParams] into the in-memory cache and YAML file,
     * replacing the current `context:` section.
     * API keys are sanitised via [SecureSessionManager] before writing to disk; any
     * [HasTransientCredential] provider settings (e.g. a session JWT) are additionally
     * blanked out inside [writeSparseConfig] before every disk write, not just this one —
     * see its doc for why that's the single choke point for this sanitization.
     */
    fun saveContext(params: AppContextParams) {
        synchronized(this) {
            val sanitized = secureSessionManager.saveSecureSession(params)

            val current = cached ?: loadOnce()

            val updated = current.copy(context = sanitized)
            cached = updated

            val configPath = resolveOrCreateConfigPath()
            if (configPath != null && configPath.exists()) {
                writeSparseConfig(configPath, updated)
                log.info("Saved context to $configPath")
            }
        }
    }

    /**
     * Generic method to update any config field and persist to YAML file.
     *
     * [cached] is updated with the new value immediately (synchronous, in-memory). The YAML
     * write to disk is best-effort: failures (e.g. disk full, permissions, a locked file) are
     * caught and logged here rather than thrown, so callers never need to handle a persistence
     * exception. In that case the new value remains active for the rest of this process but
     * won't survive a restart — the previous value will be reloaded from disk instead.
     *
     * @param path Dot-separated path to the field (e.g., "developer.active", "chat.maxRecentMessages")
     * @param value The new value to set
     *
     * Example: AppConfig.updateField("developer.active", true)
     */
    fun updateField(path: String, value: Any) {
        synchronized(this) {
            // Handle top-level scalar fields that don't follow the section.field pattern
            if (path == "currentLocale") {
                val tag = (value as? String)?.takeIf { it.isNotBlank() }
                val current = cached ?: loadOnce()
                val updated = current.copy(currentLocale = tag)
                cached = updated
                val configPath = resolveOrCreateConfigPath()
                if (configPath != null && configPath.exists()) {
                    writeSparseConfig(configPath, updated)
                    log.debug("Updated currentLocale=${tag ?: "<unset>"} in $configPath")
                }
                return
            }

            val parts = path.split(".")

            if (parts.size !in 2..3) {
                log.error("Invalid config path: $path. Must be in format 'section.field' or 'models.provider.field'", null)
                return
            }

            val section = parts[0]
            val field = if (parts.size == 2) parts[1] else "${parts[1]}.${parts[2]}"

            // Update in-memory cache
            val current = cached ?: loadOnce()
            val updated = AppConfigFieldUpdates.applyFieldUpdate(current, section, field, value) ?: run {
                log.error("Unknown config section: $section", null)
                return
            }
            cached = updated

            val configPath = resolveOrCreateConfigPath()
            if (configPath != null && configPath.exists()) {
                writeSparseConfig(configPath, updated)
                log.debug("Updated {}={} in {}", path, value, configPath)
            }
        }
    }

    /**

     * Sets [ModelsConfig.requestTimeoutInSeconds] — the unified request timeout control
     * surfaced in Settings > Advanced, applied to both the utility model (title generation,
     * RAG query compression, summarization) and the default/primary model.
     *
     * [seconds] is clamped to a minimum of [MIN_MODEL_TIMEOUT_SECONDS] to prevent
     * misconfiguration that would make every AI request fail immediately.
     */
    fun setGlobalModelTimeoutSeconds(seconds: Long) {
        val clamped = seconds.coerceAtLeast(MIN_MODEL_TIMEOUT_SECONDS)
        updateField("models.requestTimeoutInSeconds", clamped)
    }
}
