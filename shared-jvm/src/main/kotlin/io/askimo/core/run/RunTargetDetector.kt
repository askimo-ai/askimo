/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.language.CodeLanguage
import java.nio.file.Path

/** Finds the [RunTarget]s in one source file. Made by a [RunSupportFactory]. */
interface RunTargetDetector {
    /** The targets in [text], in source order, an enclosing class before its methods. Pure and fast: no I/O. */
    fun detect(file: Path, text: String, language: CodeLanguage): List<RunTarget>
}
