/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import kotlinx.coroutines.CompletableDeferred
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** A [MermaidChartBackend] that records every call and answers from the test's settings. */
internal class FakeMermaidChartBackend : MermaidChartBackend {
    val cache = mutableMapOf<String, ByteArray>()

    /** When set, every cache lookup returns this image. */
    var cachedForAnyKey: ByteArray? = null

    var isCliInstalled = true

    /** When set, the CLI check waits for it. */
    var cliCheckGate: CompletableDeferred<Unit>? = null
    var cliChecks = 0
    var cliResets = 0

    val renders = mutableListOf<String>()
    var renderer: (String) -> ByteArray = { pngImage() }

    val prompts = mutableListOf<String>()
    var fixer: suspend (String) -> String = { error("no AI in this test") }

    val fixReports = mutableListOf<Triple<String, String, String>>()

    var isNpmInstalled = true
    var installer: suspend ((String) -> Unit) -> Boolean = { true }

    val openedUrls = mutableListOf<String>()

    override fun cachedImage(key: String): ByteArray? = cachedForAnyKey ?: cache[key]

    override fun cacheImage(key: String, image: ByteArray) {
        cache[key] = image
    }

    override suspend fun isCliAvailable(): Boolean {
        cliChecks++
        cliCheckGate?.await()
        return isCliInstalled
    }

    override fun resetCliAvailability() {
        cliResets++
    }

    override suspend fun render(diagram: String, theme: String, backgroundColor: String): ByteArray {
        renders += diagram
        return renderer(diagram)
    }

    override suspend fun askAiToFix(prompt: String): String {
        prompts += prompt
        return fixer(prompt)
    }

    override fun onDiagramFixed(entityId: String, originalDiagram: String, fixedDiagram: String) {
        fixReports += Triple(entityId, originalDiagram, fixedDiagram)
    }

    override suspend fun isNpmAvailable(): Boolean = isNpmInstalled

    override suspend fun installCli(onOutput: (String) -> Unit): Boolean = installer(onOutput)

    override fun openInBrowser(url: String) {
        openedUrls += url
    }
}

/** A real PNG of [width] by [height] pixels. */
internal fun pngImage(width: Int = 100, height: Int = 40): ByteArray = ByteArrayOutputStream().use { out ->
    ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out)
    out.toByteArray()
}
