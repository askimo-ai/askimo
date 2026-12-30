/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.llama

import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.StreamingDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Downloads a [LlamaModelEntry]'s `.gguf` file to [io.askimo.core.util.AskimoHome.llamaModelsDir],
 * streaming directly to disk with progress callbacks for the Settings UI.
 */
object LlamaModelDownloader {

    private val log = logger<LlamaModelDownloader>()
    private val metadataJson = Json { ignoreUnknownKeys = true }

    class DownloadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /**
     * Resolves [entry]'s `.gguf` file under [AskimoHome.llamaModelsDir] — the single chokepoint
     * every other function here goes through. [LlamaModelEntry.fileName] is partly sourced from
     * Hugging Face metadata, which only sanitizes `/` (not `\`, which Windows treats as a
     * separator) — normalize and require the result stay a direct child of the models dir.
     */
    fun modelPath(entry: LlamaModelEntry): Path {
        val base = AskimoHome.llamaModelsDir().toAbsolutePath().normalize()
        val resolved = base.resolve(entry.fileName).normalize()
        require(resolved.parent == base) { "Refusing to resolve unsafe model file name: ${entry.fileName}" }
        return resolved
    }

    fun isDownloaded(entry: LlamaModelEntry): Boolean = modelPath(entry).let { Files.exists(it) && Files.size(it) > 0 }

    /**
     * Path to [fileName]'s metadata sidecar — colocated in [AskimoHome.llamaModelsDir] next to the
     * `.gguf` itself (`<fileName>.json`), rather than a separate central manifest, so the metadata
     * naturally travels/disappears with the model file. Users essentially never move an individual
     * model file out of this folder by hand; if they do, losing just the display metadata for that
     * one file is an acceptable, self-correcting degradation — it falls back to a plain
     * filename-only entry (see [listDownloadedEntries]), same as any `.gguf` Askimo didn't
     * download itself.
     */
    private fun metadataPath(fileName: String): Path = AskimoHome.llamaModelsDir().resolve("$fileName.json")

    /** Persists [entry]'s display metadata next to its `.gguf` file — see [metadataPath]'s doc. */
    private fun saveMetadata(entry: LlamaModelEntry) {
        runCatching {
            Files.createDirectories(AskimoHome.llamaModelsDir())
            metadataPath(entry.fileName).writeText(metadataJson.encodeToString(entry))
        }.onFailure { e -> log.warn("Failed to save metadata for {}: {}", entry.fileName, e.message) }
    }

    /** Loads [fileName]'s metadata sidecar if present/parsable, else `null` — see [metadataPath]'s doc. */
    private fun loadMetadata(fileName: String): LlamaModelEntry? = runCatching {
        val path = metadataPath(fileName)
        if (Files.exists(path)) metadataJson.decodeFromString<LlamaModelEntry>(path.readText()) else null
    }.getOrNull()

    private fun deleteMetadata(fileName: String) {
        val _ = runCatching { Files.deleteIfExists(metadataPath(fileName)) }
    }

