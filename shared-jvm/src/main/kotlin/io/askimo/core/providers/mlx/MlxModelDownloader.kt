/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import io.askimo.core.logging.logger
import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.StreamingDownloader
import io.askimo.core.util.encodeUrlPathSegments
import io.askimo.core.util.httpGet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import kotlin.io.path.isDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Downloads an MLX model — every file of its Hugging Face repo — into a directory named
 * [LlamaModelEntry.fileName] under [AskimoHome.mlxModelsDir], the layout `mlx_lm.server --model`
 * loads. Files go into a `<name>.part` directory first, which is renamed once all of them are
 * there, so a directory without that suffix is always complete. Large (LFS) files are checked
 * against the SHA-256 Hugging Face lists for them.
 *
 * Like `.gguf` models, each download keeps its display metadata in a `<name>.json` file next to
 * its directory.
 */
object MlxModelDownloader {

    private val log = logger<MlxModelDownloader>()
    private val json = Json { ignoreUnknownKeys = true }

    /** File every MLX model directory has; its presence marks the directory as a model. */
    private const val CONFIG_FILE = "config.json"
    private const val PART_SUFFIX = ".part"
    private const val MB = 1024L * 1024

    /** Repo files `mlx_lm` never reads. */
    private val SKIPPED_FILES = setOf(".gitattributes")

    class DownloadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** One file of a Hugging Face repo, as listed by its `tree` API. */
    internal data class RepoFile(val path: String, val size: Long, val sha256: String?)

    /**
     * [name]'s directory under [AskimoHome.mlxModelsDir], or `null` if [name] isn't a plain
     * directory name. [name] can come straight from an unauthenticated proxy request, so it must
     * never resolve outside the models directory.
     */
    fun modelDir(name: String): Path? {
        val base = AskimoHome.mlxModelsDir().toAbsolutePath().normalize()
        val dir = base.resolve(name).normalize()
        // Equal to its own file name: also turns away names like `../mlx/<name>`, which would
        // reach the same directory under another name, which mlx_lm.server would load again.
        if (dir.parent != base || dir.fileName.toString() != name || name.endsWith(PART_SUFFIX) || name.endsWith(".json")) return null
        return dir
    }

    /** Whether [name] is a complete model directory. */
    fun isDownloaded(name: String): Boolean = modelDir(name)?.let { Files.isRegularFile(it.resolve(CONFIG_FILE)) } == true

    fun isDownloaded(entry: LlamaModelEntry): Boolean = isDownloaded(entry.fileName)

    /** Names of every complete model directory, sorted. */
    fun listDownloadedNames(): List<String> {
        val dir = AskimoHome.mlxModelsDir()
        if (!dir.isDirectory()) return emptyList()
        return Files.list(dir).use { paths ->
            paths.map { it.fileName.toString() }.filter { isDownloaded(it) }.sorted().toList()
        }
    }

    /** Every downloaded model, with the metadata saved at download time when there is some. */
    fun listDownloadedEntries(): List<LlamaModelEntry> = listDownloadedNames().map { name ->
        val metadata = runCatching { json.decodeFromString<LlamaModelEntry>(metadataPath(name).readText()) }.getOrNull()
        (metadata ?: LlamaModelEntry(fileName = name, labelKey = "", approxSizeBytes = directorySize(name), downloadUrl = ""))
            .copy(fileName = name, isMlx = true)
    }

