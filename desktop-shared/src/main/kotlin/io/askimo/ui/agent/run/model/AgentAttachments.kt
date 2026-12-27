/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentAttachmentPrompt
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.agent.common.model.lineStartOffsets
import io.askimo.ui.agent.common.model.logicalLineAt
import java.io.File
import java.nio.file.Files

private val log = currentFileLogger()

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

    /** Absolute normalized paths of the whole-file attachments, for matching against picker rows and tabs. */
    val absolutePaths: Set<String> by lazy {
        items.filterNot { it.isRange || it.isPatch }
            .mapTo(linkedSetOf()) { File(workDir, it.relativePath).absoluteFile.normalize().path }
    }

    fun contains(file: File): Boolean = file.absoluteFile.normalize().path in absolutePaths

    fun toggle(file: File): AgentAttachmentSet {
        val attachment = toAgentAttachment(workDir, file) ?: return this
        return if (items.any { it.key == attachment.key }) {
            copy(items = items.filterNot { it.key == attachment.key })
        } else {
            add(attachment)
        }
    }

    fun addAll(files: List<File>): AgentAttachmentSet = files.fold(this) { set, file ->
        val attachment = toAgentAttachment(workDir, file)
        if (attachment == null || set.items.any { it.key == attachment.key }) set else set.add(attachment)
    }

    /** Pins a line-range attachment; a range that is already pinned is kept once. */
    fun addSelection(attachment: AgentAttachment): AgentAttachmentSet = if (items.any { it.key == attachment.key }) this else add(attachment)

    fun addPatch(attachment: AgentAttachment): AgentAttachmentSet {
        require(attachment.isPatch) { "Expected a patch attachment" }
        val (content, truncated) = AgentAttachmentPrompt.clipPatch(attachment.patchContent.orEmpty())
        val bounded = attachment.copy(
            patchContent = content,
            sizeBytes = content.toByteArray(Charsets.UTF_8).size.toLong(),
            isTruncated = attachment.isTruncated || truncated,
        )
        val existingIndex = items.indexOfFirst { it.key == bounded.key }
        if (existingIndex >= 0) {
            return copy(items = items.toMutableList().also { it[existingIndex] = bounded })
        }
        return add(bounded)
    }

    fun remove(attachment: AgentAttachment): AgentAttachmentSet = copy(items = items - attachment)

    fun clear(): AgentAttachmentSet = if (items.isEmpty()) this else copy(items = emptyList())

    private fun add(attachment: AgentAttachment): AgentAttachmentSet = if (isFull) this else copy(items = items + attachment)
}

/**
 * Everything the run area needs to let the user attach files, owned by `agentsView` because it also
 * knows the editor tabs and requests the inline file search popup.
 *
 * @property attachments the explicitly pinned workspace attachments
 * @property openFilePaths normalized absolute paths of open editor tabs, most recently used first
 * @property activeFilePath normalized absolute path of the focused editor tab
 * @property isActiveFileSelected whether to include the active file or its live selection
 * @property activeSelection the current text selection in the active editor, if any
 * @property focusInputRequestKey bumped to ask the run area to focus its input field
 * @property searchRequestKey bumped to ask the run area to open file search
 * @property onAttachmentsChange called when the pinned attachment set changes
 * @property onActiveFileToggle toggles whether to include the active file or selection
 * @property onResetActiveFileSelection restores the active file to the selected state
 * @property onSearchFiles opens the workspace file search
 * @property onRequestInputFocus asks the run area to focus its input field
 */
