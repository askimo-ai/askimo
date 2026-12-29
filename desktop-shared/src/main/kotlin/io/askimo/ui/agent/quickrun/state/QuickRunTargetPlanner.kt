/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import io.askimo.core.debug.DebugPort
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunCommandRenderer
import io.askimo.core.run.RunMode
import io.askimo.core.run.RunPlanResult
import io.askimo.core.run.RunService
import io.askimo.core.run.RunTarget
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.ShellSyntax
import io.askimo.core.terminal.service.getShellCommand
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.quickrun.model.QuickRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Which target a temporary tab runs: the same kind and name in the same file, wherever it moves in the text. A debug
 * run and a run of the same target get tabs of their own. [kind] is null when the file had nothing to run when it was
 * asked.
 */
internal data class QuickRunTargetKey(
    val file: File,
    val kind: RunTargetKind?,
    val qualifiedName: String,
    val member: String?,
    val displayName: String,
    val isDebug: Boolean = false,
) {
    /** The tab's id. The same target always gets the same tab, whether its last run failed or not. */
    val sessionId: String
        get() = (if (isDebug) "debug-" else "run-") +
            sha1("${file.path}|${kind?.name.orEmpty()}|$qualifiedName|${member.orEmpty()}").take(SESSION_ID_HEX_LENGTH)

    /** The tab's title: the target's name, said as the tests in a folder for [RunTargetKind.TEST_DIRECTORY], marked when it is a debug run. */
    fun title(name: String = displayName): String {
        val label = if (kind == RunTargetKind.TEST_DIRECTORY) LocalizationManager.getString("quickRun.run.testsIn", name) else name
        return if (isDebug) LocalizationManager.getString("quickRun.debug.tabTitle", label) else label
    }

    fun matches(target: RunTarget): Boolean = kind != null &&
        target.kind == kind &&
        target.qualifiedName == qualifiedName &&
        target.member == member
}

/**
 * A temporary run ready to start, or the reason it can't. [quickRun] names the tab either way; [kind] and
 * [buildSystemId] are set when it can start. [debugPort] and [language] are set when it is a debug run.
 */
internal class QuickRunTargetRun(
    val quickRun: QuickRun,
    val failure: String? = null,
    val kind: RunTargetKind? = null,
    val buildSystemId: String? = null,
    val debugPort: Int? = null,
    val language: CodeLanguage? = null,
)

/** The editor's view of the files a target run reads and saves. */
internal interface QuickRunTargetDocuments {
    /** The text the editor shows for [file]: its open buffer, else the disk. Null when it can't be read. */
    fun currentText(file: File): String?

    /** The text of [file] on disk. Null when it can't be read. */
    fun diskText(file: File): String?

    /** Saves unsaved buffers at or below [root]. Returns the files that couldn't be saved. */
    suspend fun saveDirty(root: Path): List<Path>
}

internal object EditorQuickRunTargetDocuments : QuickRunTargetDocuments {
    override fun currentText(file: File): String? = AgentWorkspaceDocumentSessions.find(file.path)
        ?.state?.value
        ?.takeIf { it.isLoaded }
        ?.text
        ?: diskText(file)

    override fun diskText(file: File): String? = try {
        file.readText()
    } catch (_: IOException) {
        null
    }

    override suspend fun saveDirty(root: Path): List<Path> = AgentWorkspaceDocumentSessions.saveDirtyAtOrBelow(root.toString())
}

/**
 * Turns "run the target at this offset" into a Quick Run: it finds the build, saves unsaved documents under it,
 * detects the target again in the saved file, and asks the build system for the command.
 */
