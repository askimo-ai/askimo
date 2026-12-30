/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class BackgroundImageTilesTest {

    @TempDir
    lateinit var dir: File

    private fun png(name: String = "bg.png"): File = File(dir, name).also {
        ImageIO.write(BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB), "png", it)
    }

    private val bundled get() = BackgroundImage.presets.first()
    private val selectedBadge = "Selected"
    private val removeBadge = "Remove custom background"
    private val browseLabel get() = stringResource("settings.background.image.browse")
    private val customLabel get() = stringResource("settings.background.image.custom")

    // ── loadBackgroundPainter ────────────────────────────────────────────────

    @Test
    fun `there is nothing to paint for no image or for None`() {
        assertNull(loadBackgroundPainter(null))
        assertNull(loadBackgroundPainter(BackgroundImage.None))
    }

    @Test
    fun `a custom image that exists is decoded at its own size`() {
        val painter = loadBackgroundPainter(BackgroundImage.Custom(png().absolutePath))

        assertNotNull(painter)
        assertEquals(Size(8f, 6f), painter!!.intrinsicSize)
    }

    @Test
    fun `a custom image whose file is missing gives no painter`() {
        assertNull(loadBackgroundPainter(BackgroundImage.Custom(File(dir, "gone.png").absolutePath)))
    }

    @Test
    fun `a custom file that is not an image gives no painter instead of throwing`() {
        val corrupt = File(dir, "corrupt.png").apply { writeText("this is not an image") }

        assertNull(loadBackgroundPainter(BackgroundImage.Custom(corrupt.absolutePath)))
    }

    @Test
    fun `a bundled preset is decoded from the classpath`() {
        assertNotNull(loadBackgroundPainter(bundled))
    }

    @Test
    fun `a preset whose resource is not bundled gives no painter`() {
        assertNull(loadBackgroundPainter(bundled.copy(resourcePath = "images/backgrounds/does_not_exist.jpg")))
    }

    // ── backgroundImageOption ────────────────────────────────────────────────

    private fun ComposeUiTest.showOption(image: BackgroundImage, selected: Boolean, onClick: () -> Unit = {}) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                backgroundImageOption(image, selected, onClick)
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.badgeCount(description: String) = onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `a preset tile shows its picture and its name`() = runComposeUiTest {
        showOption(bundled, selected = false)

        assertEquals(1, badgeCount(bundled.displayName))
        assertEquals(1, onAllNodesWithText(bundled.displayName, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `a tile without a picture still shows its name`() = runComposeUiTest {
        showOption(BackgroundImage.None, selected = false)

        assertEquals(0, badgeCount(BackgroundImage.None.displayName))
        assertEquals(1, onAllNodesWithText(BackgroundImage.None.displayName).fetchSemanticsNodes().size)
    }

    @Test
    fun `a preset whose picture cannot be loaded falls back to the name only`() = runComposeUiTest {
        val missing = bundled.copy(resourcePath = "images/backgrounds/does_not_exist.jpg")
        showOption(missing, selected = false)

        assertEquals(0, badgeCount(missing.displayName))
        assertEquals(1, onAllNodesWithText(missing.displayName).fetchSemanticsNodes().size)
    }

    @Test
    fun `only the selected tile carries the selected badge`() = runComposeUiTest {
        showOption(bundled, selected = true)
        assertEquals(1, badgeCount(selectedBadge))
    }

    @Test
    fun `an unselected tile carries no badge`() = runComposeUiTest {
        showOption(bundled, selected = false)
        assertEquals(0, badgeCount(selectedBadge))
    }

    @Test
    fun `clicking a tile reports the click`() = runComposeUiTest {
        var clicks = 0
        showOption(BackgroundImage.None, selected = false) { clicks++ }

        onAllNodesWithText(BackgroundImage.None.displayName).onFirst().performClick()
        waitForIdle()

        assertEquals(1, clicks)
    }

    // ── backgroundImageCustomOption ──────────────────────────────────────────

    private class Pick(private val path: String?) {
        val titles = mutableListOf<String>()
        val picked = mutableListOf<String>()
        var removes = 0

        suspend fun pick(title: String): String? {
            titles += title
            return path
        }
    }

    private fun ComposeUiTest.showCustom(current: BackgroundImage.Custom?, selected: Boolean, pick: Pick) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                backgroundImageCustomOption(
                    current = current,
                    selected = selected,
                    onFilePicked = { pick.picked += it },
                    onRemove = { pick.removes++ },
                    pickImage = pick::pick,
                )
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.tile(label: String) = onAllNodesWithText(label).onFirst()

    @Test
    fun `an empty custom tile invites the user to browse`() = runComposeUiTest {
        showCustom(current = null, selected = false, pick = Pick(null))

        assertEquals(1, onAllNodesWithText(browseLabel).fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithText(customLabel).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a custom tile with an image is labelled as the custom image`() = runComposeUiTest {
        showCustom(BackgroundImage.Custom(png().absolutePath), selected = true, pick = Pick(null))

        assertEquals(1, onAllNodesWithText(customLabel).fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithText(browseLabel).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a custom tile whose file vanished falls back to browse`() = runComposeUiTest {
        showCustom(BackgroundImage.Custom(File(dir, "gone.png").absolutePath), selected = true, pick = Pick(null))

        assertEquals(1, onAllNodesWithText(browseLabel).fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithText(customLabel).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `the selected badge and the remove button appear together and only when selected`() = runComposeUiTest {
        showCustom(BackgroundImage.Custom(png().absolutePath), selected = true, pick = Pick(null))

        assertEquals(1, badgeCount(selectedBadge))
        assertEquals(1, badgeCount(removeBadge))
    }

    @Test
    fun `an unselected custom tile shows neither badge`() = runComposeUiTest {
        showCustom(BackgroundImage.Custom(png().absolutePath), selected = false, pick = Pick(null))

        assertEquals(0, badgeCount(selectedBadge))
        assertEquals(0, badgeCount(removeBadge))
    }

    @Test
    fun `clicking the tile opens the picker with the browse title and reports the chosen path`() = runComposeUiTest {
        val pick = Pick("/tmp/chosen.png")
        showCustom(current = null, selected = false, pick = pick)

        onNode(hasText(browseLabel) and hasClickAction()).performClick()
        waitForIdle()

        assertEquals(listOf(browseLabel), pick.titles)
        assertEquals(listOf("/tmp/chosen.png"), pick.picked)
        assertEquals(0, pick.removes)
    }

    @Test
    fun `cancelling the picker reports nothing`() = runComposeUiTest {
        val pick = Pick(null)
        showCustom(current = null, selected = false, pick = pick)

        onNode(hasText(browseLabel) and hasClickAction()).performClick()
        waitForIdle()

        assertEquals(1, pick.titles.size)
        assertTrue(pick.picked.isEmpty())
    }

    @Test
    fun `the remove button removes without opening the picker`() = runComposeUiTest {
        val pick = Pick("/tmp/chosen.png")
        showCustom(BackgroundImage.Custom(png().absolutePath), selected = true, pick = pick)

        onNodeWithContentDescription(removeBadge, useUnmergedTree = true).performClick()
        waitForIdle()

        assertEquals(1, pick.removes)
        assertTrue(pick.titles.isEmpty())
        assertTrue(pick.picked.isEmpty())
    }
}
