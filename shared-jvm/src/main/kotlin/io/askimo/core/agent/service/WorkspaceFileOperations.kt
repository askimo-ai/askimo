/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.service

import java.io.File

/** The file tree's changes to workspace files: rename, delete, duplicate and create. */
object WorkspaceFileOperations {
    /** Renames [file] to [newName] in its folder. Returns the renamed file, or null when the rename failed. */
    fun rename(file: File, newName: String): File? {
        val dest = File(file.parentFile, newName)
        return dest.takeIf { file.renameTo(it) }
    }

    /** Deletes [file], with everything in it for a folder. Returns false when something couldn't be deleted. */
    fun delete(file: File): Boolean = file.deleteRecursively()

    /** Copies [file] next to itself as "name copy.ext", or "name copy 2.ext" and up when that exists. Returns the copy. */
    fun duplicate(file: File): File {
        val baseName = file.nameWithoutExtension
        val ext = if (file.extension.isNotEmpty()) ".${file.extension}" else ""
        var dest = File(file.parentFile, "$baseName copy$ext")
        var i = 2
        while (dest.exists()) {
            dest = File(file.parentFile, "$baseName copy $i$ext")
            i++
        }
        file.copyTo(dest)
        return dest
    }

    /** Creates the folder or empty file [name] in [parentDir], with any missing folders on the way. */
    fun create(parentDir: File, name: String, isFolder: Boolean) {
        val file = File(parentDir, name)
        if (isFolder) {
            file.mkdirs()
        } else {
            file.parentFile?.mkdirs()
            file.createNewFile()
        }
    }
}
