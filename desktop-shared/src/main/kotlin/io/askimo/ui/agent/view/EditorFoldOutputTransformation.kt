/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.text.input.OutputTransformation
import io.askimo.ui.agent.model.EditorFoldingTransformation

/**
 * Applies the folds and styles of [current] to the text field output. [current] is read on every
 * transform, so one instance can stay attached while the folding plan changes. Text that no longer
 * matches the plan (between an edit and the next recomposition) is shown untransformed.
 */
internal fun editorFoldOutputTransformation(current: () -> EditorFoldingTransformation): OutputTransformation = OutputTransformation {
    val folding = current()
    val hasFolding = folding.replacements.isNotEmpty() || folding.text.spanStyles.isNotEmpty()
    if (hasFolding && asCharSequence().contentEquals(folding.sourceText)) {
        folding.replacements.asReversed().forEach { replace(it.start, it.end, it.text) }
        if (length == folding.text.length) {
            folding.text.spanStyles.forEach { span ->
                if (span.start < span.end) addStyle(span.item, span.start, span.end)
            }
        }
    }
}