    /**
     * Scans [AskimoHome.llamaModelsDir] for every downloaded `.gguf` file and reconstructs a full
     * [LlamaModelEntry] for each one — disk is the source of truth for *whether* a model is
     * downloaded (same principle as `LlamaServerProcessManager.writeModelsList`), while each
     * file's `<fileName>.json` sidecar (see [metadataPath]) is the source of truth for *what it
     * looks like* (label, Hugging Face repo link, popularity stats). This is what lets Settings >
     * Local LLM always show every downloaded model with its full display info, regardless of
     * whether it's still present in the current Hugging Face search/popular result set.
     *
     * Falls back to a bare-filename entry (actual on-disk size, no repo link/stats) when no
     * sidecar exists — e.g. a `.gguf` placed into the folder manually, or downloaded before this
     * sidecar mechanism existed.
     */
    fun listDownloadedEntries(): List<LlamaModelEntry> {
        val dir = AskimoHome.llamaModelsDir()
        if (!Files.isDirectory(dir)) return emptyList()
        return Files.list(dir).use { paths ->
            paths
                .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".gguf", ignoreCase = true) }
                .map { path ->
                    val fileName = path.fileName.toString()
                    (
                        loadMetadata(fileName) ?: LlamaModelEntry(
                            fileName = fileName,
                            labelKey = "",
                            approxSizeBytes = runCatching { Files.size(path) }.getOrDefault(0L),
                            downloadUrl = "",
                        )
                        ).copy(fileName = fileName)
                }
                .sorted(compareBy { it.fileName })
                .toList()
        }
    }

    /** Lists the catalog entries whose `.gguf` file is already present on disk. */
    fun listDownloaded(): List<LlamaModelEntry> = LlamaModelCatalog.allEntries.filter { isDownloaded(it) }

    /**
     * Sanity-checks [entry]'s downloaded file size against [LlamaModelEntry.approxSizeBytes] to
     * catch truncated/corrupted downloads before handing the file to `llama-server`, which
     * otherwise fails with an opaque "exited before becoming healthy" error instead of a clear one.
     *
     * Intentionally loose (50%–300% of the approximate size) since Hugging Face doesn't publish
     * per-file checksums — this is a corruption safety net, not a precise integrity check.
     * Entries with unknown size skip the ratio check but still catch the zero-byte case.
     *
     * @return a user-facing error message if the file looks corrupted, else `null`.
     */
    fun validationError(entry: LlamaModelEntry): String? {
        val path = modelPath(entry)
        if (!Files.exists(path)) return null
        val actualBytes = Files.size(path)
        if (actualBytes == 0L) {
            return "Model file \"${entry.fileName}\" is empty (0 bytes) — likely an interrupted download. " +
                "Delete and re-download it from Settings > Local LLM."
        }
        val expectedBytes = entry.approxSizeBytes
        if (expectedBytes <= 0L) return null
        val ratio = actualBytes.toDouble() / expectedBytes.toDouble()
        if (ratio !in 0.5..3.0) {
            val actualMb = actualBytes / (1024 * 1024)
            val expectedMb = expectedBytes / (1024 * 1024)
            return "Model file \"${entry.fileName}\" looks corrupted or incomplete " +
                "($actualMb MB on disk, expected ~$expectedMb MB). Delete and re-download it from Settings > Local LLM."
        }
        return null
    }

    /**
     * Safety margin added on top of [LlamaModelEntry.approxSizeBytes] when checking free disk
     * space before a download — covers the `.part` file briefly coexisting with (or Hugging
     * Face's actual size slightly exceeding) the catalog's approximate size.
     */
    private const val DISK_SPACE_SAFETY_MARGIN_BYTES = 512L * 1024 * 1024

    /**
     * Checks free disk space at [AskimoHome.base] against *this specific* [entry]'s size —
     * a genuine hard failure mode (an out-of-space download corrupts/truncates), unlike RAM
     * (see [LlamaCapabilityChecker]/[ModelRamFit]), which only affects how well a model *runs*
     * and is advisory-only. Mirrors how Ollama/LM Studio both check disk space per-download
     * rather than gating the whole engine on a flat "enough disk free" requirement regardless of
     * which model is actually being downloaded.
     *
     * Entries with unknown size ([LlamaModelEntry.approxSizeBytes] `<= 0`) skip the check — there's
     * nothing to compare against.
     *
     * @return a user-facing error message if there isn't enough free disk space, else `null`.
     */
    fun insufficientDiskSpaceError(entry: LlamaModelEntry): String? {
        if (entry.approxSizeBytes <= 0L) return null
        val freeBytes = runCatching { AskimoHome.base().toFile().usableSpace }.getOrDefault(Long.MAX_VALUE)
        val neededBytes = entry.approxSizeBytes + DISK_SPACE_SAFETY_MARGIN_BYTES
        if (freeBytes >= neededBytes) return null

        fun gb(bytes: Long) = "%.1f".format(LocalizationManager.getCurrentLocale(), bytes / (1024.0 * 1024.0 * 1024.0))
        return "Not enough free disk space to download \"${entry.fileName}\" " +
            "(${gb(freeBytes)} GB free, ~${gb(neededBytes)} GB needed). Free up space and try again."
    }

    /**
     * Downloads [entry] if not already present, reporting progress via [onProgress] as
     * `(bytesDownloaded, totalBytes)`. Downloads to a sibling `.part` file first, then atomically
     * moves it into place on success, after which [validationError] is re-checked against the
     * final file — a corrupted/wrong-sized file is deleted rather than left looking downloaded.
     *
     * @throws DownloadException on network failure, non-2xx response, insufficient free disk
     *   space (see [insufficientDiskSpaceError]), or failed [validationError] check.
     */
    suspend fun download(
        entry: LlamaModelEntry,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Path = withContext(Dispatchers.IO) { downloadIfMissing(entry, onProgress) }

    /** Does the work of [download]; must run on [Dispatchers.IO]. */
    private suspend fun downloadIfMissing(
        entry: LlamaModelEntry,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): Path {
        val finalPath = modelPath(entry)
        if (Files.exists(finalPath) && Files.size(finalPath) > 0) {
            return finalPath
        }

        insufficientDiskSpaceError(entry)?.let { error -> throw DownloadException(error) }

        Files.createDirectories(AskimoHome.llamaModelsDir())
        val partPath = finalPath.resolveSibling("${entry.fileName}.part")

        log.info("Downloading llama model {} from {}", entry.fileName, entry.downloadUrl)
        val downloadedBytes = try {
            StreamingDownloader.download(
                url = entry.downloadUrl,
                destPath = partPath,
                connectTimeoutMs = Duration.ofSeconds(30).toMillis(),
                readTimeoutMs = Duration.ofHours(4).toMillis(),
                connectErrorMessage = { msg -> "Failed to connect to Hugging Face to download ${entry.fileName}: $msg" },
                httpErrorMessage = { status ->
                    "Downloading ${entry.fileName} failed (HTTP $status). The Hugging Face repo " +
                        "file layout may have changed — see LlamaModelCatalog."
                },
                incompleteMessage = { downloaded, total ->
                    "Download of ${entry.fileName} appears incomplete ($downloaded of $total bytes received). " +
                        "Please try downloading again."
                },
                onProgress = onProgress,
            )
        } catch (e: StreamingDownloader.DownloadException) {
            throw DownloadException(e.message ?: "Download of ${entry.fileName} failed or was cancelled.", e)
        }

        // ATOMIC_MOVE is optional per the NIO.2 spec — some filesystems don't support it and
        // throw AtomicMoveNotSupportedException, which would otherwise turn an already-successful
        // multi-GB download into a failure right at the last step.
        try {
            Files.move(partPath, finalPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(partPath, finalPath, StandardCopyOption.REPLACE_EXISTING)
        }

        // A non-2xx response is already rejected by StreamingDownloader, but a *successful* HTTP
        // 200 whose body is actually an HTML/JSON error page (or otherwise wrong-sized — e.g. a
        // rate-limit or LFS-pointer response from Hugging Face) would otherwise pass straight
        // through as a "downloaded" model, only to fail opaquely the first time llama-server
        // tries to load it. Re-run the same sanity check isDownloaded()/the UI rely on against
        // the now-final file, and fail closed — deleting the bad file — rather than surfacing it
        // as a successful download.
        validationError(entry)?.let { error ->
            Files.deleteIfExists(finalPath)
            throw DownloadException(error)
        }

        saveMetadata(entry)
        log.info("Downloaded llama model {} ({} bytes) to {}", entry.fileName, downloadedBytes, finalPath)
        return finalPath
    }

    /** Deletes a previously downloaded model file (and its metadata sidecar) to free disk space. */
    fun delete(entry: LlamaModelEntry) {
        Files.deleteIfExists(modelPath(entry))
        deleteMetadata(entry.fileName)
    }
}
