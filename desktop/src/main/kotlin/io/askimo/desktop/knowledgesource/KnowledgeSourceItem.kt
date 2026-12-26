/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * UI representation of a knowledge source item.
 *
 * Shared between the Project and Resource Collection features so that neither
 * package depends on the other for knowledge-source handling.
 */
sealed interface KnowledgeSourceItem {
    val id: String
    val displayName: String
    val isValid: Boolean

    /**
     * Get the type information for this knowledge source
     */
    val typeInfo: TypeInfo

    data class Folder(
        override val id: String,
        val path: String,
        override val isValid: Boolean,
        val shouldWatchForChanges: Boolean = true,
    ) : KnowledgeSourceItem {
        override val displayName = path
        override val typeInfo = TypeInfo.FOLDER
    }

    data class File(
        override val id: String,
        val path: String,
        override val isValid: Boolean,
    ) : KnowledgeSourceItem {
        override val displayName = path
        override val typeInfo = TypeInfo.FILE
    }

    data class Url(
        override val id: String,
        val url: String,
        override val isValid: Boolean,
    ) : KnowledgeSourceItem {
        override val displayName = url
        override val typeInfo = TypeInfo.URL
    }

    /**
     * Type information for knowledge sources (icon and label key)
     */
    enum class TypeInfo(
        val icon: ImageVector,
        val typeLabelKey: String,
    ) {
        FOLDER(Icons.Default.Folder, "knowledge.source.type.folder"),
        FILE(Icons.AutoMirrored.Filled.InsertDriveFile, "knowledge.source.type.file"),
        URL(Icons.Default.Language, "knowledge.source.type.url"),
    }

    companion object {
        /**
         * All available knowledge source types for UI selection
         */
        val availableTypes: List<TypeInfo> = TypeInfo.entries
    }
}
