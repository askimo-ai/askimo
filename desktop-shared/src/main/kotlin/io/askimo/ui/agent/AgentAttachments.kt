/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.core.agent.domain.AgentAttachment
import java.io.File
import java.nio.file.Files

/** UI guard on how many files one agent message can carry. */
internal const val MAX_AGENT_ATTACHMENTS = 20

/**
 * Immutable set of workspace files attached to the message being composed. Files are tracked by
 * their workspace-relative path; anything outside [workDir] (or not a regular file) is ignored.
 */
internal data class AgentAttachmentSet(
    val workDir: File,
    val items: List<AgentAttachment> = emptyList(),
) {
    val isEmpty: Boolean get() = items.isEmpty()
    val isFull: Boolean get() = items.size >= MAX_AGENT_ATTACHMENTS

    /** Absolute normalized paths of the attached files, for matching against picker rows and tabs. */
    val absolutePaths: Set<String> by lazy {
        items.mapTo(linkedSetOf()) { File(workDir, it.relativePath).absoluteFile.normalize().path }
    }

    fun contains(file: File): Boolean = file.absoluteFile.normalize().path in absolutePaths

    fun toggle(file: File): AgentAttachmentSet {
        val attachment = toAgentAttachment(workDir, file) ?: return this
        return if (items.any { it.relativePath == attachment.relativePath }) {
            copy(items = items.filterNot { it.relativePath == attachment.relativePath })
        } else {
            add(attachment)
        }
    }

    fun addAll(files: List<File>): AgentAttachmentSet = files.fold(this) { set, file ->
        val attachment = toAgentAttachment(workDir, file)
        if (attachment == null || set.items.any { it.relativePath == attachment.relativePath }) set else set.add(attachment)
    }

    fun remove(attachment: AgentAttachment): AgentAttachmentSet = copy(items = items - attachment)

    fun clear(): AgentAttachmentSet = if (items.isEmpty()) this else copy(items = emptyList())

    private fun add(attachment: AgentAttachment): AgentAttachmentSet = if (isFull) this else copy(items = items + attachment)
}

/**
 * Everything the run area needs to let the user attach files, owned by [agentsView] because it also
 * knows the editor tabs and requests the inline file search popup.
 *
 * @property openFilePaths normalized absolute paths of the open editor tabs, most recently used first
 * @property activeFilePath normalized absolute path of the focused editor tab
 * @property focusInputRequestKey bumped to ask the run area to put focus back in its input field
 */
internal data class AgentAttachmentContext(
    val attachments: AgentAttachmentSet,
    val openFilePaths: List<String> = emptyList(),
    val activeFilePath: String? = null,
    val isActiveFileSelected: Boolean = true,
    val focusInputRequestKey: Int = 0,
    val searchRequestKey: Int = 0,
    val onAttachmentsChange: (AgentAttachmentSet) -> Unit = {},
    val onActiveFileToggle: () -> Unit = {},
    val onResetActiveFileSelection: () -> Unit = {},
    val onSearchFiles: () -> Unit = {},
    val onRequestInputFocus: () -> Unit = {},
) {
    val activeAttachment: AgentAttachment?
        get() = activeFilePath?.let { toAgentAttachment(attachments.workDir, File(it)) }

    val selectedAttachments: List<AgentAttachment>
        get() {
            val active = activeAttachment
            val selected = attachments.items
                .filterNot { !isActiveFileSelected && it.relativePath == active?.relativePath }
                .toMutableList()
            if (isActiveFileSelected && active != null && selected.none { it.relativePath == active.relativePath }) {
                selected.add(0, active)
            }
            return selected
        }

    val selectedAbsolutePaths: Set<String>
        get() = buildSet {
            val activePath = activeAttachment?.let {
                File(attachments.workDir, it.relativePath).absoluteFile.normalize().path
            }
            addAll(attachments.absolutePaths.filterNot { !isActiveFileSelected && it == activePath })
            if (isActiveFileSelected) {
                activePath?.let(::add)
            }
        }

    fun isFileSelected(file: File): Boolean {
        val attachment = toAgentAttachment(attachments.workDir, file) ?: return false
        return selectedAttachments.any { it.relativePath == attachment.relativePath }
    }

    fun toggleFile(file: File) {
        val attachment = toAgentAttachment(attachments.workDir, file) ?: return
        if (attachment.relativePath == activeAttachment?.relativePath) {
            if (isActiveFileSelected) {
                onAttachmentsChange(attachments.copy(items = attachments.items.filterNot { it.relativePath == attachment.relativePath }))
            }
            onActiveFileToggle()
        } else {
            onAttachmentsChange(attachments.toggle(file))
        }
    }
}

/** Returns the attachment for [file], or null when it is not a regular file inside [workDir]. */
internal fun toAgentAttachment(workDir: File, file: File): AgentAttachment? {
    val root = workDir.toPath().toAbsolutePath().normalize()
    val path = file.toPath().toAbsolutePath().normalize()
    if (path == root || !path.startsWith(root) || !Files.isRegularFile(path)) return null
    val relativePath = root.relativize(path).toString().replace(File.separatorChar, '/')
    return AgentAttachment(relativePath = relativePath, sizeBytes = runCatching { Files.size(path) }.getOrDefault(0L))
}
