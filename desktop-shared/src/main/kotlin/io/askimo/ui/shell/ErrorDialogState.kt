/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

/**
 * Holds the state for the global error dialog triggered by application-wide error events.
 */
data class ErrorDialogState(
    val isVisible: Boolean = false,
    val title: String = "",
    val message: String = "",
    val linkText: String? = null,
    val linkUrl: String? = null,
    val details: String? = null,
    /** Label for an optional in-dialog action button (e.g. "Configure Provider"). */
    val actionLabel: String? = null,
    /** Callback invoked when the user clicks the action button. The dialog is dismissed before this runs. */
    val action: (() -> Unit)? = null,
)
