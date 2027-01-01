/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import io.askimo.core.logging.currentFileLogger
import io.askimo.tools.chart.MermaidChartData
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

private val log = currentFileLogger()

/**
 * Renders Mermaid diagrams using local Mermaid CLI to generate PNG.
 *
 * This renderer uses the locally installed mermaid-cli to convert Mermaid diagrams
 * to PNG images, ensuring privacy by keeping all data local and working offline.
 */
@Composable
fun mermaidChart(
    data: MermaidChartData,
    modifier: Modifier = Modifier,
    entityId: String? = null,
) {
    val backend = remember { MermaidCliChartBackend() }
    mermaidChart(data, backend, modifier, entityId)
}

@Composable
internal fun mermaidChart(
    data: MermaidChartData,
    backend: MermaidChartBackend,
    modifier: Modifier = Modifier,
    entityId: String? = null,
) {
    val isDarkMode = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // The diagram's background matches the app's surface
    val surfaceColor = MaterialTheme.colorScheme.surface
    val backgroundColor = remember(surfaceColor) {
        mermaidHexColor(surfaceColor.red, surfaceColor.green, surfaceColor.blue)
    }
    val state = rememberMermaidChartState(data, isDarkMode, backgroundColor, entityId, backend)
    // Kept while the chart re-renders, so the diagram comes back at the same zoom and the window reopens
    var zoomLevel by remember { mutableFloatStateOf(MERMAID_INITIAL_ZOOM) }
    var isFullScreenDialogVisible by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        when (state.screen) {
            MermaidChartScreen.CHECKING_CLI -> mermaidProgress("Checking Mermaid CLI...")

            MermaidChartScreen.CLI_SETUP -> mermaidSetupCard(
                backend = backend,
                onRecheck = state::recheckCli,
                modifier = Modifier.fillMaxSize(),
            )

            MermaidChartScreen.RENDERING -> mermaidProgress(stringResource("mermaid.rendering.progress"))

            MermaidChartScreen.ERROR -> mermaidErrorCard(
                error = state.error.orEmpty(),
                diagram = state.attemptedDiagram,
                onRetry = state::retry,
            )

            MermaidChartScreen.DIAGRAM -> state.imageData?.let { image ->
                diagramViewer(
                    imageData = image,
                    diagram = state.renderedDiagram,
                    zoomScale = MermaidZoomScale.INLINE,
                    zoomLevel = zoomLevel,
                    onZoomChange = { zoomLevel = it },
                    modifier = Modifier.fillMaxWidth().wrapContentHeight(),
                    onFullScreen = { isFullScreenDialogVisible = true },
                )
                if (isFullScreenDialogVisible) {
                    fullScreenDiagramDialog(
                        imageData = image,
                        diagram = state.renderedDiagram,
                        onDismiss = { isFullScreenDialogVisible = false },
                    )
                }
            }

            MermaidChartScreen.UNEXPECTED -> mermaidUnexpectedState(state)
        }
    }
}

@Composable
private fun mermaidProgress(message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AppComponents.loadingSpinner()
            Spacer(modifier = Modifier.height(Spacing.large))
            Text(message, style = AppTextStyles.body)
        }
    }
}

@Composable
private fun mermaidUnexpectedState(state: MermaidChartState) {
    log.warn(
        "Unexpected state - CLI: {}, isLoading: {}, error: {}, imageData: {}",
        state.isCliAvailable,
        state.isLoading,
        state.error,
        state.imageData?.size,
    )
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource("mermaid.error.unexpected.state"),
            style = AppTextStyles.body,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
