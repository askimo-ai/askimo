/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.message.CopyFeedbackState
import io.askimo.ui.common.message.rememberCopyFeedback
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** Shown when the CLI rejects the diagram and the AI's fixes failed: the error, Retry and the diagram's code. */
@Composable
internal fun mermaidErrorCard(error: String, diagram: String, onRetry: () -> Unit) {
    var isDiagramCodeVisible by remember { mutableStateOf(false) }
    val copyFeedback = rememberCopyFeedback()
    mermaidOverlayCard(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource("mermaid.error.rendering.title"),
            style = AppTextStyles.sectionTitle,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        Text(
            text = error,
            style = AppTextStyles.caption,
            textAlign = TextAlign.Center,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
        primaryButton(onClick = onRetry) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(Spacing.small))
            Text(stringResource("mermaid.button.retry"))
        }

        linkButton(onClick = { isDiagramCodeVisible = !isDiagramCodeVisible }) {
            Text(
                text = stringResource(if (isDiagramCodeVisible) "mermaid.error.code.hide" else "mermaid.error.code.show"),
                style = AppTextStyles.hint,
            )
        }

        if (isDiagramCodeVisible) {
            mermaidErrorCode(diagram, copyFeedback)
        }
    }
}

/** The failed diagram's code, with a copy button pinned to its top-right corner. */
@Composable
private fun mermaidErrorCode(diagram: String, copyFeedback: CopyFeedbackState) {
    val clipboardManager = LocalClipboardManager.current
    val codeScrollState = rememberScrollState()
    Box(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = diagram,
            style = AppTextStyles.codeStyle(AppTextStyles.hint),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                )
                .verticalScroll(codeScrollState)
                .padding(Spacing.medium),
        )
        IconButton(
            onClick = {
                clipboardManager.setText(AnnotatedString(diagram))
                copyFeedback.show()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(Spacing.extraSmall)
                .size(28.dp)
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                imageVector = if (copyFeedback.isVisible) Icons.Default.Check else Icons.Default.ContentCopy,
                contentDescription = stringResource("mermaid.button.copy.code"),
                modifier = Modifier.size(14.dp),
                tint = if (copyFeedback.isVisible) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/**
 * Compact overlay card shown when Mermaid CLI is not available.
 *
 * Offers a one-click install (when npm is present), a Download Node.js button
 * (when npm is missing), a "Check Again" button, a live install-log panel, and
 * an "Open Guide" TextButton as a fallback for manual installation.
 */
@Composable
internal fun mermaidSetupCard(
    backend: MermaidChartBackend,
    onRecheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberMermaidSetupState(backend)
    val setupLink = stringResource("mermaid.setup.instructions.link")
    mermaidOverlayCard(modifier = modifier) {
        Text(
            text = stringResource("mermaid.setup.required.title"),
            style = AppTextStyles.sectionTitle,
            textAlign = TextAlign.Center,
        )

        if (state.isNpmAvailable == false) {
            Text(
                text = stringResource("mermaid.setup.node.required"),
                style = AppTextStyles.caption,
                textAlign = TextAlign.Center,
            )
        }

        mermaidSetupActions(state, backend, onRecheck)

        if (state.isInstalling) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppComponents.loadingSpinner(size = 16.dp)
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(
                    text = stringResource("mermaid.setup.installing"),
                    style = AppTextStyles.body,
                )
            }
        }

        if (state.hasInstallFailed) {
            Text(
                text = stringResource("mermaid.setup.install.failed"),
                style = AppTextStyles.body,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }

        if (state.installLog.isNotBlank()) {
            mermaidInstallLog(state.installLog)
        }

        // Tertiary fallback — manual install guide
        linkButton(onClick = { backend.openInBrowser(setupLink) }) {
            Text(stringResource("mermaid.setup.button.open.guide"))
        }
    }
}

/** Install (with npm) or Download Node.js (without), then Check Again; stacked so each gets the card's width. */
@Composable
private fun mermaidSetupActions(state: MermaidSetupState, backend: MermaidChartBackend, onRecheck: () -> Unit) {
    val nodeDownloadLink = stringResource("mermaid.setup.node.link")
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        if (state.isNpmAvailable == true) {
            primaryButton(
                onClick = { state.install(onInstalled = onRecheck) },
                enabled = !state.isInstalling,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(stringResource("mermaid.setup.button.install"))
            }
        }

        if (state.isNpmAvailable == false) {
            primaryButton(
                onClick = { backend.openInBrowser(nodeDownloadLink) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource("mermaid.setup.button.download.node"))
            }
        }

        secondaryButton(
            onClick = onRecheck,
            enabled = !state.isInstalling,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(Spacing.small))
            Text(stringResource("mermaid.setup.button.check.again"))
        }
    }
}

/** The npm output, scrolled to its newest line. */
@Composable
private fun mermaidInstallLog(installLog: String) {
    val logScrollState = rememberScrollState()
    LaunchedEffect(installLog) {
        logScrollState.scrollTo(logScrollState.maxValue)
    }
    Text(
        text = installLog,
        style = AppTextStyles.codeStyle(AppTextStyles.caption),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 160.dp)
            .background(
                MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
            )
            .verticalScroll(logScrollState)
            .padding(Spacing.medium),
    )
}

/** A card centered over a scrim, never clipped. */
@Composable
private fun mermaidOverlayCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AppColors.scrimColor(alpha = 0.35f)),
        )
        ElevatedCard(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .padding(Spacing.extraLarge),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                modifier = Modifier.padding(Spacing.extraLarge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                content = content,
            )
        }
    }
}
