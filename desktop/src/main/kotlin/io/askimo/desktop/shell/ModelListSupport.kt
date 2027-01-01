/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import io.askimo.core.providers.ModelDTO

internal fun filterModelsByQuery(models: List<ModelDTO>, query: String): List<ModelDTO> {
    if (query.isBlank()) return models
    return models.filter { model ->
        model.displayName.contains(query, ignoreCase = true) || model.modelId.contains(query, ignoreCase = true)
    }
}

internal fun pinnedDefaultModel(models: List<ModelDTO>, defaultModel: String, query: String): ModelDTO? {
    if (defaultModel.isBlank() || query.isNotBlank()) return null
    return models.firstOrNull { it.modelId == defaultModel }
}

internal class ModelListGroups(models: List<ModelDTO>, val pinned: ModelDTO?) {
    val byProvider = (if (pinned == null) models else models.filterNot { it.modelId == pinned.modelId })
        .groupBy { it.provider }
    val hasHeaders = byProvider.size > 1

    /** Index in the lazy list, where each visible provider header occupies one row. */
    fun scrollTarget(isActiveInstance: Boolean, currentModel: String): Int? {
        if (pinned != null) return 0
        if (!isActiveInstance || currentModel.isBlank()) return null

        var offset = 0
        for (models in byProvider.values) {
            if (hasHeaders) offset++
            val index = models.indexOfFirst { it.modelId == currentModel }
            if (index >= 0) return offset + index
            offset += models.size
        }
        return null
    }
}
