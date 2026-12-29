/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.language.CodeLanguage
import java.nio.file.Path

/** What a [RunTarget] runs. */
enum class RunTargetKind {
    /** A program entry point, such as a JVM `main`. */
    APPLICATION,

    /** Every test in one test class. */
    TEST_CLASS,

    /** One test method. */
    TEST_METHOD,

    /** Every test in a test source folder: a package and its sub-packages, or a whole test source set. */
    TEST_DIRECTORY,
}

/**
 * Something that can run: a main or a test in a source file, or the tests under a test folder.
 *
 * For [RunTargetKind.TEST_DIRECTORY], [file] is the folder, [qualifiedName] its package (empty for a whole
 * source set), [member] is null, and [range] is empty because no editor position selects it.
 *
 * Otherwise [range] covers the declaration, from its first annotation to its closing brace, so the editor can pick
 * the innermost target under the caret. [extras] carries facts that only the detector's own build systems
 * read (see [RunSupportFactory]).
 */
data class RunTarget(
    val kind: RunTargetKind,
    val file: Path,
    val language: CodeLanguage,
    /** The short name shown in menus and on the tab, e.g. `CalculatorTest.addsNumbers`, `AppKt` or `jvmTest`. */
    val displayName: String,
    /** The name the build tool needs, e.g. the JVM binary name `com.acme.Outer$Inner`, or a folder's package. */
    val qualifiedName: String,
    /** The test method name as declared; null for classes and mains. */
    val member: String? = null,
    val range: IntRange,
    val nameOffset: Int,
    val extras: RunTargetExtras = RunTargetExtras.None,
)

/** Facts a detector passes to the build systems of its own [RunSupportFactory]. Nothing else reads them. */
interface RunTargetExtras {
    data object None : RunTargetExtras
}
