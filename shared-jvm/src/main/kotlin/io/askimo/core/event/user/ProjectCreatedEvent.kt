/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.event.user

import io.askimo.core.event.Event
import io.askimo.core.event.EventPresentation
import io.askimo.core.event.EventSeverity
import io.askimo.core.event.EventSource
import io.askimo.core.event.EventText
import io.askimo.core.event.EventToastContent
import io.askimo.core.event.EventType
import kotlin.time.Clock
import kotlin.time.Instant

/** The user created a project; shown as a toast only, not kept in the notification list. */
data class ProjectCreatedEvent(
    val projectId: String,
    val projectName: String,
    override val timestamp: Instant = Clock.System.now(),
) : Event {
    override val source: EventSource = EventSource.SYSTEM
    override val type: EventType = EventType.USER
    override val presentation: EventPresentation = EventPresentation.TOAST
    override val severity: EventSeverity = EventSeverity.SUCCESS

    override val toastContent: EventToastContent
        get() = EventToastContent(
            id = "project_created_$projectId",
            title = EventText("project.created.toast.title"),
            message = EventText("project.created.toast.message", listOf(projectName)),
            severity = severity,
        )

    override fun getDetails(): String = "Project '$projectName' created"
}
