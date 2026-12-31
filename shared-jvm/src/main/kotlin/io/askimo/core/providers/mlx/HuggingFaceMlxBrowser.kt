/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import io.askimo.core.logging.logger
import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.util.httpGet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Finds MLX chat models on Hugging Face: repos of the `mlx-community` organization, which
 * publishes MLX conversions of popular models. The MLX counterpart of
 * [io.askimo.core.providers.llama.HuggingFaceGgufBrowser]; a result is a whole repo, downloaded by
 * [MlxModelDownloader].
 */
object HuggingFaceMlxBrowser {

    private val log = logger<HuggingFaceMlxBrowser>()
    private val json = Json { ignoreUnknownKeys = true }

    private const val AUTHOR = "mlx-community"

    /** `pipeline_tag` values of chat models, as in `HuggingFaceGgufBrowser`. */
    private val CHAT_PIPELINE_TAGS = setOf("text-generation", "text2text-generation", "conversational")

    class SearchException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /**
     * Up to [limit] `mlx-community` repos matching [query], most downloaded first; a blank query
     * gives the most downloaded ones. With [restrictToChatModels], repos not tagged as chat models
     * are left out.
     *
     * @throws SearchException on network failure or an unparsable response.
     */
    suspend fun search(query: String, limit: Int = 20, restrictToChatModels: Boolean = true): List<LlamaModelEntry> = withContext(Dispatchers.IO) {
        val url = "https://huggingface.co/api/models?author=$AUTHOR" +
            "&search=${URLEncoder.encode(query, StandardCharsets.UTF_8)}&sort=downloads&direction=-1&limit=$limit"
        val (status, body) = try {
            httpGet(url, connectTimeoutMs = 8_000, readTimeoutMs = 15_000)
        } catch (e: Exception) {
            throw SearchException("Could not reach Hugging Face: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (status !in 200..299) throw SearchException("Hugging Face search failed (HTTP $status).")
        val entries = try {
            parseEntries(body)
        } catch (e: Exception) {
            throw SearchException("Unexpected response from Hugging Face.", e)
        }
        entries.filter { !restrictToChatModels || it.pipelineTag in CHAT_PIPELINE_TAGS }
            .also { log.info("Hugging Face MLX search for \"{}\" returned {} repo(s)", query, it.size) }
    }

    /** Turns a Hugging Face models API response into one MLX entry per repo. */
    internal fun parseEntries(body: String): List<LlamaModelEntry> = json.parseToJsonElement(body).jsonArray.mapNotNull { parseEntry(it.jsonObject) }

    private fun parseEntry(repo: JsonObject): LlamaModelEntry? {
        fun field(name: String) = repo[name]?.run { jsonPrimitive.contentOrNull }
        val repoId = field("id")?.takeIf { it.startsWith("$AUTHOR/") } ?: return null
        val name = repoId.substringAfter('/')
        return LlamaModelEntry(
            fileName = name,
            labelKey = "",
            label = repoId,
            approxSizeBytes = 0L, // unknown until MlxModelDownloader lists the repo's files
            downloadUrl = "https://huggingface.co/$repoId",
            sourceRepoId = repoId,
            downloads = field("downloads")?.toLongOrNull(),
            likes = field("likes")?.toLongOrNull(),
            lastModified = field("lastModified"),
            createdAt = field("createdAt"),
            pipelineTag = field("pipeline_tag"),
            isMlx = true,
        )
    }
}
