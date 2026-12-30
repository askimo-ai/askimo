/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.debug.DebugAdapter
import io.askimo.core.language.CodeLanguage

/**
 * Builds the run support for one language family: a [RunTargetDetector] and the [BuildSystem]s that run
 * what it finds. The products of one factory are only used together, so they can share facts through
 * [RunTarget.extras] that the rest of the app never sees.
 *
 * To support a new language, add a factory in its own package and list it in [RunSupportRegistry].
 */
interface RunSupportFactory {
    val id: String

    /** The languages this factory handles. A language belongs to one factory only. */
    val languages: Set<CodeLanguage>

    /** Every message key its [RunUnavailable] reasons use, so a test can check the bundles have them. */
    val messageKeys: Set<String>

    /** The languages whose targets [BuildSystem.plan] can run in [RunMode.Debug]. Empty when the family can't debug. */
    val debugLanguages: Set<CodeLanguage> get() = emptySet()

    /** Attaches to a program planned in [RunMode.Debug]. Required when [debugLanguages] isn't empty, else null. */
    fun createDebugAdapter(): DebugAdapter? = null

    fun createTargetDetector(): RunTargetDetector

    /** In priority order: when two find a build at the same depth, the first wins. */
    fun createBuildSystems(): List<BuildSystem>
}
