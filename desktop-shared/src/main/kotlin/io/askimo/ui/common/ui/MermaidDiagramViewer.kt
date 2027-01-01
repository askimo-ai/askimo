/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.message.rememberCopyFeedback
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image as SkiaImage

private val log = currentFileLogger()

/**
 * The rendered [diagram] with its toolbar: copy the diagram's code, download the image, zoom, and, inline only
 * ([onFullScreen] set), open it full screen.
 */
@Composable
internal fun diagramViewer(
    imageData: ByteArray,
    diagram: String,
    zoomScale: MermaidZoomScale,
    zoomLevel: Float,
    onZoomChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onFullScreen: (() -> Unit)? = null,
) {
    val clipboardManager = LocalClipboardManager.current
    val copyFeedback = rememberCopyFeedback()
    val isInline = onFullScreen != null
    val gap = if (isInline) 8.dp else 16.dp

    Row(modifier = modifier) {
        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            diagramImage(
                imageData = imageData,
                zoomLevel = zoomLevel,
                modifier = Modifier.fillMaxSize(),
            )

            if (copyFeedback.isVisible) {
                Text(
                    text = stringResource("mermaid.feedback.copied"),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small,
                        )
                        .padding(horizontal = Spacing.large, vertical = Spacing.small),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = AppTextStyles.groupTitle,
                )
            }
        }

        Column(
            modifier = Modifier
                .padding(start = if (isInline) Spacing.small else Spacing.large)
                .width(if (isInline) 48.dp else 56.dp),
            verticalArrangement = if (isInline) Arrangement.Top else Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (onFullScreen != null) {
                diagramToolbarButton(Icons.Default.Fullscreen, stringResource("mermaid.button.expand"), isInline, onFullScreen)
                Spacer(modifier = Modifier.height(Spacing.small))
            }
            diagramToolbarButton(Icons.Default.ContentCopy, stringResource("mermaid.button.copy.code"), isInline) {
                clipboardManager.setText(AnnotatedString(diagram))
                copyFeedback.show()
            }
            Spacer(modifier = Modifier.height(gap))
            diagramToolbarButton(Icons.Default.Download, stringResource("mermaid.button.download"), isInline) {
                downloadDiagramAsPng(imageData)
            }
            Spacer(modifier = Modifier.height(gap))
            diagramToolbarButton(Icons.Default.Add, stringResource("mermaid.button.zoom.in"), isInline) {
                onZoomChange(zoomScale.zoomIn(zoomLevel))
            }
            Spacer(modifier = Modifier.height(gap))
            diagramToolbarButton(Icons.Default.Refresh, stringResource("mermaid.button.reset.zoom"), isInline) {
                onZoomChange(MERMAID_RESET_ZOOM)
            }
            Spacer(modifier = Modifier.height(gap))
            diagramToolbarButton(Icons.Default.Remove, stringResource("mermaid.button.zoom.out"), isInline) {
                onZoomChange(zoomScale.zoomOut(zoomLevel))
            }
        }
    }
}

/** A toolbar button with [label] as its tooltip and content description; larger in the full-screen window. */
@Composable
private fun diagramToolbarButton(icon: ImageVector, label: String, isInline: Boolean, onClick: () -> Unit) {
    themedTooltip(text = label, placement = TooltipPlacement.LEFT) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(if (isInline) 32.dp else 48.dp)
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(icon, label, modifier = if (isInline) Modifier else Modifier.size(32.dp))
        }
    }
}

/**
 * Composable that renders PNG image data with zoom support and scrolling for large images.
 */
@Composable
private fun diagramImage(
    imageData: ByteArray,
    zoomLevel: Float,
    modifier: Modifier = Modifier,
) {
    val imageBitmap = remember(imageData) {
        try {
            SkiaImage.makeFromEncoded(imageData).toComposeImageBitmap()
        } catch (_: Exception) {
            null
        }
    }

    val verticalScrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    if (imageBitmap != null) {
        val scaledWidth = (imageBitmap.width * zoomLevel).dp
        val scaledHeight = (imageBitmap.height * zoomLevel).dp

        Box(modifier = modifier) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScrollState)
                    .horizontalScroll(horizontalScrollState)
                    .padding(end = Spacing.medium, bottom = Spacing.medium)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            coroutineScope.launch {
                                val newHorizontalScroll = (horizontalScrollState.value - dragAmount.x).coerceIn(
                                    0f,
                                    horizontalScrollState.maxValue.toFloat(),
                                )
                                val newVerticalScroll = (verticalScrollState.value - dragAmount.y).coerceIn(
                                    0f,
                                    verticalScrollState.maxValue.toFloat(),
                                )
                                horizontalScrollState.scrollTo(newHorizontalScroll.toInt())
                                verticalScrollState.scrollTo(newVerticalScroll.toInt())
                            }
                        }
                    },
            ) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Mermaid Diagram",
                    modifier = Modifier
                        .width(scaledWidth)
                        .height(scaledHeight),
                )
            }

            VerticalScrollbar(
                modifier = Modifier.align(Alignment.CenterEnd),
                adapter = rememberScrollbarAdapter(verticalScrollState),
                style = AppComponents.scrollbarStyle(),
            )

            HorizontalScrollbar(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                adapter = rememberScrollbarAdapter(horizontalScrollState),
                style = AppComponents.scrollbarStyle(),
            )
        }
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = stringResource("mermaid.error.failed.load.image"),
                style = AppTextStyles.errorText,
            )
        }
    }
}

/**
 * Full-screen window showing the diagram larger, with its own zoom.
 */
@Composable
internal fun fullScreenDiagramDialog(
    imageData: ByteArray,
    diagram: String,
    onDismiss: () -> Unit,
) {
    var zoomLevel by remember { mutableFloatStateOf(MERMAID_INITIAL_ZOOM) }

    Window(
        onCloseRequest = onDismiss,
        state = rememberWindowState(
            width = 1200.dp,
            height = 800.dp,
            position = WindowPosition(Alignment.Center),
        ),
        title = "Diagram Viewer",
        resizable = true,
        alwaysOnTop = true, // Makes it modal-like
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            diagramViewer(
                imageData = imageData,
                diagram = diagram,
                zoomScale = MermaidZoomScale.FULL_SCREEN,
                zoomLevel = zoomLevel,
                onZoomChange = { zoomLevel = it },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Spacing.large),
            )
        }
    }
}

/**
 * Shows a file chooser dialog and saves the image data as PNG.
 */
private fun downloadDiagramAsPng(imageData: ByteArray) {
    runBlocking {
        val file = FileDialogUtils.pickSavePath(
            suggestedName = "mermaid-diagram",
            extension = "png",
            title = "Save Diagram",
        )
        if (file != null) {
            try {
                file.writeBytes(imageData)
                log.debug("Diagram saved to: {}", file.absolutePath)
            } catch (e: Exception) {
                log.error("Failed to save diagram", e)
            }
        }
    }
}
