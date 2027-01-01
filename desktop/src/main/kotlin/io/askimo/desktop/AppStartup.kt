/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.askimo.core.analytics.Analytics
import io.askimo.core.chat.service.PhraseHabitRefreshService
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.providers.local.LocalAIProcessManager
import io.askimo.desktop.shell.footerBar
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.preferences.AccountPreferences
import io.askimo.ui.common.workspace.WorkspaceStateStore
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.MainWindowCommand
import io.askimo.ui.shell.view.agentWindow
import io.askimo.ui.shell.view.agentWindowDockMenu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image
import org.koin.core.context.GlobalContext.get
import kotlin.time.Clock

private val log = currentFileLogger()

internal const val SUN_UI_SCALE_PROPERTY = "sun.java2d.uiScale"
internal const val SKIKO_UI_SCALE_PROPERTY = "skiko.uiScale"
internal const val SUN_UI_SCALE_ENABLED_PROPERTY = "sun.java2d.uiScale.enabled"

/**
 * System properties to set for an explicit (JVM flag) or saved UI scale, keeping Java2D and
 * Skiko in sync without overriding a flag the user passed. Empty when no scale is configured.
 */
internal fun configuredUiScaleProperties(explicitSun: Float?, explicitSkiko: Float?, savedScale: Float?): Map<String, String> {
    val effectiveScale = explicitSun ?: explicitSkiko ?: savedScale ?: return emptyMap()
    val scaleText = effectiveScale.toString()
    return buildMap {
        if (explicitSun == null) put(SUN_UI_SCALE_PROPERTY, scaleText)
        if (explicitSkiko == null) put(SKIKO_UI_SCALE_PROPERTY, scaleText)
        put(SUN_UI_SCALE_ENABLED_PROPERTY, "true")
    }
}

internal fun uiScaleSource(explicitSun: Float?, explicitSkiko: Float?): String = if (explicitSun != null || explicitSkiko != null) "jvm" else "preferences"

/** System properties for a Linux auto-detected scale; empty when the platform default (1.0) applies. */
internal fun linuxUiScaleProperties(scale: Float): Map<String, String> {
    if (scale == 1.0f) return emptyMap()
    val scaleText = scale.toString()
    return mapOf(SUN_UI_SCALE_PROPERTY to scaleText, SKIKO_UI_SCALE_PROPERTY to scaleText)
}

/**
 * UI scale is user-controlled via preferences.
 * Explicit JVM flags (-Dsun.java2d.uiScale, -Dskiko.uiScale) take precedence; otherwise fall
 * back to the saved user preference, then the Linux HiDPI auto-detector.
 * Must run before AWT and Skiko initialize.
 */
internal fun configureUiScale() {
    val explicitSun = System.getProperty(SUN_UI_SCALE_PROPERTY)?.toFloatOrNull()
    val explicitSkiko = System.getProperty(SKIKO_UI_SCALE_PROPERTY)?.toFloatOrNull()
    val savedScale = AccountPreferences.device().getUiScale()
    val effectiveScale = explicitSun ?: explicitSkiko ?: savedScale

    log.info(
        "UI scale startup: os='{}', sun='{}', skiko='{}', saved='{}', effective='{}'",
        System.getProperty("os.name"),
        explicitSun,
        explicitSkiko,
        savedScale,
        effectiveScale,
    )

    if (effectiveScale != null) {
        configuredUiScaleProperties(explicitSun, explicitSkiko, savedScale).forEach(System::setProperty)
        log.info("UI scale: {} (source={})", effectiveScale.toString(), uiScaleSource(explicitSun, explicitSkiko))
    } else if (System.getProperty("os.name")?.contains("Linux", ignoreCase = true) == true) {
        applyLinuxAutoDetectedUiScale()
    }
}

