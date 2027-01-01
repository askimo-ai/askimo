/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import java.io.File
import java.nio.file.Path

/** One open editor tab listed in the attach popup. */
internal data class AgentAttachOpenFile(
    val file: File,
    val pathLabel: String,
    val isActive: Boolean,
    val isAttached: Boolean,
    val isEnabled: Boolean,
)

/**
 * The open editor tabs as attach popup rows. A tab outside the workspace can't be attached; at the
 * limit, only attached files and the active file (which has its own chip) can still be picked.
 */
internal fun agentAttachOpenFiles(context: AgentAttachmentContext): List<AgentAttachOpenFile> {
    val workDirPath = context.attachments.workDir.toPath().toAbsolutePath().normalize()
    val attachedPaths = context.selectedAbsolutePaths
    return context.openFilePaths.map { path ->
        val file = File(path)
        val isAttached = path in attachedPaths
        val isActive = path == context.activeFilePath
        val isInsideWorkspace = file.toPath().toAbsolutePath().normalize().startsWith(workDirPath)
        AgentAttachOpenFile(
            file = file,
            pathLabel = attachmentPathLabel(workDirPath, file),
            isActive = isActive,
            isAttached = isAttached,
            isEnabled = isInsideWorkspace && (isActive || canPickAttachFile(isAttached, context.attachments.isFull)),
        )
    }
}

/** Picking an attached file detaches it, which is always allowed; attaching a new one needs room. */
internal fun canPickAttachFile(isAttached: Boolean, isFull: Boolean): Boolean = isAttached || !isFull

/** The active-file chip is dimmed while the file is excluded from the message and not pinned. */
internal fun agentActiveChipAlpha(isSelected: Boolean, isPinned: Boolean): Float = if (isSelected || isPinned) 1f else 0.45f

private fun attachmentPathLabel(workDirPath: Path, file: File): String {
    val path = file.toPath().toAbsolutePath().normalize()
    if (!path.startsWith(workDirPath)) return path.toString()
    return workDirPath.relativize(path).toString().replace(File.separatorChar, '/')
}
