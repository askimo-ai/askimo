/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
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
import io.askimo.core.navigation.CodeSymbol
import io.askimo.core.navigation.SymbolHint
import io.askimo.ui.agent.navigation.DefinitionPreview
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** How long the pointer rests before an editor tooltip (Git blame, navigation hint) opens. */
internal const val EDITOR_TOOLTIP_DELAY_MILLIS = 400L

/**
 * The editor's ⌘/Ctrl-hover state: while the primary modifier is held over a symbol, [hint]
 * is the symbol a ⌘/Ctrl-click would act on, so the editor can underline it and explain the
 * shortcuts. Callers record the window's keyboard modifiers, pointer and key events, then call
 * [update] with a function that maps a window position to the symbol there.
 */
@Stable
internal class EditorNavigationHover {
    var hint: SymbolHint? by mutableStateOf(null)
        private set

    /** The pointer in window coordinates, or null when it is outside the text. */
    var pointerInWindow: Offset? = null
        private set

    private var isModifierDown = false
    private var isButtonDown = false

    // A click or another ⌘ shortcut (⌘C, ⌘S…) hides the hint on its symbol until the pointer
    // moves to another symbol or the modifier is released.
    private var dismissed: CodeSymbol? = null

    // Not read from pointer events: the synthetic moves Compose sends after a layout change carry
    // the modifiers of the last real mouse event, so they would hide the hint as soon as it shows.
    fun onModifiers(modifiers: PointerKeyboardModifiers) {
        setModifierDown(KeyMapManager.modifierScheme.isPrimaryPressed(modifiers))
    }

    fun onPointer(event: PointerEvent, positionInWindow: Offset?) {
        pointerInWindow = if (event.type == PointerEventType.Exit) null else positionInWindow
        val isButtonPressed = event.buttons.areAnyPressed
        if (isButtonPressed && !isButtonDown) dismissed = hint?.symbol
        isButtonDown = isButtonPressed
    }

    fun onKey(event: KeyEvent) {
        if (event.key in KeyMapManager.modifierScheme.primaryModifierKeys) {
            setModifierDown(event.type == KeyEventType.KeyDown)
        } else if (event.type == KeyEventType.KeyDown && isModifierDown) {
            dismissed = hint?.symbol
        }
    }

    fun clear() {
        pointerInWindow = null
        isModifierDown = false
        isButtonDown = false
        dismissed = null
        hint = null
    }

    fun update(symbolAt: (Offset) -> SymbolHint?) {
        val pointer = pointerInWindow
        if (pointer == null || !isModifierDown) {
            dismissed = null
            hint = null
            return
        }
        if (isButtonDown) {
            hint = null
            return
        }
        val next = symbolAt(pointer)
        if (next?.symbol != dismissed) dismissed = null
        hint = next.takeIf { dismissed == null }
    }

    private fun setModifierDown(down: Boolean) {
        if (!down) dismissed = null
        isModifierDown = down
    }
}

/** A horizontal underline from [left] to [right] at [y], in text layout coordinates. */
internal data class EditorUnderlineSegment(val left: Float, val right: Float, val y: Float)

/**
 * Underline segments for the displayed range [start, end) of [layout], one per visual line, so
 * a symbol split by soft wrapping is underlined on both lines. Each line sits [gap] below the
 * baseline, kept above the line bottom.
 */
internal fun editorUnderlineSegments(layout: TextLayoutResult, start: Int, end: Int, gap: Float): List<EditorUnderlineSegment> {
    val length = layout.layoutInput.text.length
    val from = start.coerceIn(0, length)
    val to = end.coerceIn(from, length)
    if (from == to) return emptyList()
    return (layout.getLineForOffset(from)..layout.getLineForOffset(to - 1)).mapNotNull { line ->
        val segmentStart = maxOf(from, layout.getLineStart(line))
        val segmentEnd = minOf(to, layout.getLineEnd(line))
        if (segmentStart >= segmentEnd) {
            null
        } else {
            val first = layout.getBoundingBox(segmentStart)
            val last = layout.getBoundingBox(segmentEnd - 1)
            val y = minOf(layout.getLineBaseline(line) + gap, layout.getLineBottom(line) - 1f)
            EditorUnderlineSegment(minOf(first.left, last.left), maxOf(first.right, last.right), y)
        }
    }
}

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
