/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice.impl.whispercpp

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.voice.impl.whispercpp.WhisperModelDownloadManager.DownloadState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.RandomAccessFile
import java.nio.file.Files

private const val MB = 1024L * 1024L

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class WhisperModelDownloadViewsTest {

    // ── whisperDownloadProgressOf ────────────────────────────────────────────

    @Test
    fun `progress is the share of the total that is downloaded`() {
        val progress = whisperDownloadProgressOf(WhisperModelCatalog.BALANCED, downloadedBytes = 10 * MB, totalBytes = 40 * MB)

        assertEquals(0.25f, progress.fraction)
        assertEquals(25, progress.percent)
        assertEquals(10L, progress.downloadedMb)
        assertEquals(40L, progress.totalMb)
    }

    @Test
    fun `an unknown total leaves the bar empty and uses the tier size`() {
        val unknown = whisperDownloadProgressOf(WhisperModelCatalog.FAST, downloadedBytes = 10 * MB, totalBytes = -1L)

        assertEquals(0f, unknown.fraction)
        assertEquals(0, unknown.percent)
        assertEquals(10L, unknown.downloadedMb)
        assertEquals(142L, unknown.totalMb)
    }

    @Test
    fun `a zero total counts as unknown`() {
        val progress = whisperDownloadProgressOf(WhisperModelCatalog.BEST, downloadedBytes = 0L, totalBytes = 0L)

        assertEquals(0f, progress.fraction)
        assertEquals(3095L, progress.totalMb)
    }

    @Test
    fun `sizes are whole megabytes rounded down and the percent is truncated`() {
        val progress = whisperDownloadProgressOf(WhisperModelCatalog.FAST, downloadedBytes = 3 * MB - 1, totalBytes = 3 * MB)

        assertEquals(2L, progress.downloadedMb)
        assertEquals(3L, progress.totalMb)
        assertEquals(99, progress.percent)
    }

    @Test
    fun `a finished download is one hundred percent`() {
        val progress = whisperDownloadProgressOf(WhisperModelCatalog.FAST, downloadedBytes = 5 * MB, totalBytes = 5 * MB)

        assertEquals(1f, progress.fraction)
        assertEquals(100, progress.percent)
    }

    // ── initialWhisperTier ───────────────────────────────────────────────────

    @Test
    fun `the tier being downloaded wins over the saved path`() {
        val saved = WhisperModelDownloader.modelPath(WhisperModelCatalog.BEST).toString()

        assertEquals(
            WhisperModelCatalog.FAST,
            initialWhisperTier(DownloadState(WhisperModelCatalog.FAST), saved),
        )
    }

    @Test
    fun `a failed download does not decide the tier`() {
        val failed = DownloadState(WhisperModelCatalog.FAST, error = "boom")
        val saved = WhisperModelDownloader.modelPath(WhisperModelCatalog.BEST).toString()

        assertEquals(WhisperModelCatalog.BEST, initialWhisperTier(failed, saved))
        assertEquals(WhisperModelCatalog.BALANCED, initialWhisperTier(failed, ""))
    }

    @Test
    fun `the saved path picks its tier and anything else falls back to Balanced`() {
        WhisperModelCatalog.entries.forEach { tier ->
            assertEquals(tier, initialWhisperTier(null, WhisperModelDownloader.modelPath(tier).toString()))
        }
        assertEquals(WhisperModelCatalog.BALANCED, initialWhisperTier(null, ""))
        assertEquals(WhisperModelCatalog.BALANCED, initialWhisperTier(null, "/custom/model.bin"))
    }

    // ── isWhisperModelDownloaded ─────────────────────────────────────────────

    @Test
    fun `a tier counts as downloaded when its file is plausible and is the saved path`() {
        val tier = WhisperModelCatalog.FAST
        val path = place(tier, tier.approxSizeBytes)

        assertTrue(isWhisperModelDownloaded(tier, path))
    }

    @Test
    fun `an empty or different saved path is not downloaded`() {
        val tier = WhisperModelCatalog.FAST
        place(tier, tier.approxSizeBytes)

        assertFalse(isWhisperModelDownloaded(tier, ""))
        assertFalse(isWhisperModelDownloaded(tier, "  "))
        assertFalse(isWhisperModelDownloaded(tier, "/custom/model.bin"))
        assertFalse(isWhisperModelDownloaded(WhisperModelCatalog.BALANCED, WhisperModelDownloader.modelPath(tier).toString()))
    }

    @Test
    fun `a missing or implausibly small file is not downloaded`() {
        val tier = WhisperModelCatalog.FAST
        val path = WhisperModelDownloader.modelPath(tier).toString()
        assertFalse(isWhisperModelDownloaded(tier, path), "file missing")

        place(tier, 1_000L)
        assertFalse(isWhisperModelDownloaded(tier, path), "file far too small")
    }

    // ── whisperTierPicker ────────────────────────────────────────────────────

    @Test
    fun `tapping a tier selects it when enabled`() = runComposeUiTest {
        val chosen = mutableListOf<WhisperModelCatalog>()
        showPicker(enabled = true) { chosen += it }

        onNodeWithText(string(WhisperModelCatalog.BEST.labelKey)).performClick()
        onNodeWithText(string(WhisperModelCatalog.FAST.labelKey)).performClick()

        assertEquals(listOf(WhisperModelCatalog.BEST, WhisperModelCatalog.FAST), chosen)
    }

    @Test
    fun `tapping a tier does nothing when disabled`() = runComposeUiTest {
        val chosen = mutableListOf<WhisperModelCatalog>()
        showPicker(enabled = false) { chosen += it }

        onNodeWithText(string(WhisperModelCatalog.BEST.labelKey)).performClick()

        assertTrue(chosen.isEmpty())
    }

    @Test
    fun `the picker shows every tier label with its size in megabytes`() = runComposeUiTest {
        showPicker(enabled = true) {}

        WhisperModelCatalog.entries.forEach { tier ->
            onNodeWithText(string(tier.labelKey)).assertExists()
            onNodeWithText("${tier.approxSizeBytes / MB} MB").assertExists()
        }
    }

    // ── whisperDownloadingRow ────────────────────────────────────────────────

    @Test
    fun `the downloading row shows the figures and cancels on click`() = runComposeUiTest {
        var cancels = 0
        val progress = WhisperDownloadProgress(fraction = 0.5f, percent = 50, downloadedMb = 71, totalMb = 142)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                whisperDownloadingRow(progress = progress, onCancel = { cancels++ })
            }
        }

        onNodeWithText(string("settings.voice.whisper_model.downloading", 50, 71L, 142L)).assertExists()
        onNodeWithText(string("action.cancel")).performClick()

        assertEquals(1, cancels)
    }

    // ── whisperDownloadedRow ─────────────────────────────────────────────────

    @Test
    fun `the downloaded row confirms the download and deletes on click`() = runComposeUiTest {
        var deletes = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                whisperDownloadedRow(onDelete = { deletes++ })
            }
        }

        onNodeWithText(string("settings.voice.whisper_model.downloaded")).assertExists()
        onNodeWithText(string("settings.voice.whisper_model.delete")).performClick()

        assertEquals(1, deletes)
    }

    // ── whisperNotDownloadedColumn ───────────────────────────────────────────

    @Test
    fun `the not downloaded column offers Download and shows no error by default`() = runComposeUiTest {
        var downloads = 0
        showNotDownloaded(error = null) { downloads++ }

        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()
        assertEquals(0, onAllNodesWithText(string("settings.voice.whisper_model.download_failed", ""), substring = true).fetchSemanticsNodes().size)

        onNodeWithText(string("settings.voice.whisper_model.download")).performClick()

        assertEquals(1, downloads)
    }

    @Test
    fun `the not downloaded column shows the last error under the button`() = runComposeUiTest {
        showNotDownloaded(error = "HTTP 503") {}

        onNodeWithText(string("settings.voice.whisper_model.download_failed", "HTTP 503")).assertExists()
        onNodeWithText(string("settings.voice.whisper_model.download")).assertExists()
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun ComposeUiTest.showPicker(enabled: Boolean, onSelect: (WhisperModelCatalog) -> Unit) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                whisperTierPicker(selectedTier = WhisperModelCatalog.BALANCED, enabled = enabled, onSelect = onSelect)
            }
        }
    }

    private fun ComposeUiTest.showNotDownloaded(error: String?, onDownload: () -> Unit) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                whisperNotDownloadedColumn(error = error, onDownload = onDownload)
            }
        }
    }

    /** Creates a sparse model file of [bytes] for [tier] and returns its path. */
    private fun place(tier: WhisperModelCatalog, bytes: Long): String {
        val path = WhisperModelDownloader.modelPath(tier)
        Files.createDirectories(path.parent)
        RandomAccessFile(path.toFile(), "rw").use { it.setLength(bytes) }
        return path.toString()
    }

    private fun string(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)
}
