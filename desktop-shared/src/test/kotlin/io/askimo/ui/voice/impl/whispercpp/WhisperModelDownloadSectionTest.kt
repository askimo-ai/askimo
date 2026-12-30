/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice.impl.whispercpp

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.askimo.core.config.AppConfig
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val MIB = 1024L * 1024L
private const val WAIT_MILLIS = 20_000L

/**
 * Drives [whisperModelDownloadSection] through the real [WhisperModelDownloadManager] and
 * [WhisperModelDownloader], pointing the download at a local HTTP server and the models directory
 * at the per-test Askimo home.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class WhisperModelDownloadSectionTest {

    private lateinit var server: HttpServer
    private val requested = CopyOnWriteArrayList<String>()
    private val hold = CountDownLatch(1)

    @Volatile
    private var handler: (HttpExchange) -> Unit = { it.respondEmpty(404) }

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            requested += exchange.requestURI.path
            handler(exchange)
        }
        server.executor = Executors.newCachedThreadPool()
        server.start()
        AppConfig.updateField("voice.whisperModelBaseUrl", "http://127.0.0.1:${server.address.port}")
        AppConfig.updateField("voice.localWhisperModelPath", "")
        settle()
    }

    @AfterEach
    fun stopServer() {
        hold.countDown()
        settle()
        server.stop(0)
    }

    // ── layout ───────────────────────────────────────────────────────────────

    @Test
    fun `shows the title and the three tiers with their sizes`() = runComposeUiTest {
        showSection()

        onNodeWithText(string("settings.voice.whisper_model.title")).assertExists()
        WhisperModelCatalog.entries.forEach { tier ->
            onNodeWithText(string(tier.labelKey)).assertExists()
        }
        onNodeWithText("142 MB").assertExists()
        onNodeWithText("466 MB").assertExists()
        onNodeWithText("3095 MB").assertExists()
    }

    @Test
    fun `with nothing downloaded it says so and offers only Download`() = runComposeUiTest {
        showSection()

        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()
        onNodeWithText(string("settings.voice.whisper_model.download")).assertExists()
        assertAbsent(string("settings.voice.whisper_model.downloaded"))
        assertAbsent(string("settings.voice.whisper_model.delete"))
        assertAbsent(string("action.cancel"))
    }

    // ── which tier is selected ───────────────────────────────────────────────

    @Test
    fun `an empty saved path selects the Balanced tier`() = runComposeUiTest {
        showSection(modelPath = "")

        clickDownload()
        waitUntil(WAIT_MILLIS) { requested.isNotEmpty() }

        assertEquals(listOf("/ggml-small.bin"), requested.toList())
    }

    @Test
    fun `a saved path that is not a catalog file selects the Balanced tier`() = runComposeUiTest {
        showSection(modelPath = "/somewhere/else/custom.bin")

        clickDownload()
        waitUntil(WAIT_MILLIS) { requested.isNotEmpty() }

        assertEquals(listOf("/ggml-small.bin"), requested.toList())
    }

    @Test
    fun `the saved path of a catalog file selects its tier even when the file is missing`() = runComposeUiTest {
        showSection(modelPath = WhisperModelDownloader.modelPath(WhisperModelCatalog.FAST).toString())

        clickDownload()
        waitUntil(WAIT_MILLIS) { requested.isNotEmpty() }

        assertEquals(listOf("/ggml-base.bin"), requested.toList())
    }

    @Test
    fun `tapping a tier selects it`() = runComposeUiTest {
        showSection()

        onNodeWithText(string(WhisperModelCatalog.BEST.labelKey)).performClick()
        clickDownload()
        waitUntil(WAIT_MILLIS) { requested.isNotEmpty() }

        assertEquals(listOf("/ggml-large-v3.bin"), requested.toList())
    }

    // ── downloaded state ─────────────────────────────────────────────────────

    @Test
    fun `a downloaded tier whose path is saved shows Downloaded with Delete`() = runComposeUiTest {
        val path = placeModel(WhisperModelCatalog.BALANCED)

        showSection(modelPath = path.toString())

        onNodeWithText(string("settings.voice.whisper_model.downloaded")).assertExists()
        onNodeWithText(string("settings.voice.whisper_model.delete")).assertExists()
        assertAbsent(string("settings.voice.whisper_model.download"))
        assertAbsent(string("settings.voice.whisper_model.not_downloaded"))
    }

    @Test
    fun `a model file on disk does not count while the saved path is empty`() = runComposeUiTest {
        placeModel(WhisperModelCatalog.BALANCED)

        showSection(modelPath = "")

        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()
        assertAbsent(string("settings.voice.whisper_model.downloaded"))
    }

    @Test
    fun `a model file far smaller than the tier does not count as downloaded`() = runComposeUiTest {
        val path = placeModel(WhisperModelCatalog.BALANCED, bytes = 1_000L)

        showSection(modelPath = path.toString())

        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()
        assertAbsent(string("settings.voice.whisper_model.downloaded"))
    }

    @Test
    fun `selecting another tier shows its own downloaded state`() = runComposeUiTest {
        val path = placeModel(WhisperModelCatalog.FAST)
        showSection(modelPath = path.toString())
        onNodeWithText(string("settings.voice.whisper_model.downloaded")).assertExists()

        onNodeWithText(string(WhisperModelCatalog.BALANCED.labelKey)).performClick()
        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()

        onNodeWithText(string(WhisperModelCatalog.FAST.labelKey)).performClick()
        onNodeWithText(string("settings.voice.whisper_model.downloaded")).assertExists()
    }

    @Test
    fun `a changed saved path from the caller updates the downloaded state`() = runComposeUiTest {
        val path = placeModel(WhisperModelCatalog.BALANCED)
        var saved by mutableStateOf("")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                whisperModelDownloadSection(modelPath = saved, onModelPathChange = {})
            }
        }
        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()

        saved = path.toString()

        waitForText(string("settings.voice.whisper_model.downloaded"))
    }

    @Test
    fun `Delete removes the file reports an empty path and offers Download again`() = runComposeUiTest {
        val path = placeModel(WhisperModelCatalog.BALANCED)
        val reported = mutableListOf<String>()
        showSection(modelPath = path.toString(), onModelPathChange = { reported += it })

        onNodeWithText(string("settings.voice.whisper_model.delete")).performClick()

        assertFalse(Files.exists(path), "the model file is deleted")
        assertEquals(listOf(""), reported)
        onNodeWithText(string("settings.voice.whisper_model.not_downloaded")).assertExists()
        assertAbsent(string("settings.voice.whisper_model.downloaded"))
    }

    // ── downloading ──────────────────────────────────────────────────────────

    @Test
    fun `a running download shows its progress and Cancel instead of Download`() = runComposeUiTest {
        serveAndHold(totalBytes = 40 * MIB, sentBytes = 10 * MIB)
        showSection()

        clickDownload()

        waitForText(downloading(percent = 25, doneMb = 10, totalMb = 40))
        onNodeWithText(string("action.cancel")).assertExists()
        assertAbsent(string("settings.voice.whisper_model.download"))
        assertAbsent(string("settings.voice.whisper_model.not_downloaded"))
    }

    @Test
    fun `an unknown total size shows no progress and falls back to the tier size`() = runComposeUiTest {
        // Length 0 in sendResponseHeaders means chunked encoding, so no Content-Length is sent.
        handler = { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.apply {
                write(ByteArray((10 * MIB).toInt()))
                flush()
            }
            hold.await()
            exchange.close()
        }
        showSection()

        clickDownload()

        waitForText(downloading(percent = 0, doneMb = 10, totalMb = WhisperModelCatalog.BALANCED.approxSizeBytes / MIB))
    }

    @Test
    fun `tapping another tier is ignored while a download is running`() = runComposeUiTest {
        serveAndHold(totalBytes = 40 * MIB, sentBytes = 10 * MIB)
        showSection()
        clickDownload()
        waitForText(downloading(percent = 25, doneMb = 10, totalMb = 40))

        onNodeWithText(string(WhisperModelCatalog.FAST.labelKey)).performClick()

        onNodeWithText(downloading(percent = 25, doneMb = 10, totalMb = 40)).assertExists()
        assertAbsent(string("settings.voice.whisper_model.download"))
    }

    @Test
    fun `Cancel ends the download and reports the saved path again`() = runComposeUiTest {
        AppConfig.updateField("voice.localWhisperModelPath", "/saved/model.bin")
        serveAndHold(totalBytes = 40 * MIB, sentBytes = 10 * MIB)
        val reported = mutableListOf<String>()
        showSection(onModelPathChange = { reported += it })
        clickDownload()
        waitForText(downloading(percent = 25, doneMb = 10, totalMb = 40))

        onNodeWithText(string("action.cancel")).performClick()
        hold.countDown()

        waitForText(string("settings.voice.whisper_model.download"))
        assertAbsent(string("action.cancel"))
        assertEquals(listOf("/saved/model.bin"), reported)
    }

    @Test
    fun `a completed download shows Downloaded and reports the new model path`() = runComposeUiTest {
        val size = WhisperModelCatalog.FAST.approxSizeBytes / 2 + 1
        handler = { exchange ->
            exchange.sendResponseHeaders(200, size)
            exchange.responseBody.use { out ->
                val chunk = ByteArray(MIB.toInt())
                var left = size
                while (left > 0) {
                    val n = minOf(left, chunk.size.toLong()).toInt()
                    out.write(chunk, 0, n)
                    left -= n
                }
            }
        }
        val reported = mutableListOf<String>()
        showSection(onModelPathChange = { reported += it })
        onNodeWithText(string(WhisperModelCatalog.FAST.labelKey)).performClick()

        clickDownload()

        waitForText(string("settings.voice.whisper_model.downloaded"))
        val expected = WhisperModelDownloader.modelPath(WhisperModelCatalog.FAST).toString()
        assertEquals(listOf(expected), reported)
        assertEquals(expected, AppConfig.rawVoice.localWhisperModelPath)
        assertTrue(Files.exists(Path.of(expected)))
    }

    @Test
    fun `a section opened during a download selects the downloading tier`() = runComposeUiTest {
        serveAndHold(totalBytes = 40 * MIB, sentBytes = 10 * MIB)
        WhisperModelDownloadManager.startDownload(WhisperModelCatalog.FAST, AppConfig.rawVoice.whisperModelBaseUrl)
        waitUntil(WAIT_MILLIS) { (WhisperModelDownloadManager.state.value?.downloadedBytes ?: 0L) >= 10 * MIB }

        showSection(modelPath = "")

        onNodeWithText(downloading(percent = 25, doneMb = 10, totalMb = 40)).assertExists()
        assertAbsent(string("settings.voice.whisper_model.download"))
        assertEquals(listOf("/ggml-base.bin"), requested.toList())
    }

    // ── failure ──────────────────────────────────────────────────────────────

    @Test
    fun `a failed download shows the error and keeps Download available`() = runComposeUiTest {
        showSection()

        clickDownload()

        waitForText("HTTP 404", substring = true)
        onNodeWithText(string("settings.voice.whisper_model.download_failed", ""), substring = true).assertExists()
        onNodeWithText(string("settings.voice.whisper_model.download")).assertExists()
        assertAbsent(string("action.cancel"))
    }

    @Test
    fun `choosing another tier dismisses the error`() = runComposeUiTest {
        showSection()
        clickDownload()
        waitForText("HTTP 404", substring = true)

        onNodeWithText(string(WhisperModelCatalog.FAST.labelKey)).performClick()

        assertAbsentSubstring("HTTP 404")
        assertEquals(null, WhisperModelDownloadManager.state.value)
    }

    @Test
    fun `a failure left by an earlier download does not pick its tier`() = runComposeUiTest {
        WhisperModelDownloadManager.startDownload(WhisperModelCatalog.FAST, AppConfig.rawVoice.whisperModelBaseUrl)
        waitUntil(WAIT_MILLIS) { WhisperModelDownloadManager.state.value?.error != null }

        showSection(modelPath = "")
        clickDownload()
        waitUntil(WAIT_MILLIS) { requested.size >= 2 }

        assertEquals(listOf("/ggml-base.bin", "/ggml-small.bin"), requested.toList())
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun ComposeUiTest.showSection(
        modelPath: String = "",
        onModelPathChange: (String) -> Unit = {},
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                whisperModelDownloadSection(modelPath = modelPath, onModelPathChange = onModelPathChange)
            }
        }
    }

    private fun ComposeUiTest.clickDownload() {
        onNodeWithText(string("settings.voice.whisper_model.download")).performClick()
    }

    private fun ComposeUiTest.waitUntil(timeout: Long, condition: () -> Boolean) {
        waitUntil(timeoutMillis = timeout, condition = condition)
    }

    private fun ComposeUiTest.waitForText(text: String, substring: Boolean = false) {
        waitUntil(WAIT_MILLIS) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.assertAbsent(text: String) {
        assertTrue(onAllNodesWithText(text).fetchSemanticsNodes().isEmpty(), "'$text' should not be shown")
    }

    private fun ComposeUiTest.assertAbsentSubstring(text: String) {
        assertTrue(
            onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty(),
            "text containing '$text' should not be shown",
        )
    }

    /**
     * Sends [sentBytes] of a [totalBytes] file, then stalls until [hold] is released and sends one
     * more chunk — the downloader only notices a cancel between reads, so it needs that chunk.
     */
    private fun serveAndHold(totalBytes: Long, sentBytes: Long) {
        handler = { exchange ->
            exchange.sendResponseHeaders(200, totalBytes)
            exchange.responseBody.apply {
                write(ByteArray(sentBytes.toInt()))
                flush()
                hold.await()
                write(ByteArray(MIB.toInt()))
                flush()
            }
            exchange.close()
        }
    }

    private fun placeModel(tier: WhisperModelCatalog, bytes: Long = tier.approxSizeBytes): Path {
        val path = WhisperModelDownloader.modelPath(tier)
        Files.createDirectories(path.parent)
        RandomAccessFile(path.toFile(), "rw").use { it.setLength(bytes) }
        return path
    }

    /** Stops any download still running and clears a pending error so the next test starts clean. */
    private fun settle() {
        WhisperModelDownloadManager.cancelDownload()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (WhisperModelDownloadManager.state.value?.isActive == true && System.nanoTime() < deadline) {
            Thread.sleep(20)
        }
        WhisperModelDownloadManager.clearError()
        requested.clear()
    }

    private fun HttpExchange.respondEmpty(status: Int) {
        sendResponseHeaders(status, -1)
        close()
    }

    private fun string(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)

    private fun downloading(percent: Int, doneMb: Long, totalMb: Long): String = string("settings.voice.whisper_model.downloading", percent, doneMb, totalMb)
}
