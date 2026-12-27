/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.dialog

import java.io.File
import javax.swing.JFileChooser

/** Shows a folder chooser starting at [currentPath]; returns the chosen folder or null when cancelled. */
internal fun chooseWorkspaceDirectory(currentPath: String, dialogTitle: String): File? {
    val chooser = JFileChooser().apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        currentDirectory = File(currentPath)
        this.dialogTitle = dialogTitle
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}