internal class QuickRunTargetPlanner(
    private val runService: RunService = RunService.shared,
    private val documents: QuickRunTargetDocuments = EditorQuickRunTargetDocuments,
    private val shellSyntax: () -> ShellSyntax = { ShellSyntax.of(getShellCommand(), ProcessBuilderExt.isWindows()) },
    private val debugPort: () -> Int = DebugPort::free,
) {
    /**
     * The target at [offset] in the text the editor shows, else the file's primary target. For a folder, the
     * tests in it when it is a test folder.
     */
    suspend fun keyAt(file: File, offset: Int?, isDebug: Boolean = false): QuickRunTargetKey = withContext(Dispatchers.IO) {
        val normalized = file.absoluteFile.normalize()
        val target = if (normalized.isDirectory) {
            testFolderTarget(normalized)
        } else {
            documents.currentText(normalized)?.let { text ->
                runService.targetAt(runService.targets(normalized.toPath(), text.normalizeLineEndings()), offset)
            }
        }
        target?.let { QuickRunTargetKey(normalized, it.kind, it.qualifiedName, it.member, it.displayName, isDebug) }
            ?: QuickRunTargetKey(normalized, kind = null, qualifiedName = "", member = null, displayName = normalized.name, isDebug = isDebug)
    }

    private suspend fun testFolderTarget(directory: File): RunTarget? {
        val path = directory.toPath()
        val project = runService.locateFolder(path) ?: return null
        return runService.testFolderTarget(path, project)
    }

    /** Never throws for problems in the user's project; they come back as [QuickRunTargetRun.failure]. */
    suspend fun prepare(key: QuickRunTargetKey): QuickRunTargetRun = withContext(Dispatchers.IO) { prepareOnIo(key) }

    private suspend fun prepareOnIo(key: QuickRunTargetKey): QuickRunTargetRun {
        val fileName = key.file.name
        val isFolder = key.kind == RunTargetKind.TEST_DIRECTORY
        val project = (if (isFolder) runService.locateFolder(key.file.toPath()) else runService.locate(key.file.toPath()))
            ?: return key.failure(key.file.parentFile, LocalizationManager.getString("quickRun.run.noBuild", fileName))
        val buildRoot = project.root.toFile()
        val unsaved = documents.saveDirty(project.root)
        if (unsaved.isNotEmpty()) {
            val unsavedName = unsaved.first().fileName.toString()
            return key.failure(buildRoot, LocalizationManager.getString("quickRun.run.saveFailed", unsavedName))
        }
        val target = if (isFolder) {
            runService.testFolderTarget(key.file.toPath(), project)?.takeIf(key::matches)
        } else {
            documents.diskText(key.file)?.let { text ->
                runService.targets(key.file.toPath(), text.normalizeLineEndings()).firstOrNull(key::matches)
            }
        } ?: return key.failure(buildRoot, LocalizationManager.getString("quickRun.run.noTarget", fileName))
        if (key.isDebug && !runService.supportsDebug(target.language)) {
            return key.failure(buildRoot, LocalizationManager.getString("quickRun.debug.unsupported", fileName))
        }
        val mode = if (key.isDebug) RunMode.Debug(debugPort()) else RunMode.Run
        val result = try {
            runService.plan(target, project, mode)
        } catch (error: IOException) {
            return key.failure(buildRoot, "Could not start Quick Run: ${error.message.orEmpty()}")
        }
        return when (result) {
            is RunPlanResult.Unavailable -> key.failure(
                buildRoot,
                LocalizationManager.getString(result.reason.messageKey, *result.reason.args.toTypedArray()),
            )

            is RunPlanResult.Ready -> QuickRunTargetRun(
                quickRun = QuickRun(
                    id = key.sessionId,
                    name = key.title(result.plan.name),
                    command = RunCommandRenderer.render(result.plan.steps, shellSyntax()),
                    workingDirectory = result.plan.workingDirectory.toAbsolutePath().normalize().toString(),
                    useShellEnvironment = true,
                ),
                kind = target.kind,
                buildSystemId = result.plan.buildSystemId,
                debugPort = result.plan.debugPort,
                language = target.language,
            )
        }
    }

    private fun QuickRunTargetKey.failure(directory: File?, message: String) = QuickRunTargetRun(
        quickRun = QuickRun(
            id = sessionId,
            name = title(),
            command = "",
            workingDirectory = directory?.absolutePath.orEmpty(),
        ),
        failure = message,
    )
}

private const val SESSION_ID_HEX_LENGTH = 12

/** The editor keeps `\n` line breaks, so offsets from it only match text with the same breaks. */
private fun String.normalizeLineEndings(): String = replace("\r\n", "\n").replace('\r', '\n')

private fun sha1(text: String): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(text.toByteArray()))
