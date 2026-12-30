/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import java.awt.image.BufferedImage
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JsvgSvgParserTest {
    @Test
    fun `rasterizes svg text and shapes`() {
        val raster = render(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="30" viewBox="0 0 100 30">
              <rect width="100" height="30" fill="#ffffff"/>
              <text x="5" y="22" font-family="SansSerif" font-size="18" fill="#ff0000">A</text>
            </svg>
            """.trimIndent(),
            100,
            30,
        )

        assertTrue(raster.redPixels() > 0, "Expected the SVG text to be rendered in red")
    }

    @Test
    fun `renders svg images embedded as data uris`() {
        val logo = """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10" fill="#ff0000"/></svg>"""
        val encodedLogo = Base64.getEncoder().encodeToString(logo.toByteArray())
        val raster = render(
            """
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="40" height="20">
              <rect width="40" height="20" fill="#ffffff"/>
              <image x="5" y="5" width="10" height="10" xlink:href="data:image/svg+xml;base64,$encodedLogo"/>
            </svg>
            """.trimIndent(),
            40,
            20,
        )

        assertTrue(raster.redPixels() > 0, "Expected the embedded SVG logo to be rendered")
    }

    @Test
    fun `keeps image transforms from shifting later filtered elements`() {
        val logo = Base64.getEncoder().encodeToString(
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>""".toByteArray(),
        )
        val raster = render(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100">
              <filter id="wobble" x="0" y="0" width="100" height="100" filterUnits="userSpaceOnUse">
                <feOffset dx="0" dy="0"/>
              </filter>
              <image width="10" height="10" transform="translate(60 60)" href="data:image/svg+xml;base64,$logo"/>
              <rect width="20" height="20" fill="#ff0000" filter="url(#wobble)"/>
            </svg>
            """.trimIndent(),
            100,
            100,
        )

        assertTrue(raster.isRed(10, 10), "Expected the filtered rect at its own position")
        assertTrue(!raster.isRed(70, 70), "Expected the image transform not to move the filtered rect")
    }

    @Test
    fun `renders simple html text inside foreignObject`() {
        val raster = render(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="200" height="100">
              <foreignObject x="100" y="50" width="100" height="50">
                <div xmlns="http://www.w3.org/1999/xhtml" style="font-size: 30px; font-weight: bold; color: #ff0000">
                  <div>HHHH</div>
                </div>
              </foreignObject>
            </svg>
            """.trimIndent(),
            200,
            100,
        )

        val redInBox = (100 until 200).sumOf { x -> (50 until 100).count { y -> raster.isRed(x, y) } }
        assertTrue(redInBox > 0, "Expected the foreignObject text to be rendered inside its box")
        assertEquals(redInBox, raster.redPixels(), "Expected no foreignObject text outside its box")
    }

    @Test
    fun `resolves font family lists written with spaces after commas`() {
        fun renderText(fontAttributes: String, styleSheet: String = "") = render(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="300" height="60">
              <style>$styleSheet</style>
              <text x="5" y="45" font-size="40" $fontAttributes>ASKIMO</text>
            </svg>
            """.trimIndent(),
            300,
            60,
        )

        val expected = renderText("""font-family="monospace"""")
        listOf(
            renderText("""font-family="NoSuchFont, monospace""""),
            renderText("""style="font-family: NoSuchFont , monospace; font-size: 40px""""),
            renderText("", styleSheet = "text { font-family: NoSuchFont, monospace; }"),
        ).forEachIndexed { index, raster ->
            assertTrue(raster.sameAs(expected), "Expected font list #$index to fall through to monospace")
        }
    }

    @Test
    fun `shows content outside the viewBox but inside the viewport like browsers`() {
        // The 100x50 viewBox is centred in the 100x100 viewport, so y=60 in user space lands at y=85 on screen.
        val raster = render(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 50">
              <rect y="60" width="100" height="10" fill="#ff0000"/>
            </svg>
            """.trimIndent(),
            100,
            100,
        )

        assertTrue(raster.isRed(50, 90), "Expected content in the viewport margin not to be clipped")
        assertTrue(!raster.isRed(50, 50), "Expected the viewBox content to stay in place")
    }

    @Test
    fun `parses and renders svg text concurrently`() {
        val workers = 8
        val executor = Executors.newFixedThreadPool(workers)
        val start = CountDownLatch(1)
        try {
            val results = (0 until workers).map { worker ->
                executor.submit<Unit> {
                    start.await()
                    repeat(25) { iteration ->
                        render(
                            """
                            <svg xmlns="http://www.w3.org/2000/svg" width="80" height="20">
                              <text x="2" y="15" font-family="Font$worker-$iteration,Verdana,sans-serif" font-size="11">Badge</text>
                            </svg>
                            """.trimIndent(),
                            80,
                            20,
                        )
                    }
                }
            }
            start.countDown()
            results.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun render(svg: String, width: Int, height: Int): BufferedImage {
        val document = requireNotNull(loadJsvgDocument(svg.toByteArray()))
        return renderJsvgDocument(document, width, height)
    }

    private fun BufferedImage.redPixels(): Int = (0 until width).sumOf { x ->
        (0 until height).count { y -> isRed(x, y) }
    }

    private fun BufferedImage.isRed(x: Int, y: Int): Boolean {
        val color = getRGB(x, y)
        val alpha = color ushr 24
        val red = color shr 16 and 0xff
        val green = color shr 8 and 0xff
        val blue = color and 0xff
        return alpha > 0 && red > 150 && green < 100 && blue < 100
    }

    private fun BufferedImage.sameAs(other: BufferedImage): Boolean = (0 until width).all { x ->
        (0 until height).all { y -> getRGB(x, y) == other.getRGB(x, y) }
    }
}
