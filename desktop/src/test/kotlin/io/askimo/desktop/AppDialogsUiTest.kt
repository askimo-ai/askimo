/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.i18n.LocalizationManager
import io.askimo.desktop.project.ProjectsViewModel
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.session.SessionManager
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.session.command.DeleteSessionFromProjectCommand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

/** Pins the dialogs and view fallbacks extracted from [app] and [mainContent]. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AppDialogsUiTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    private fun themed(content: @Composable () -> Unit): @Composable () -> Unit = {
        askimoTheme(lightColorScheme(), FontSettings()) { content() }
    }

    @Test
    fun `confirming cache invalidation hides the prompt, invalidates, then acknowledges`() = runComposeUiTest {
        val events = mutableListOf<String>()
        var isConfirmVisible by mutableStateOf(true)
        var isDoneVisible by mutableStateOf(false)
        setContent(
            themed {
                invalidateCacheDialogs(
                    isConfirmVisible = isConfirmVisible,
                    isDoneVisible = isDoneVisible,
                    onConfirmVisibleChange = {
                        events += "confirm=$it"
                        isConfirmVisible = it
                    },
                    onDoneVisibleChange = {
                        events += "done=$it"
                        isDoneVisible = it
                    },
                    onInvalidate = { events += "invalidate" },
                )
            },
        )

        onNodeWithText(text("menu.invalidate.caches.title")).assertExists()
        onNodeWithText(text("action.yes")).performClick()
        waitForIdle()

        assertEquals(listOf("confirm=false", "invalidate", "done=true"), events)
        onNodeWithText(text("menu.invalidate.caches.title")).assertDoesNotExist()
        onNodeWithText(text("menu.invalidate.caches.success.title")).assertExists()

        onNodeWithText(text("action.ok")).performClick()
        waitForIdle()
        onNodeWithText(text("menu.invalidate.caches.success.title")).assertDoesNotExist()
    }

    @Test
    fun `cancelling clear preferences does not clear anything`() = runComposeUiTest {
        var isCleared = false
        var isConfirmVisible by mutableStateOf(true)
        setContent(
            themed {
                clearPreferencesDialogs(
                    isConfirmVisible = isConfirmVisible,
                    isDoneVisible = false,
                    onConfirmVisibleChange = { isConfirmVisible = it },
                    onDoneVisibleChange = {},
                    onClear = { isCleared = true },
                )
            },
        )

        onNodeWithText(text("menu.clear.preferences.title")).assertExists()
        onNodeWithText(text("action.cancel")).performClick()
        waitForIdle()

        assertEquals(false, isCleared)
        onNodeWithText(text("menu.clear.preferences.title")).assertDoesNotExist()
    }

    @Test
    fun `import backup confirmation routes yes and cancel`() = runComposeUiTest {
        val events = mutableListOf<String>()
        setContent(
            themed {
                importBackupConfirmDialog(isVisible = true, onConfirm = { events += "confirm" }, onCancel = { events += "cancel" })
            },
        )

        onNodeWithText(text("backup.import.confirm.title")).assertExists()
        onNodeWithText(text("action.yes")).performClick()
        onNodeWithText(text("action.cancel")).performClick()
        assertEquals(listOf("confirm", "cancel"), events)
    }

    @Test
    fun `provider setup offers cloud, local and skip and shows the local AI failure`() = runComposeUiTest {
        val events = mutableListOf<String>()
        setContent(
            themed {
                providerSetupDialog(
                    isVisible = true,
                    localAiFailureMessage = "Unsupported platform",
                    onDismiss = { events += "skip" },
                    onUseCloudProvider = { events += "cloud" },
                    onUseLocalAi = { events += "local" },
                )
            },
        )

        onNodeWithText("Unsupported platform").assertExists()
        onNodeWithText(text("provider.setup.required.button")).performClick()
        onNodeWithText(text("provider.setup.required.use_local_ai")).performClick()
        onNodeWithText(text("provider.setup.required.skip")).performClick()
        assertEquals(listOf("cloud", "local", "skip"), events)
    }

    @Test
    fun `hidden dialogs render nothing`() = runComposeUiTest {
        setContent(
            themed {
                providerSetupDialog(isVisible = false, localAiFailureMessage = null, onDismiss = {}, onUseCloudProvider = {}, onUseLocalAi = {})
                vrrHintDialog(isVisible = false, onDisableHardwareAcceleration = {}, onKeep = {})
                importBackupConfirmDialog(isVisible = false, onConfirm = {}, onCancel = {})
            },
        )

        onNodeWithText(text("provider.setup.required.title")).assertDoesNotExist()
        onNodeWithText(text("settings.hardware.acceleration.vrr.hint.title")).assertDoesNotExist()
        onNodeWithText(text("backup.import.confirm.title")).assertDoesNotExist()
    }

    @Test
    fun `vrr hint routes disable and keep`() = runComposeUiTest {
        val events = mutableListOf<String>()
        setContent(
            themed {
                vrrHintDialog(isVisible = true, onDisableHardwareAcceleration = { events += "disable" }, onKeep = { events += "keep" })
            },
        )

        onNodeWithText(text("settings.hardware.acceleration.vrr.hint.disable")).performClick()
        onNodeWithText(text("settings.hardware.acceleration.vrr.hint.keep")).performClick()
        assertEquals(listOf("disable", "keep"), events)
    }

    @Test
    fun `file overwrite dialog shows the pending path and routes its buttons`() = runComposeUiTest {
        val events = mutableListOf<String>()
        setContent(
            themed {
                fileOverwriteDialog(path = "/tmp/chat.md", onCancel = { events += "cancel" }, onConfirm = { events += "overwrite" })
            },
        )

        onNodeWithText("/tmp/chat.md").assertExists()
        onNodeWithText(text("file.overwrite.confirm")).performClick()
        onNodeWithText(text("action.cancel")).performClick()
        assertEquals(listOf("overwrite", "cancel"), events)
    }

    @Test
    fun `project detail explains a missing selection or a missing project`() = runComposeUiTest {
        var selectedProjectId by mutableStateOf<String?>(null)
        setContent(
            themed {
                projectDetailContent(
                    selectedProjectId = selectedProjectId,
                    projectsViewModel = mock<ProjectsViewModel>(),
                    sessionsViewModel = mock<SessionsViewModel>(),
                    sessionManager = mock<SessionManager>(),
                    deleteSessionCommand = mock<DeleteSessionFromProjectCommand>(),
                    onResumeSession = {},
                    onNavigateToChat = {},
                    onNavigateToSessions = {},
                    onNavigateToProjects = {},
                    onEditProject = {},
                    onNavigateToMcpSettings = {},
                    onNavigateToAiProviderSettings = {},
                )
            },
        )

        onNodeWithText(text("project.not.selected")).assertExists()

        selectedProjectId = "deleted-project"
        waitForIdle()
        onNodeWithText(text("project.not.found")).assertExists()
        onNodeWithText(text("project.not.selected")).assertDoesNotExist()
    }

    @Test
    fun `resource collection views explain missing state`() = runComposeUiTest {
        setContent(
            themed {
                resourceCollectionsContent(resourceCollectionsViewModel = null, onSelectCollection = {}, onNavigateToAiProviderSettings = {})
                resourceCollectionDetailContent(selectedCollectionId = null, onNavigateBackFromCollection = {}, onNavigateToAiProviderSettings = {})
                bookmarksContent(bookmarksViewModel = null, onResumeSession = {})
            },
        )

        onNodeWithText("Resource Collections ViewModel not initialized").assertExists()
        onNodeWithText(text("resourcecollections.error.not.found")).assertExists()
    }

    @Test
    fun `divider drags build on the latest fraction without waiting for recomposition`() = runComposeUiTest {
        // Plain (non-state) storage: the parent never recomposes, so only the getter can supply updates.
        var fraction = 0.3f
        val reported = mutableListOf<Float>()
        setContent(
            themed {
                Box(Modifier.size(width = 20.dp, height = 400.dp)) {
                    Box(Modifier.fillMaxHeight()) {
                        sidebarResizeDivider(
                            shellWidthPx = { 1000 },
                            widthFraction = { fraction },
                            onWidthFractionChange = {
                                fraction = it
                                reported += it
                            },
                        )
                    }
                }
            },
        )

        onNodeWithTag(SIDEBAR_RESIZE_DIVIDER_TAG).performMouseInput {
            press()
            repeat(6) { moveBy(Offset(20f, 0f)) }
            release()
        }
        waitForIdle()

        assertTrue(reported.size > 1, "expected several drag updates, got $reported")
        assertTrue(reported.zipWithNext().all { (a, b) -> b > a }, "fraction must keep growing: $reported")
        assertTrue(fraction > 0.3f)
    }

    @Test
    fun `divider ignores drags before the shell is measured`() = runComposeUiTest {
        val reported = mutableListOf<Float>()
        setContent(
            themed {
                Box(Modifier.size(width = 20.dp, height = 400.dp)) {
                    sidebarResizeDivider(shellWidthPx = { 0 }, widthFraction = { 0.3f }, onWidthFractionChange = { reported += it })
                }
            },
        )

        onNodeWithTag(SIDEBAR_RESIZE_DIVIDER_TAG).performMouseInput {
            press()
            repeat(4) { moveBy(Offset(20f, 0f)) }
            release()
        }
        waitForIdle()

        assertEquals(emptyList<Float>(), reported)
    }
}
