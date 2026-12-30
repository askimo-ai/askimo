/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.askimo.core.navigation.CodeLocation
import io.askimo.ui.agent.navigation.model.DefinitionChooser
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import java.nio.file.Path
import kotlin.math.roundToInt

/** Where the chooser opens when the caret position is unknown, from the top-left of its area. */
private val FALLBACK_ANCHOR_OFFSET = 48.dp

/**
 * The declarations Go to Definition found for [chooser], as a menu at the caret. Fills its parent,
 * which should cover the editor, and positions the menu from the caret's window position.
 */
@Composable
internal fun definitionChooserPopup(
    chooser: DefinitionChooser,
    root: Path,
    onSelect: (CodeLocation) -> Unit,
    onDismiss: () -> Unit,
) {
    var origin by remember { mutableStateOf<Offset?>(null) }
    val fallback = with(LocalDensity.current) { FALLBACK_ANCHOR_OFFSET.roundToPx() }
    Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val areaOrigin = origin
        if (areaOrigin != null) {
            val anchor = chooser.anchorInWindow
            val position = if (anchor != null) {
                IntOffset(anchor.x - areaOrigin.x.roundToInt(), anchor.y - areaOrigin.y.roundToInt())
            } else {
                IntOffset(fallback, fallback)
            }
            Box(modifier = Modifier.offset { position }.size(0.dp)) {
                AppComponents.dropdownMenu(
                    expanded = true,
                    onDismissRequest = onDismiss,
                    modifier = Modifier.testTag("definition-chooser"),
                ) {
                    Text(
                        text = stringResource("agents.usages.chooser.title", chooser.symbol),
                        style = AppTextStyles.caption,
                        color = AppColors.tertiaryIconColor(),
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = Spacing.extraSmall),
                    )
                    chooser.candidates.forEach { location ->
                        val relativePath = if (location.file.startsWith(root)) {
                            root.relativize(location.file).joinToString("/")
                        } else {
                            location.file.toString()
                        }
                        AppComponents.menuItem(
                            text = { definitionCandidate(relativePath, location) },
                            onClick = { onSelect(location) },
                            colors = AppColors.menuItemColors(),
                            modifier = Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .testTag("definition-candidate:$relativePath:${location.match.line}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun definitionCandidate(relativePath: String, location: CodeLocation) {
    val name = relativePath.substringAfterLast('/')
    val folder = relativePath.substringBeforeLast('/', missingDelimiterValue = "")
    Row(
        modifier = Modifier.widthIn(max = 560.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        fileTypeIcon(fileName = name, size = 14.dp)
        Text(
            text = "$name:${location.match.line}",
            style = AppTextStyles.body,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = location.match.preview.text.trim(),
            style = AppTextStyles.codeStyle(AppTextStyles.caption),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (folder.isNotEmpty()) {
            overflowTooltipText(
                text = folder,
                style = AppTextStyles.caption,
                color = AppColors.tertiaryIconColor(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp),
            )
        }
    }
}
