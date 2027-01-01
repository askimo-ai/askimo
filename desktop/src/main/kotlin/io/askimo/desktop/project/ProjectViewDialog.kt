/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.runtime.Composable
import io.askimo.core.chat.domain.Project
import io.askimo.desktop.knowledgesource.addReferenceMaterialDialog

/** The dialogs the project view opens, one at a time. */
internal enum class ProjectViewDialog {
    DELETE,

    /** Re-index was chosen while indexing is running. */
    RE_INDEX_CONFIRM,
    ADD_REFERENCE_MATERIAL,
}

@Composable
internal fun projectViewDialog(
    dialog: ProjectViewDialog?,
    project: Project,
    isEmbeddingModelConfigured: Boolean,
    onDeleteProject: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        null -> Unit

        ProjectViewDialog.DELETE -> deleteProjectDialog(
            projectName = project.name,
            onConfirm = {
                onDeleteProject(project.id)
                onDismiss()
            },
            onDismiss = onDismiss,
        )

        ProjectViewDialog.RE_INDEX_CONFIRM -> reIndexConfirmDialog(
            projectName = project.name,
            onConfirm = {
                onDismiss()
                requestProjectReIndex(project.id, "Manual re-index confirmed by user from project menu")
            },
            onDismiss = onDismiss,
        )

        ProjectViewDialog.ADD_REFERENCE_MATERIAL -> addReferenceMaterialDialog(
            onDismiss = onDismiss,
            onAdd = { newSources ->
                addProjectKnowledgeSources(project, newSources, isEmbeddingModelConfigured)
                onDismiss()
            },
        )
    }
}
