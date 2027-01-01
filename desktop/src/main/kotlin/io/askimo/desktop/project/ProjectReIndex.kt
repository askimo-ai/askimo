/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus

/** What Re-index in the project menu does. */
internal enum class ProjectReIndex {
    /** No embedding model: the banner already asks the user to set one up. */
    IGNORED,

    /** Indexing is running: ask before starting over. */
    CONFIRM,
    START,
}

internal fun projectReIndex(isEmbeddingModelConfigured: Boolean, indexStatus: IndexStatus): ProjectReIndex = when {
    !isEmbeddingModelConfigured -> ProjectReIndex.IGNORED
    indexStatus == IndexStatus.INDEXING -> ProjectReIndex.CONFIRM
    else -> ProjectReIndex.START
}

internal fun requestProjectReIndex(projectId: String, reason: String) {
    EventBus.post(
        ReIndexEvent(
            containerId = projectId,
            containerType = IndexingContainerType.PROJECT,
            reason = reason,
        ),
    )
}
