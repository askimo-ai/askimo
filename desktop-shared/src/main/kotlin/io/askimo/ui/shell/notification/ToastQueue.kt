/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import io.askimo.core.event.EventToastContent

internal data class ToastQueueSnapshot(
    val visible: List<EventToastContent>,
    val pending: List<EventToastContent>,
)

internal class ToastQueue(
    private val maxVisible: Int = ToastConstants.MAX_VISIBLE_TOASTS,
) {
    private val visible = mutableListOf<EventToastContent>()
    private val pending = mutableListOf<EventToastContent>()

    init {
        require(maxVisible > 0) { "At least one visible toast slot is required." }
    }

    fun enqueue(content: EventToastContent) {
        val visibleIndex = visible.indexOfFirst { it.id == content.id }
        if (visibleIndex >= 0) {
            visible[visibleIndex] = content
            return
        }

        val pendingIndex = pending.indexOfFirst { it.id == content.id }
        if (pendingIndex >= 0) {
            pending[pendingIndex] = content
            return
        }

        if (visible.size < maxVisible) {
            visible.add(content)
        } else {
            pending.add(content)
        }
    }

    fun dismiss(id: String) {
        val wasVisible = visible.removeAll { it.id == id }
        if (!wasVisible) {
            pending.removeAll { it.id == id }
            return
        }

        while (visible.size < maxVisible && pending.isNotEmpty()) {
            visible.add(pending.removeAt(0))
        }
    }

    fun snapshot(): ToastQueueSnapshot = ToastQueueSnapshot(
        visible = visible.toList(),
        pending = pending.toList(),
    )
}
