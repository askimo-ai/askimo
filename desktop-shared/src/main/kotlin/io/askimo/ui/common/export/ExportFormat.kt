/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.export

import io.askimo.core.i18n.LocalizationManager

/**
 * Export formats supported across the app, with localization support.
 *
 * Conversation content (messages, plans, sessions) is exported as [documentFormats];
 * sessions additionally support [JSON] (see [sessionFormats]).
 */
enum class ExportFormat(
    val extension: String,
    private val nameKey: String,
    private val descriptionKey: String,
    private val benefitKeys: List<String>,
) {
    PDF(
        extension = "pdf",
        nameKey = "export.format.pdf.name",
        descriptionKey = "export.format.pdf.description",
        benefitKeys = listOf(
            "export.format.pdf.benefit.1",
            "export.format.pdf.benefit.2",
            "export.format.pdf.benefit.3",
            "export.format.pdf.benefit.4",
        ),
    ),
    WORD(
        extension = "docx",
        nameKey = "export.format.word.name",
        descriptionKey = "export.format.word.description",
        benefitKeys = listOf(
            "export.format.word.benefit.1",
            "export.format.word.benefit.2",
            "export.format.word.benefit.3",
            "export.format.word.benefit.4",
        ),
    ),
    MARKDOWN(
        extension = "md",
        nameKey = "export.format.markdown.name",
        descriptionKey = "export.format.markdown.description",
        benefitKeys = listOf(
            "export.format.markdown.benefit.1",
            "export.format.markdown.benefit.2",
            "export.format.markdown.benefit.3",
            "export.format.markdown.benefit.4",
        ),
    ),
    JSON(
        extension = "json",
        nameKey = "export.format.json.name",
        descriptionKey = "export.format.json.description",
        benefitKeys = listOf(
            "export.format.json.benefit.1",
            "export.format.json.benefit.2",
            "export.format.json.benefit.3",
            "export.format.json.benefit.4",
        ),
    ),
    ;

    /**
     * Get the localized display name for this format.
     */
    fun getDisplayName(): String = LocalizationManager.getString(nameKey)

    /**
     * Get the localized description for this format.
     */
    fun getDescription(): String = LocalizationManager.getString(descriptionKey)

    /**
     * Get the localized benefits list for this format.
     */
    fun getBenefits(): List<String> = benefitKeys.map { LocalizationManager.getString(it) }

    companion object {
        /** Formats that render markdown conversation content (messages, plans, sessions). */
        val documentFormats: List<ExportFormat> = listOf(PDF, WORD, MARKDOWN)

        /** Formats offered when exporting a whole session. */
        val sessionFormats: List<ExportFormat> = documentFormats + JSON
    }
}
