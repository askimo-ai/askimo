/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

import io.askimo.core.debug.DebugAdapter
import io.askimo.core.debug.jdi.JdiDebugAdapter
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.BuildSystem
import io.askimo.core.run.RunSupportFactory
import io.askimo.core.run.RunTargetDetector
import io.askimo.core.run.jvm.gradle.GradleBuildSystem
import io.askimo.core.run.jvm.gradle.GradleInitScript
import io.askimo.core.run.jvm.maven.MavenBuildSystem
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.ProcessBuilderExt
import java.nio.file.Path

/** Run support for Java and Kotlin: mains and tests, run with Gradle or Maven. */
class JvmRunSupportFactory(
    private val isWindows: Boolean = ProcessBuilderExt.isWindows(),
    private val initScriptDirectory: () -> Path = { AskimoHome.profileBase().resolve("run").resolve("gradle") },
) : RunSupportFactory {
    override val id: String = "jvm"
    override val languages: Set<CodeLanguage> = setOf(CodeLanguage.JAVA, CodeLanguage.KOTLIN)

    override val debugLanguages: Set<CodeLanguage> = languages
    override val messageKeys: Set<String> = JvmRunMessages.all

    override fun createTargetDetector(): RunTargetDetector = JvmRunTargetDetector()

    override fun createDebugAdapter(): DebugAdapter = JdiDebugAdapter()

    override fun createBuildSystems(): List<BuildSystem> = listOf(
        GradleBuildSystem(GradleInitScript(initScriptDirectory), isWindows),
        MavenBuildSystem(isWindows),
    )
}
