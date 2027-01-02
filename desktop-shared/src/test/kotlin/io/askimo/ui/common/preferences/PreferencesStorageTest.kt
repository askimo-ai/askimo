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
import java.time.LocalDateTime
import java.util.Properties
import kotlin.io.path.inputStream
import kotlin.io.path.outputStream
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
            PanelLayoutPreferences.setProjectSidePanelWidth(512)

            val file = AskimoHome.base().resolve("prefs/app.properties")
            assertTrue(Files.isRegularFile(file))
            assertEquals("512", load(file).getProperty("ui.project_side_panel_width"))
            assertEquals(512, PanelLayoutPreferences.getProjectSidePanelWidth())
        }
    }

    @Test
    fun `panel preferences read existing keys and defaults`() {
        val root = Files.createTempDirectory("askimo-panel-prefs")

        AskimoHome.withTestBase(root).use {
            val file = AskimoHome.base().resolve("prefs/app.properties")
            Files.createDirectories(file.parent)
            val properties = Properties().apply {
                setProperty("ui.project_side_panel_width", "525")
                setProperty("ui.project_side_panel_expanded", "false")
                setProperty("ui.file_viewer_height_ratio", "65")
                setProperty("ui.plan_history_side_panel_width", "350")
                setProperty("ui.plan_history_side_panel_expanded", "false")
                setProperty("ui.skills_side_panel_width", "325")
                setProperty("ui.skills_side_panel_expanded", "false")
                setProperty("ui.agent_workspace_panel_width", "100")
                setProperty("ui.agent_workspace_panel_expanded", "false")
                setProperty("ui.agent_chat_panel_width", "200")
                setProperty("ui.agent_chat_panel_expanded", "false")
            }
            file.outputStream().use { properties.store(it, null) }

            assertEquals(525, PanelLayoutPreferences.getProjectSidePanelWidth())
            assertFalse(PanelLayoutPreferences.getProjectSidePanelExpanded())
            assertEquals(0.65f, PanelLayoutPreferences.getFileViewerHeightRatio())
            assertEquals(350, PanelLayoutPreferences.getPlanHistorySidePanelWidth())
            assertFalse(PanelLayoutPreferences.getPlanHistorySidePanelExpanded())
            assertEquals(325, PanelLayoutPreferences.getSkillsSidePanelWidth())
            assertFalse(PanelLayoutPreferences.getSkillsSidePanelExpanded())
            assertEquals(180, PanelLayoutPreferences.getAgentWorkspacePanelWidth())
            assertFalse(PanelLayoutPreferences.getAgentWorkspacePanelExpanded())
            assertEquals(320, PanelLayoutPreferences.getAgentChatPanelWidth())
            assertFalse(PanelLayoutPreferences.getAgentChatPanelExpanded())

            properties.setProperty("ui.project_side_panel_width", "invalid")
            properties.setProperty("ui.project_side_panel_expanded", "invalid")
            file.outputStream().use { properties.store(it, null) }
            assertEquals(400, PanelLayoutPreferences.getProjectSidePanelWidth())
            assertTrue(PanelLayoutPreferences.getProjectSidePanelExpanded())
        }
    }

    @Test
    fun `panel preferences write existing keys and enforce bounds`() {
        val root = Files.createTempDirectory("askimo-panel-prefs")

        AskimoHome.withTestBase(root).use {
            assertEquals(400, PanelLayoutPreferences.getProjectSidePanelWidth())
            assertEquals(0.5f, PanelLayoutPreferences.getFileViewerHeightRatio())
            assertEquals(320, PanelLayoutPreferences.getPlanHistorySidePanelWidth())
            assertEquals(300, PanelLayoutPreferences.getSkillsSidePanelWidth())
            assertEquals(280, PanelLayoutPreferences.getAgentWorkspacePanelWidth())
            assertEquals(440, PanelLayoutPreferences.getAgentChatPanelWidth())

            PanelLayoutPreferences.setProjectSidePanelWidth(510)
            PanelLayoutPreferences.setProjectSidePanelExpanded(false)
            PanelLayoutPreferences.setPlanHistorySidePanelWidth(360)
            PanelLayoutPreferences.setPlanHistorySidePanelExpanded(false)
            PanelLayoutPreferences.setSkillsSidePanelWidth(330)
            PanelLayoutPreferences.setSkillsSidePanelExpanded(false)
            PanelLayoutPreferences.setAgentWorkspacePanelExpanded(false)
            PanelLayoutPreferences.setAgentChatPanelExpanded(false)
            PanelLayoutPreferences.setFileViewerHeightRatio(0.1f)
            PanelLayoutPreferences.setAgentWorkspacePanelWidth(100)
            PanelLayoutPreferences.setAgentChatPanelWidth(200)
            assertEquals(0.2f, PanelLayoutPreferences.getFileViewerHeightRatio())
            assertEquals(180, PanelLayoutPreferences.getAgentWorkspacePanelWidth())
            assertEquals(320, PanelLayoutPreferences.getAgentChatPanelWidth())
            PanelLayoutPreferences.setFileViewerHeightRatio(0.9f)
            PanelLayoutPreferences.setAgentWorkspacePanelWidth(900)
            PanelLayoutPreferences.setAgentChatPanelWidth(950)

            val properties = load(AskimoHome.base().resolve("prefs/app.properties"))
            val expected = mapOf(
                "ui.project_side_panel_width" to "510",
                "ui.project_side_panel_expanded" to "false",
                "ui.file_viewer_height_ratio" to "80",
                "ui.plan_history_side_panel_width" to "360",
                "ui.plan_history_side_panel_expanded" to "false",
                "ui.skills_side_panel_width" to "330",
                "ui.skills_side_panel_expanded" to "false",
                "ui.agent_workspace_panel_width" to "900",
                "ui.agent_workspace_panel_expanded" to "false",
                "ui.agent_chat_panel_width" to "950",
                "ui.agent_chat_panel_expanded" to "false",
            )
            assertEquals(expected, properties.stringPropertyNames().associateWith(properties::getProperty))
        }
    }

    @Test
    fun `clearing application preferences resets panels but not account preferences`() {
        val root = Files.createTempDirectory("askimo-panel-reset")

        AskimoHome.withTestBase(root).use {
            PanelLayoutPreferences.setProjectSidePanelWidth(510)
            PanelLayoutPreferences.setAgentWorkspacePanelExpanded(false)
            ApplicationPreferences.markOnboardingCompleted()
            AccountPreferences.device().setHardwareAccelerationEnabled(false)

            ApplicationPreferences.clearAll()

            assertEquals(400, PanelLayoutPreferences.getProjectSidePanelWidth())
            assertTrue(PanelLayoutPreferences.getAgentWorkspacePanelExpanded())
            assertFalse(ApplicationPreferences.isOnboardingCompleted())
            assertFalse(AccountPreferences.device().getHardwareAccelerationEnabled())
            assertTrue(load(AskimoHome.base().resolve("prefs/app.properties")).isEmpty)
        }
    }

    @Test
    fun `panel preferences follow the active Askimo home`() {
        val first = Files.createTempDirectory("askimo-panel-home-first")
        val second = Files.createTempDirectory("askimo-panel-home-second")

        AskimoHome.withTestBase(first).use { PanelLayoutPreferences.setSkillsSidePanelWidth(375) }
        AskimoHome.withTestBase(second).use {
            assertEquals(300, PanelLayoutPreferences.getSkillsSidePanelWidth())
            PanelLayoutPreferences.setSkillsSidePanelWidth(425)
        }
        AskimoHome.withTestBase(first).use { assertEquals(375, PanelLayoutPreferences.getSkillsSidePanelWidth()) }
        AskimoHome.withTestBase(second).use { assertEquals(425, PanelLayoutPreferences.getSkillsSidePanelWidth()) }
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
    fun `star prompt requires seven elapsed days and twenty messages`() {
        val root = Files.createTempDirectory("askimo-star-prompt-prefs")

        AskimoHome.withTestBase(root).use {
            val prefs = AccountPreferences.device()
            val file = AskimoHome.base().resolve("prefs/accounts/__device__.properties")
            fun seedFirstUse(value: String) {
                Files.createDirectories(file.parent)
                file.outputStream().use { output ->
                    Properties().apply { setProperty("star.first_use_date", value) }.store(output, null)
                }
            }

            assertFalse(prefs.shouldShowStarPrompt(20))
            seedFirstUse("invalid")
            assertFalse(prefs.shouldShowStarPrompt(20))
            seedFirstUse(LocalDateTime.now().minusDays(7).plusMinutes(10).toString())
            assertFalse(prefs.shouldShowStarPrompt(20))

            val firstUse = LocalDateTime.now().minusDays(7).minusMinutes(1).toString()
            seedFirstUse(firstUse)
            prefs.recordFirstUseIfNeeded()
            assertEquals(firstUse, load(file).getProperty("star.first_use_date"))
            assertFalse(prefs.shouldShowStarPrompt(19))
            assertTrue(prefs.shouldShowStarPrompt(20))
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
