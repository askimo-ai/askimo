/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/**
 * A single labeled group of templates to show as a filter chip/category in
 * [mcpServerCatalogDialog] — e.g. "Popular", "Dev Tools", or "Organization".
 *
 * The dialog itself has no knowledge of where templates come from (a built-in
 * registry, a server-curated catalog, etc.) — each caller composes whatever
 * [McpTemplateSection]s make sense for its edition.
 */
data class McpTemplateSection(
    val label: String,
    val templates: List<McpServerDefinition>,
)

/**
 * Two-panel dialog for picking an MCP server from a caller-supplied catalog, or opting
 * for manual setup.
 *
 * This component is source-agnostic: it only renders whatever [sections] it's given.
 * Callers decide what templates exist and how they're grouped (e.g. the OSS client
 * groups its built-in [io.askimo.core.mcp.McpServerTemplateRegistry]; the Team client
 * additionally supplies an "Organization" section from its own org MCP catalog).
 *
 * @param sections          Labeled template groups. An implicit "All" chip (the union of
 *                           every section, de-duplicated by [McpServerDefinition.id]) is
 *                           always shown first.
 * @param onSelectTemplate  Called with a pre-filled [McpServerDefinition] when the user picks a catalog entry.
 * @param onManualSetup     Called when the user wants to configure a server from scratch.
 *                          Pass `null` to hide the "Manual setup" action entirely.
 * @param onDismiss         Called when the dialog is closed without a selection.
 */
@Composable
fun mcpServerCatalogDialog(
    sections: List<McpTemplateSection>,
    onSelectTemplate: (McpServerDefinition) -> Unit,
    onManualSetup: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    val allTemplates = remember(sections) {
        sections.flatMap { it.templates }.distinctBy { it.id }
    }

    val categories = remember(sections) {
        listOf("All") + sections.filter { it.templates.isNotEmpty() }.map { it.label }
    }

    val templatesByCategory = remember(sections) {
        sections.associate { it.label to it.templates }
    }

    // Fallback provenance when a template has no [McpServerDefinition.author] — keyed by
    // the first section it appears in. Only meaningful for source sections (e.g.
    // "Organization"), not category groupings like "Popular"/"Dev Tools".
    val templateSectionLabel = remember(sections) {
        val map = mutableMapOf<String, String>()
        sections.forEach { section -> section.templates.forEach { t -> map.putIfAbsent(t.id, section.label) } }
        map
    }

    val visibleTemplates = remember(searchQuery, selectedCategory, allTemplates, templatesByCategory) {
        val byCategory = if (selectedCategory == "All") {
            allTemplates
        } else {
            templatesByCategory[selectedCategory] ?: emptyList()
        }
        if (searchQuery.isBlank()) {
            byCategory
        } else {
            val q = searchQuery.trim().lowercase()
            byCategory.filter {
                it.name.lowercase().contains(q) ||
                    it.description.lowercase().contains(q) ||
                    it.tags.any { t -> t.contains(q) }
            }
        }
    }

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 800.dp,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(
                    text = stringResource("mcp.catalog.dialog.title"),
                    style = AppTextStyles.pageTitle,
                )
                Text(
                    text = stringResource("mcp.catalog.dialog.description"),
                    style = AppTextStyles.bodySecondary,
                )
            }
        },
        stickyHeader = {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource("mcp.catalog.search.placeholder")) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                modifier = Modifier.selectableGroup(),
            ) {
                // "All" (index 0) stays neutral; sections take hues by position so every chip
                // in the row is distinct, even when a client prepends its own section.
                categories.forEachIndexed { index, cat ->
                    AppComponents.filterChip(
                        label = cat,
                        selected = cat == selectedCategory,
                        onClick = { selectedCategory = cat },
                        hue = if (index == 0) null else AppColors.CategoricalHue.at(index - 1),
                    )
                }
            }
        },
        actions = {
            secondaryButton(
                onClick = onDismiss,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(stringResource("mcp.catalog.action.cancel"))
            }

            Spacer(Modifier.weight(1f))

            if (onManualSetup != null) {
                secondaryButton(
                    onClick = onManualSetup,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(Spacing.small))
                    Text(stringResource("mcp.catalog.action.manual"))
                }
            }
        },
    ) {
        // ── Template grid ─────────────────────────────────────────────────────
        if (visibleTemplates.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource("mcp.catalog.search.empty"),
                    style = AppTextStyles.bodySecondary,
                )
            }
        } else {
            // Two-column layout
            visibleTemplates.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    row.forEach { template ->
                        mcpTemplateCatalogCard(
                            template = template,
                            // Prefer the real author; categories aren't sources, so only fall
                            // back to the section label (e.g. "Organization") when there's no
                            // author and more than one section is shown.
                            sourceLabel = template.author
                                ?: if (sections.size > 1) templateSectionLabel[template.id] else null,
                            modifier = Modifier.weight(1f),
                            onSelect = { onSelectTemplate(template) },
                        )
                    }
                    // Pad the last row if odd number of cards
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun mcpTemplateCatalogCard(
    template: McpServerDefinition,
    sourceLabel: String?,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit,
) {
    val isPopular = "popular" in template.tags

    Card(
        modifier = modifier,
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = template.name,
                    style = AppTextStyles.itemTitle,
                    modifier = Modifier.weight(1f),
                )
                if (isPopular) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = stringResource("mcp.catalog.category.popular"),
                        tint = AppTextStyles.secondaryContent,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            Text(
                text = template.description,
                style = AppTextStyles.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )

            if (sourceLabel != null) {
                Text(
                    text = stringResource("mcp.catalog.card.source", sourceLabel),
                    style = AppTextStyles.hint,
                )
            }

            val credentialLabel = if (template.parameters.isNotEmpty()) {
                stringResource("mcp.catalog.card.credentials.required", template.parameters.count { it.required }.toString())
            } else {
                stringResource("mcp.catalog.card.no.credentials")
            }
            Text(
                text = credentialLabel,
                style = AppTextStyles.hint,
            )

            Spacer(Modifier.height(Spacing.micro))

            primaryButton(
                onClick = onSelect,
                modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(stringResource("mcp.catalog.card.configure"))
            }
        }
    }
}
