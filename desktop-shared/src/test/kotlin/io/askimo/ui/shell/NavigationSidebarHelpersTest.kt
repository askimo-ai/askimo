/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.sun.net.httpserver.HttpServer
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class NavigationSidebarHelpersTest {

    private fun pngBytes(width: Int = 4, height: Int = 3): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "png", out)
        return out.toByteArray()
    }

    private fun assertSize(expectedWidth: Int, expectedHeight: Int, bitmap: ImageBitmap?) {
        assertNotNull(bitmap)
        assertEquals(expectedWidth, bitmap!!.width)
        assertEquals(expectedHeight, bitmap.height)
    }

    // ── avatarRemoteUrl ──────────────────────────────────────────────────────

    @Test
    fun `an absolute http or https avatar url is used as is`() {
        assertEquals("http://host/a.png", avatarRemoteUrl("http://host/a.png", "https://server"))
        assertEquals("https://host/a.png", avatarRemoteUrl("https://host/a.png", null))
    }

    @Test
    fun `a server path is resolved against the server base url`() {
        assertEquals("https://server/avatars/1.png", avatarRemoteUrl("/avatars/1.png", "https://server"))
    }

    @Test
    fun `a server path without a server, or any other path, is a local file`() {
        assertNull(avatarRemoteUrl("/avatars/1.png", null))
        assertNull(avatarRemoteUrl("avatars/1.png", "https://server"))
        assertNull(avatarRemoteUrl("C:\\avatars\\1.png", "https://server"))
    }

    @Test
    fun `the query string is dropped from remote urls`() {
        assertEquals("https://host/a.png", avatarRemoteUrl("https://host/a.png?v=3&x=1", null))
        assertEquals("https://server/a.png", avatarRemoteUrl("/a.png?v=3", "https://server"))
    }

    // ── loadAvatarImage ──────────────────────────────────────────────────────

    @Test
    fun `a local image file is decoded`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("me.png")
        Files.write(file, pngBytes(4, 3))

        assertSize(4, 3, loadAvatarImage(file.toString(), null))
    }

    @Test
    fun `a missing or corrupt local file gives no image`(@TempDir tempDir: Path) {
        val corrupt = tempDir.resolve("broken.png")
        Files.writeString(corrupt, "this is not a png")

        assertNull(loadAvatarImage(tempDir.resolve("missing.png").toString(), null))
        assertNull(loadAvatarImage(corrupt.toString(), null))
    }

    @Test
    fun `a remote avatar is downloaded from the server without its query string`() {
        val requested = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requested += exchange.requestURI.toString()
            if (exchange.requestURI.path == "/avatars/1.png") {
                val body = pngBytes(5, 2)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } else {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"

            assertSize(5, 2, loadAvatarImage("/avatars/1.png?v=7", base))
            assertEquals(listOf("/avatars/1.png"), requested)

            assertNull(loadAvatarImage("/avatars/missing.png", base))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `an unreachable server gives no image`() {
        assertNull(loadAvatarImage("/avatars/1.png", "http://127.0.0.1:1"))
    }

    // ── bulkActionIconButton ─────────────────────────────────────────────────

    @Composable
    private fun onWhite(contentColor: Color, content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings()) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                Box(Modifier.testTag("host").background(Color.White)) { content() }
            }
        }
    }

    /** The amount of non-white ink, split by how red or how blue it is, in the button's pixels. */
    private fun ComposeUiTest.ink(): Pair<Long, Long> {
        val pixels = onNodeWithTag("host").captureToImage().toPixelMap()
        var red = 0L
        var blue = 0L
        for (x in 0 until pixels.width) {
            for (y in 0 until pixels.height) {
                val color = pixels[x, y]
                val r = (color.red * 255).toInt()
                val b = (color.blue * 255).toInt()
                if (r > b) red += (r - b).toLong()
                if (b > r) blue += (b - r).toLong()
            }
        }
        return red to blue
    }

    @Test
    fun `an enabled bulk action button reports clicks and exposes its label`() = runComposeUiTest {
        var clicks = 0
        setContent { onWhite(Color.Black) { bulkActionIconButton("Delete", Icons.Default.Delete, onClick = { clicks++ }) } }

        onNodeWithContentDescription("Delete").assertIsEnabled().performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun `a disabled bulk action button ignores clicks`() = runComposeUiTest {
        var clicks = 0
        setContent {
            onWhite(Color.Black) { bulkActionIconButton("Delete", Icons.Default.Delete, onClick = { clicks++ }, enabled = false) }
        }

        onNodeWithContentDescription("Delete").assertIsNotEnabled().performClick()

        assertEquals(0, clicks)
    }

    @Test
    fun `without a tint the icon follows the content color, dimmed when disabled`() = runComposeUiTest {
        val enabled = mutableStateOf(true)
        setContent {
            onWhite(Color.Red) { bulkActionIconButton("Delete", Icons.Default.Delete, onClick = {}, enabled = enabled.value) }
        }

        val (enabledRed, enabledBlue) = ink()
        runOnIdle { enabled.value = false }
        val (disabledRed, _) = ink()

        assertTrue(enabledRed > 0, "the icon is drawn in the surrounding red content color")
        assertEquals(0L, enabledBlue)
        assertTrue(disabledRed in 1 until enabledRed, "disabled ($disabledRed) is fainter than enabled ($enabledRed)")
    }

    @Test
    fun `an explicit tint wins over the content color`() = runComposeUiTest {
        setContent {
            onWhite(Color.Red) { bulkActionIconButton("Delete", Icons.Default.Delete, onClick = {}, tint = Color.Blue) }
        }

        val (red, blue) = ink()

        assertTrue(blue > 0, "the icon is drawn in the explicit blue tint")
        assertEquals(0L, red)
    }
}
