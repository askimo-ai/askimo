/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

import io.askimo.core.debug.DebugAdapter
import io.askimo.core.language.CodeLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * What the app calls to run code from the editor. It picks the [RunSupportFactory] for a file's language and
 * uses only that factory's products.
 */
class RunService(factories: List<RunSupportFactory>) {
    private class Family(
        val detector: RunTargetDetector,
        val buildSystems: List<BuildSystem>,
    )

    private val families: Map<CodeLanguage, Family> = buildMap {
        for (factory in factories) {
            val family = Family(factory.createTargetDetector(), factory.createBuildSystems())
            for (language in factory.languages) {
                require(putIfAbsent(language, family) == null) { "$language is claimed by two run support factories." }
            }
        }
    }

    private val distinctFamilies: List<Family> = families.values.distinct()

    private val debugAdapters: Map<CodeLanguage, DebugAdapter> = buildMap {
        for (factory in factories.filter { it.debugLanguages.isNotEmpty() }) {
            require(factory.languages.containsAll(factory.debugLanguages)) { "${factory.id} can debug a language it can't run." }
            val adapter = requireNotNull(factory.createDebugAdapter()) { "${factory.id} can debug but made no debug adapter." }
            factory.debugLanguages.forEach { put(it, adapter) }
        }
    }

    fun supports(language: CodeLanguage?): Boolean = language != null && language in families

    /** Whether targets in [language] can run in [RunMode.Debug]. */
    fun supportsDebug(language: CodeLanguage?): Boolean = language != null && language in debugAdapters

    /** The adapter that attaches to a program planned in [RunMode.Debug], or null when [language] can't debug. */
    fun debugAdapter(language: CodeLanguage?): DebugAdapter? = language?.let(debugAdapters::get)

    /** The targets in [file], whose current text is [text]. Empty when its language can't run. */
    fun targets(file: Path, text: String): List<RunTarget> {
        val language = CodeLanguage.fromPath(file) ?: return emptyList()
        val family = families[language] ?: return emptyList()
        return family.detector.detect(file, text, language)
    }

    /** The innermost target containing [offset], else the file's primary target: its first test class, else its first main. */
    fun targetAt(targets: List<RunTarget>, offset: Int?): RunTarget? {
        val innermost = offset?.let { position ->
            targets.filter { position in it.range }.minByOrNull { it.range.last - it.range.first }
        }
        return innermost
            ?: targets.firstOrNull { it.kind == RunTargetKind.TEST_CLASS }
            ?: targets.firstOrNull { it.kind == RunTargetKind.APPLICATION }
    }

    /** The build [file] belongs to. When several build systems find one, the one with the nearest module wins. */
    suspend fun locate(file: Path): BuildProject? {
        val family = CodeLanguage.fromPath(file)?.let { families[it] } ?: return null
        return withContext(Dispatchers.IO) {
            val normalized = file.toAbsolutePath().normalize()
            family.buildSystems.mapNotNull { it.locate(normalized) }.maxByOrNull { it.module.nameCount }
        }
    }

    /** The build a folder belongs to, among the builds of every language family; the nearest module wins. */
    suspend fun locateFolder(directory: Path): BuildProject? = withContext(Dispatchers.IO) {
        val normalized = directory.toAbsolutePath().normalize()
        distinctFamilies.flatMap { it.buildSystems }.mapNotNull { it.locate(normalized) }.maxByOrNull { it.module.nameCount }
    }

    /**
     * The target that runs every test under [directory], a folder of the build [project]; null when no language
     * family sees a test folder there. Reads the file system, so call it off the UI thread.
     */
    fun testFolderTarget(directory: Path, project: BuildProject): RunTarget? = distinctFamilies.firstNotNullOfOrNull { it.detector.detectTestFolder(directory, project.module) }

    /** The plan that runs [target] in [project]. [mode] must be [RunMode.Run] unless [supportsDebug] holds for the target's language. */
    suspend fun plan(target: RunTarget, project: BuildProject, mode: RunMode = RunMode.Run): RunPlanResult = withContext(Dispatchers.IO) {
        val family = requireNotNull(families[target.language]) { "${target.language} can't run." }
        require(mode !is RunMode.Debug || supportsDebug(target.language)) { "${target.language} can't debug." }
        val buildSystem = family.buildSystems.first { it.id == project.buildSystemId }
        buildSystem.plan(target, project, mode)
    }

    companion object {
        val shared: RunService by lazy { RunService(RunSupportRegistry.factories) }
    }
}