internal data class AgentAttachmentContext(
    val attachments: AgentAttachmentSet,
    val openFilePaths: List<String> = emptyList(),
    val activeFilePath: String? = null,
    val isActiveFileSelected: Boolean = true,
    val activeSelection: AgentEditorSelection? = null,
    val focusInputRequestKey: Int = 0,
    val searchRequestKey: Int = 0,
    val onAttachmentsChange: (AgentAttachmentSet) -> Unit = {},
    val onActiveFileToggle: () -> Unit = {},
    val onResetActiveFileSelection: () -> Unit = {},
    val onSearchFiles: () -> Unit = {},
    val onRequestInputFocus: () -> Unit = {},
) {
    /**
     * The focused editor tab, narrowed to its live selection when the user has text selected. Once that
     * selection is pinned it has its own chip, so the active chip falls back to the whole file.
     */
    val activeAttachment: AgentAttachment?
        get() {
            val path = activeFilePath ?: return null
            val file = toAgentAttachment(attachments.workDir, File(path)) ?: return null
            val selection = activeSelection?.takeIf { it.path == path } ?: return file
            val ranged = selection.toAttachment(file)
            return if (attachments.items.any { it.key == ranged.key }) file else ranged
        }

    val isActiveAttachmentPinned: Boolean
        get() = activeAttachment?.let { active -> attachments.items.any { it.key == active.key } } == true

    val canPinActiveAttachment: Boolean
        get() = isActiveAttachmentPinned || !attachments.isFull

    fun pinActiveAttachment() {
        val active = activeAttachment ?: return
        if (canPinActiveAttachment) {
            onAttachmentsChange(attachments.addSelection(active))
        }
    }

    /** Keeps whole-file attachments for [files]; picking the excluded active file includes it again. */
    fun pinFiles(files: List<File>) {
        if (files.isEmpty()) return
        onAttachmentsChange(attachments.addAll(files))
        val activePath = activeFilePath?.let { File(it).absoluteFile.normalize().path }
        if (!isActiveFileSelected && files.any { it.absoluteFile.normalize().path == activePath }) {
            onResetActiveFileSelection()
        }
    }

    /**
     * Attachments other than the active-file chip. A pinned whole file remains separate while the active chip is a
     * live selection, so both can be included.
     */
    val pinnedAttachments: List<AgentAttachment>
        get() {
            val activeWholeFile = activeAttachment?.takeUnless { it.isRange || it.isPatch } ?: return attachments.items
            return attachments.items.filterNot {
                !it.isRange && !it.isPatch && it.relativePath == activeWholeFile.relativePath
            }
        }

    val selectedAttachments: List<AgentAttachment>
        get() {
            val active = activeAttachment
            val selected = pinnedAttachments.toMutableList()
            if (isActiveFileSelected && active != null && selected.none { it.key == active.key }) {
                selected.add(0, active)
            }
            return selected
        }

    val selectedAbsolutePaths: Set<String>
        get() = buildSet {
            val active = activeAttachment
            val activePath = active?.let {
                File(attachments.workDir, it.relativePath).absoluteFile.normalize().path
            }
            addAll(
                attachments.absolutePaths.filterNot {
                    !isActiveFileSelected && active != null && !active.isRange && !active.isPatch && it == activePath
                },
            )
            if (isActiveFileSelected) {
                activePath?.let(::add)
            }
        }

    fun isFileSelected(file: File): Boolean {
        val attachment = toAgentAttachment(attachments.workDir, file) ?: return false
        return selectedAttachments.any { !it.isRange && !it.isPatch && it.relativePath == attachment.relativePath } ||
            (isActiveFileSelected && activeAttachment?.relativePath == attachment.relativePath)
    }

    fun toggleFile(file: File) {
        val attachment = toAgentAttachment(attachments.workDir, file) ?: return
        if (attachment.relativePath == activeAttachment?.relativePath) {
            if (isActiveFileSelected) {
                onAttachmentsChange(
                    attachments.copy(
                        items = attachments.items.filterNot {
                            !it.isRange && !it.isPatch && it.relativePath == attachment.relativePath
                        },
                    ),
                )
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

/** Text selected in an editor tab; lines are 1-based and inclusive. */
internal data class AgentEditorSelection(
    val path: String,
    val startLine: Int,
    val endLine: Int,
    val text: String,
) {
    /** Narrows the whole-file [file] attachment to this selection. */
    fun toAttachment(file: AgentAttachment): AgentAttachment {
        val (clipped, isTruncated) = AgentAttachmentPrompt.clipSelection(text)
        return file.copy(startLine = startLine, endLine = endLine, selectedText = clipped, isTruncated = isTruncated)
    }
}

/**
 * Returns the selection between [start] and [end] in [text], or null when it is collapsed or blank.
 * A selection that ends at the very start of a line does not include that line.
 */
internal fun editorSelectionOf(path: String, text: String, start: Int, end: Int): AgentEditorSelection? {
    val from = minOf(start, end).coerceIn(0, text.length)
    val to = maxOf(start, end).coerceIn(0, text.length)
    if (from == to) return null
    val selected = text.substring(from, to)
    if (selected.isBlank()) return null
    val lineStarts = lineStartOffsets(text)
    val startLine = logicalLineAt(lineStarts, from)
    var endLine = logicalLineAt(lineStarts, to)
    if (endLine > startLine && lineStarts[endLine] == to) endLine -= 1
    return AgentEditorSelection(path = path, startLine = startLine + 1, endLine = endLine + 1, text = selected)
}

/**
 * Drops missing file attachments but keeps inline patches.
 */
internal fun resolveSendableAttachments(workDir: File, attachments: List<AgentAttachment>): List<AgentAttachment> = attachments.filter { attachment ->
    attachment.isPatch || File(workDir, attachment.relativePath).isFile.also { exists ->
        if (!exists) log.warn("Skipping attachment {}: file no longer exists", attachment.relativePath)
    }
}