    /**
     * Downloads [entry]'s repo ([LlamaModelEntry.sourceRepoId]) unless it's already here, reporting
     * `(bytesDownloaded, totalBytes)` across all its files.
     *
     * @throws DownloadException on network failure, a non-2xx response, too little disk space or
     *   a checksum mismatch.
     */
    suspend fun download(
        entry: LlamaModelEntry,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Path = withContext(Dispatchers.IO) {
        val finalDir = modelDir(entry.fileName) ?: throw DownloadException("Refusing unsafe model name: ${entry.fileName}")
        if (!isDownloaded(entry)) downloadRepo(entry, finalDir, onProgress)
        finalDir
    }

    /** Does the work of [download]; must run on [Dispatchers.IO]. */
    private suspend fun downloadRepo(entry: LlamaModelEntry, finalDir: Path, onProgress: (Long, Long) -> Unit) {
        val repoId = entry.sourceRepoId ?: throw DownloadException("No Hugging Face repo for ${entry.fileName}.")

        val files = fetchRepoFiles(repoId).filter { it.path !in SKIPPED_FILES }
        if (files.none { it.path == CONFIG_FILE }) throw DownloadException("$repoId has no $CONFIG_FILE — it isn't an MLX model.")
        val totalBytes = files.sumOf { it.size }
        val freeBytes = runCatching { AskimoHome.base().toFile().usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (freeBytes < totalBytes) {
            throw DownloadException("Not enough free disk space to download $repoId (${totalBytes / MB} MB needed, ${freeBytes / MB} MB free).")
        }

        val partDir = finalDir.resolveSibling(entry.fileName + PART_SUFFIX)
        partDir.toFile().deleteRecursively()
        log.info("Downloading MLX model {} ({} files, {} bytes)", repoId, files.size, totalBytes)
        var doneBytes = 0L
        var isComplete = false
        try {
            for (file in files) {
                val target = safeChild(partDir, file.path) ?: throw DownloadException("Refusing unsafe file path in $repoId: ${file.path}")
                Files.createDirectories(target.parent)
                val bytes = StreamingDownloader.download(
                    url = "https://huggingface.co/$repoId/resolve/main/${encodeUrlPathSegments(file.path)}",
                    destPath = target,
                    connectTimeoutMs = Duration.ofSeconds(30).toMillis(),
                    readTimeoutMs = Duration.ofHours(4).toMillis(),
                    connectErrorMessage = { msg -> "Failed to connect to Hugging Face to download $repoId: $msg" },
                    httpErrorMessage = { status -> "Downloading ${file.path} from $repoId failed (HTTP $status)." },
                    onProgress = { done, _ -> onProgress(doneBytes + done, totalBytes) },
                )
                if (file.sha256 != null && sha256Hex(target) != file.sha256) {
                    throw DownloadException("${file.path} from $repoId doesn't match its checksum. Please try downloading again.")
                }
                doneBytes += bytes
            }
            try {
                Files.move(partDir, finalDir, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(partDir, finalDir)
            }
            isComplete = true
        } catch (e: StreamingDownloader.DownloadException) {
            throw DownloadException(e.message ?: "Download of $repoId failed.", e)
        } finally {
            // Cancellation included: never leave a half-downloaded directory behind.
            if (!isComplete) partDir.toFile().deleteRecursively()
        }

        runCatching { metadataPath(entry.fileName).writeText(json.encodeToString(LlamaModelEntry.serializer(), entry.copy(approxSizeBytes = totalBytes, isMlx = true))) }
            .onFailure { log.warn("Failed to save metadata for {}: {}", entry.fileName, it.message) }
        log.info("Downloaded MLX model {} to {}", repoId, finalDir)
    }

    /** Deletes [entry]'s directory and metadata. */
    fun delete(entry: LlamaModelEntry) {
        val dir = modelDir(entry.fileName) ?: return
        if (!dir.toFile().deleteRecursively()) error("Could not delete ${entry.fileName}.")
        Files.deleteIfExists(metadataPath(entry.fileName))
    }

    private fun fetchRepoFiles(repoId: String): List<RepoFile> {
        val (status, body) = try {
            httpGet("https://huggingface.co/api/models/$repoId/tree/main?recursive=true", connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
        } catch (e: Exception) {
            throw DownloadException("Could not reach Hugging Face: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (status !in 200..299) throw DownloadException("Listing the files of $repoId failed (HTTP $status).")
        return try {
            parseRepoFiles(body)
        } catch (e: Exception) {
            throw DownloadException("Unexpected response from Hugging Face for $repoId.", e)
        }
    }

    /** Parses a Hugging Face `tree` API response into its files (directories are left out). */
    internal fun parseRepoFiles(body: String): List<RepoFile> = json.parseToJsonElement(body).jsonArray.mapNotNull { parseRepoFile(it.jsonObject) }

    private fun parseRepoFile(item: JsonObject): RepoFile? {
        if (item["type"]?.run { jsonPrimitive.contentOrNull } != "file") return null
        val path = item["path"]?.run { jsonPrimitive.contentOrNull } ?: return null
        return RepoFile(
            path = path,
            size = item["size"]?.run { jsonPrimitive.longOrNull } ?: 0L,
            sha256 = item["lfs"]?.run { jsonObject["oid"]?.run { jsonPrimitive.contentOrNull } },
        )
    }

    /** [relativePath] under [dir], or `null` if it would leave [dir]. Repo paths come from the network. */
    internal fun safeChild(dir: Path, relativePath: String): Path? {
        val base = dir.toAbsolutePath().normalize()
        val child = base.resolve(relativePath).normalize()
        return child.takeIf { it != base && it.startsWith(base) && !Path.of(relativePath).isAbsolute }
    }

    private fun metadataPath(name: String): Path = AskimoHome.mlxModelsDir().resolve("$name.json")

    private fun directorySize(name: String): Long = runCatching {
        Files.walk(checkNotNull(modelDir(name))).use { paths -> paths.filter { Files.isRegularFile(it) }.mapToLong { Files.size(it) }.sum() }
    }.getOrDefault(0L)

    private fun sha256Hex(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }
}
