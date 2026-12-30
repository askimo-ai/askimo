/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.view

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed

/**
 * Waits for the next press and returns where it was released when it is a primary-button click that
 * stayed within touch slop, or null for any other gesture. It watches the initial pass and consumes
 * nothing, so the children of the area still get the click.
 */
internal suspend fun AwaitPointerEventScope.awaitPrimaryClickPosition(): Offset? {
    var event = awaitPointerEvent(PointerEventPass.Initial)
    while (event.type != PointerEventType.Press) {
        event = awaitPointerEvent(PointerEventPass.Initial)
    }
    val down = event.changes.firstOrNull()
    if (!event.buttons.isPrimaryPressed || down == null) return null
    var upEvent = awaitPointerEvent(PointerEventPass.Initial)
    while (
        upEvent.type != PointerEventType.Release &&
        upEvent.changes.any { it.id == down.id && it.pressed }
    ) {
        upEvent = awaitPointerEvent(PointerEventPass.Initial)
    }
    val up = upEvent.changes.firstOrNull { it.id == down.id }
    if (upEvent.type != PointerEventType.Release || up == null) return null
    return up.position.takeIf { (it - down.position).getDistance() <= viewConfiguration.touchSlop }
}
