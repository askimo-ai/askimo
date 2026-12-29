/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.language.CodeLanguage
import java.nio.file.Path

/** Finds the [RunTarget]s in one source file, or in a test folder. Made by a [RunSupportFactory]. */
interface RunTargetDetector {
    /** The targets in [text], in source order, an enclosing class before its methods. Pure and fast: no I/O. */
    fun detect(file: Path, text: String, language: CodeLanguage): List<RunTarget>

    /**
     * The [RunTargetKind.TEST_DIRECTORY] target that runs every test under [directory], a folder in the build
     * module at [module]; null when it isn't a test source folder of this family or has no sources. It only walks
     * the folder, never reads files.
     */
    fun detectTestFolder(directory: Path, module: Path): RunTarget? = null
}