/** No user preference or JVM flag set — auto-detect from environment/DRM on Linux. */
private fun applyLinuxAutoDetectedUiScale() {
    val decision = LinuxUiScaleResolver.resolve()
    log.info(
        "UI scale: no explicit/saved scale, linux resolver scale='{}', source='{}'",
        decision.scale,
        decision.source,
    )
    val properties = linuxUiScaleProperties(decision.scale)
    if (properties.isNotEmpty()) {
        properties.forEach(System::setProperty)
        log.info("Linux HiDPI auto-detected: scale={} (source={})", decision.scale.toString(), decision.source)
    } else {
        log.info("Linux HiDPI: no scale hint detected (source={}); using platform default", decision.source)
    }
}

/**
 * Apply software rendering flags BEFORE any Compose/Skia initialisation.
 * These properties have no effect once the JVM has started, so they must be
 * set here. When hardware acceleration is disabled (user opted out, e.g. to
 * fix VRR/G-Sync frame-rate conflicts on Windows) we force Skiko's software
 * rasteriser and disable Java2D hardware pipelines.
 */
internal fun applyRenderingPreference() {
    if (!AccountPreferences.device().getHardwareAccelerationEnabled()) {
        System.setProperty("skiko.renderApi", "SOFTWARE")
        System.setProperty("sun.java2d.d3d", "false")
        System.setProperty("sun.java2d.opengl", "false")
        log.info("Hardware acceleration disabled — running in software rendering mode")
    }
}

/**
 * Kick off background "typing habit" extraction for the default profile so cross-session
 * phrase suggestions are available without requiring an explicit UI trigger. Requires Koin.
 */
internal fun startPhraseHabitRefresh() {
    runCatching {
        val koin = get()
        val profileId = koin.get<DatabaseManager>().getUserProfileRepository().getProfile().id
        koin.get<PhraseHabitRefreshService>().start(profileId)
    }.onFailure { e -> log.warn("Failed to start PhraseHabitRefreshService: ${e.message ?: e.javaClass.simpleName}") }
}

internal fun loadAppIcon(): BitmapPainter = BitmapPainter(
    Image.makeFromEncoded(
        object {}.javaClass.getResourceAsStream("/images/askimo_512.png")?.readBytes()
            ?: error("Icon not found"),
    ).toComposeImageBitmap(),
)

/**
 * Single source of truth for "what happens when Askimo quits" — used by both the
 * window close button (onCloseRequest) and the in-app Quit confirmation dialog.
 */
internal fun performAppExit(exitScope: CoroutineScope, exitApplication: () -> Unit) {
    val messageCount = runCatching {
        val t = AppContext.getInstance().telemetry
        t.usageRepository.countByPeriod(t.sessionStart, Clock.System.now())
    }.getOrDefault(0)
    Analytics.trackSessionEnd(messageCount)
    Analytics.shutdown()
    // Stops the reverse-proxy HTTP listener and kills any resident llama-server child
    // process(es) — without this, quitting left llama-server running as an orphaned
    // process. Uses the suspend stopProxy() on a background dispatcher, not the blocking
    // LocalAIProcessManager.shutdown() — this callback runs on the Compose UI
    // dispatcher, which a suspended loadModel() health-check may need to resume on to
    // release its slot mutex; blocking it here would deadlock app quit.
    exitScope.launch(Dispatchers.IO) {
        try {
            LocalAIProcessManager.stopProxy()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("stopProxy() failed while quitting; exiting anyway", e)
        } finally {
            WorkspaceStateStore.flushShared()
            exitApplication()
        }
    }
}

/** The secondary Agent windows and the Dock menu entry that opens new ones. */
@Composable
internal fun agentWindows(agentWindowController: AgentWindowController, icon: Painter) {
    agentWindowController.windows.forEachIndexed { index, entry ->
        key(entry.id) {
            agentWindow(
                entry = entry,
                controller = agentWindowController,
                index = index,
                icon = icon,
                footer = {
                    footerBar(
                        mode = AppMode.AGENT,
                        onShowUpdateDetails = { agentWindowController.runInMain(MainWindowCommand.SHOW_UPDATE_DETAILS) },
                        onAddProvider = { agentWindowController.runInMain(MainWindowCommand.ADD_PROVIDER) },
                    )
                },
            )
        }
    }
    agentWindowDockMenu(agentWindowController)
}
