/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.preferences

import io.askimo.core.util.AskimoHome
import io.askimo.core.util.AskimoHomeBase
import io.askimo.ui.common.theme.ThemePreferences
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.inputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreferencesStorageTest {
    @Test
    fun `application preferences use Askimo home property file`() {
        val root = Files.createTempDirectory("askimo-app-prefs")

        AskimoHome.withTestBase(root).use {
            ApplicationPreferences.clearAll()
            ApplicationPreferences.setProjectSidePanelWidth(512)

            val file = AskimoHome.base().resolve("prefs/app.properties")
            assertTrue(Files.isRegularFile(file))
            assertEquals("512", load(file).getProperty("ui.project_side_panel_width"))
            assertEquals(512, ApplicationPreferences.getProjectSidePanelWidth())
        }
    }

    @Test
    fun `account and device preferences use isolated property files`() {
        val root = Files.createTempDirectory("askimo-account-prefs")

        AskimoHome.withTestBase(root).use {
            val account = AccountPreferences.forAccount("User Name@example.com")
            account.saveLastSyncSeq(42)
            AccountPreferences.device().setHardwareAccelerationEnabled(false)

            val accountsDir = AskimoHome.base().resolve("prefs/accounts")
            val accountFile = accountsDir.resolve("user_name@example.com.properties")
            val deviceFile = accountsDir.resolve("__device__.properties")
            assertEquals("42", load(accountFile).getProperty("sync.last_seq"))
            assertEquals("false", load(deviceFile).getProperty("perf.hardware_acceleration_enabled"))
            assertFalse(AccountPreferences.device().getHardwareAccelerationEnabled())
        }
    }

    @Test
    fun `theme preferences use Askimo home property file`() {
        val root = Files.createTempDirectory("askimo-theme-prefs")

        AskimoHome.withTestBase(root).use {
            ThemePreferences.saveWindowState(width = 1280, height = 800, x = 20, y = 30, isMaximized = false)

            val file = AskimoHome.base().resolve("prefs/theme.properties")
            assertTrue(Files.isRegularFile(file))
            assertEquals("1280", load(file).getProperty("window_width"))
            assertEquals(1280, ThemePreferences.getWindowWidth())
            assertEquals(800, ThemePreferences.getWindowHeight())
            assertEquals(20, ThemePreferences.getWindowX())
            assertEquals(30, ThemePreferences.getWindowY())
            assertFalse(ThemePreferences.isWindowMaximized())
        }
    }

    @Test
    fun `theme preferences work before an account is active`() {
        val root = Files.createTempDirectory("askimo-theme-profile-prefs")
        val signedOutHome = object : AskimoHomeBase {
            override val profileDirName = "pro"
            override fun rootBase(): Path = root
            override fun base(): Path = error("no active account")
        }

        AskimoHome.withTestBase(signedOutHome).use {
            ThemePreferences.saveWindowState(width = 1024, height = 768, x = 5, y = 6, isMaximized = true)

            assertEquals("1024", load(root.resolve("pro/prefs/theme.properties")).getProperty("window_width"))
            assertEquals(1024, ThemePreferences.getWindowWidth())
            assertTrue(ThemePreferences.isWindowMaximized())
        }
    }

    @Test
    fun `saves, reads and removes the base branch of a repository`() {
        val root = Files.createTempDirectory("askimo-git-prefs")

        AskimoHome.withTestBase(root).use {
            val repo = root.resolve("work")
            val other = root.resolve("other")

            ApplicationPreferences.setGitBaseRef(repo, "refs/heads/release")

            assertEquals("refs/heads/release", ApplicationPreferences.getGitBaseRef(repo.resolve("src/..")))
            assertNull(ApplicationPreferences.getGitBaseRef(other))
            val keys = load(AskimoHome.base().resolve("prefs/app.properties")).stringPropertyNames()
            assertTrue(keys.single().matches(Regex("git\\.base\\.[0-9a-f]{16}")))

            ApplicationPreferences.setGitBaseRef(repo, null)

            assertNull(ApplicationPreferences.getGitBaseRef(repo))
        }
    }

    private fun load(path: java.nio.file.Path): Properties = Properties().also { properties ->
        path.inputStream().use(properties::load)
    }
}
