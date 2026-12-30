/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.navigation.SymbolHint
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** How long the pointer rests before an editor tooltip (Git blame, navigation hint) opens. */
internal const val EDITOR_TOOLTIP_DELAY_MILLIS = 400L

/** The look shared by the editor's hover tooltips. */
@Composable
internal fun editorTooltipSurface(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        shadowElevation = 4.dp,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .padding(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            content = content,
        )
    }
}

/**
 * The ⌘/Ctrl-hover tooltip: what a click on [hint] does and the matching shortcuts, below and
 * to the right of [pointerInWindow], then where the definition is when [definitionPreview] says.
 */
@Composable
internal fun navigationHintTooltip(
    hint: SymbolHint,
    pointerInWindow: IntOffset,
    definitionPreview: DefinitionPreview? = null,
) {
    val click = stringResource("agents.editor.navigation.hint.click", KeyMapManager.modifierScheme.primaryModifierLabel)
    val goToDefinitionShortcut = KeyMapManager.AppShortcut.GO_TO_DEFINITION.getDisplayString()
    val findUsagesShortcut = KeyMapManager.AppShortcut.FIND_USAGES.getDisplayString()
    // Go to Definition on a declaration shows its usages, and without declaration rules it
    // always falls back to usages, so the click is listed with what it really does.
    val rows = when {
        hint.isDeclaration -> listOf("agents.editor.navigation.hint.showUsages" to "$click · $findUsagesShortcut")

        hint.canGoToDefinition -> listOf(
            "agents.editor.navigation.hint.goToDefinition" to "$click · $goToDefinitionShortcut",
            "agents.editor.navigation.hint.findUsages" to findUsagesShortcut,
        )

        else -> listOf("agents.editor.navigation.hint.findUsages" to "$click · $findUsagesShortcut")
    }
    val gap = with(LocalDensity.current) { 16.dp.roundToPx() }
    val positionProvider = remember(pointerInWindow, gap) { PointerTooltipPositionProvider(pointerInWindow, gap) }
    Popup(popupPositionProvider = positionProvider, properties = PopupProperties(focusable = false)) {
        editorTooltipSurface {
            // As wide as the widest line, so the divider doesn't stretch the tooltip.
            Column(
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .testTag("agent-editor-navigation-hint"),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        rows.forEach { (labelKey, _) ->
                            // Without a declaration the click shows usages instead.
                            val isUnavailable = labelKey == "agents.editor.navigation.hint.goToDefinition" &&
                                definitionPreview == DefinitionPreview.None
                            Text(
                                text = stringResource(labelKey),
                                style = AppTextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isUnavailable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        rows.forEach { (_, shortcut) ->
                            Text(text = shortcut, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (hint.canGoToDefinition && !hint.isDeclaration && definitionPreview != null) {
                    definitionPreviewSection(definitionPreview)
                }
            }
        }
    }
}

@Composable
private fun definitionPreviewSection(preview: DefinitionPreview) {
    if (preview == DefinitionPreview.Unknown) return
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    when (preview) {
        DefinitionPreview.Searching -> Text(stringResource("agents.editor.navigation.hint.searching"), style = AppTextStyles.caption, color = secondary)

        DefinitionPreview.None -> Text(stringResource("agents.editor.navigation.hint.noDeclaration"), style = AppTextStyles.caption, color = secondary)

        is DefinitionPreview.Found -> if (preview.locations.size == 1) {
            val match = preview.locations.single().match
            Text(stringResource("agents.editor.navigation.hint.declaredIn", "${preview.relativePath}:${match.line}"), style = AppTextStyles.caption)
            Text(
                text = match.preview.text.trim(),
                style = AppTextStyles.codeStyle(AppTextStyles.caption),
                color = secondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(stringResource("agents.editor.navigation.hint.declarations", preview.locations.size), style = AppTextStyles.caption)
        }

        DefinitionPreview.Unknown -> Unit
    }
}

/** Below-right of the pointer, flipped above it or shifted left when the window is too small. */
private class PointerTooltipPositionProvider(
    private val pointer: IntOffset,
    private val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (pointer.x + gap).coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val below = pointer.y + gap
        val y = if (below + popupContentSize.height <= windowSize.height) {
            below
        } else {
            (pointer.y - gap - popupContentSize.height).coerceAtLeast(0)
        }
        return IntOffset(x, y)
    }
}
