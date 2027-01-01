/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/**
 * Dialog for adding reference materials (folders/files/URLs) to a Project or Resource
 * Collection. Container-agnostic: it only builds a list of [KnowledgeSourceItem]s and
 * hands them back via [onAdd] — persisting and re-indexing is up to the caller.
 */
@Composable
fun addReferenceMaterialDialog(
    onDismiss: () -> Unit,
    onAdd: (List<KnowledgeSourceItem>) -> Unit,
) {
    var knowledgeSources by remember { mutableStateOf<List<KnowledgeSourceItem>>(emptyList()) }

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 650.dp,
        title = {
            Text(
                text = stringResource("projects.sources.add.dialog.title"),
            )
        },
        content = {
            Text(
                text = stringResource("projects.sources.add.dialog.description"),
                style = AppTextStyles.bodySecondary,
            )

            addKnowledgeSourceMenu(
                label = stringResource("projects.sources.add.button"),
                onAdd = { newSources -> knowledgeSources = knowledgeSources + newSources },
            )

            if (knowledgeSources.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    knowledgeSources.forEach { source ->
                        knowledgeSourceRow(
                            source = source,
                            onRemove = {
                                knowledgeSources = knowledgeSources.filter { it.id != source.id }
                            },
                        )
                    }
                }
            }
        },
        actions = {
            secondaryButton(
                onClick = onDismiss,
            ) {
                Text(stringResource("project.new.dialog.button.cancel"))
            }

            Spacer(modifier = Modifier.width(Spacing.small))

            primaryButton(
                onClick = {
                    if (knowledgeSources.isNotEmpty()) {
                        onAdd(knowledgeSources)
                        onDismiss()
                    }
                },
                enabled = knowledgeSources.isNotEmpty(),
            ) {
                Text(stringResource("projects.sources.add.dialog.button.add"))
            }
        },
    )
}
