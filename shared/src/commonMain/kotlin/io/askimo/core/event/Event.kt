/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.event

import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Classification of events for routing and handling
 */
enum class EventType {
    /**
     * Events shown to end users in the UI (notifications, errors, success messages)
     */
    USER,

    /**
     * Events for internal component communication (not shown in UI)
     * Examples: ModelChangedEvent, ProjectIndexedEvent, MemorySummarizedEvent
     */
    INTERNAL,

    /**
     * Error events that need user attention (shown as error dialogs/notifications)
     */
    ERROR,
}

/** Surfaces where an event is eligible to appear. */
enum class EventPresentation {
    NONE,
    NOTIFICATION,
    TOAST,
    BOTH,
    ;

    val shouldShowNotification: Boolean
        get() = this == NOTIFICATION || this == BOTH

    val shouldShowToast: Boolean
        get() = this == TOAST || this == BOTH
}

/**
 * Where an event's toasts and notifications are shown when the app has several windows.
 * Data listeners are not affected: every window still receives every event.
 */
enum class EventScope {
    /** App-wide; shown only in the main window. */
    GLOBAL,

    /** Shown in the window it targets ([WindowTargetedEvent], [WorkspaceTargetedEvent]), else the main window. */
    WINDOW,
}

enum class EventSeverity {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

/** A localizable string reference that keeps event models independent of UI frameworks. */
data class EventText(
    val key: String,
    val arguments: List<String> = emptyList(),
)

/** A button on a toast; [tooltip] is shown on hover when set, e.g. the command the button runs. */
data class EventToastAction(
    val label: EventText,
    val event: Event,
    val tooltip: String? = null,
)

data class EventToastContent(
    val id: String,
    val title: EventText,
    val message: EventText,
    val severity: EventSeverity,
    val duration: Duration? = null,
    val action: EventToastAction? = null,
)

/**
 * Base interface for all events in the system.
 */
interface Event {
    /**
     * Type of event determines routing and visibility
     */
    val type: EventType get() = EventType.USER

    /**
     * Presentation policy is separate from bus routing. Existing user events remain visible in
     * notification history by default; internal and error events require explicit opt-in.
     */
    val presentation: EventPresentation
        get() = if (type == EventType.USER) EventPresentation.NOTIFICATION else EventPresentation.NONE

    /** Which window presents this event; see [EventScope]. */
    val scope: EventScope get() = EventScope.WINDOW

    /** Semantic importance shared by every surface that presents this event. */
    val severity: EventSeverity
        get() = EventSeverity.INFO

    /** Optional toast payload; events without one are not rendered by the toast host. */
    val toastContent: EventToastContent? get() = null

    /** When the event occurred */
    val timestamp: Instant

    /** Event source/category for filtering */
    val source: EventSource

    /** Get displayable details for this event */
    fun getDetails(): String
}

/**
 * Event sources/categories for organization and filtering
 */
enum class EventSource {
    SYSTEM,
}

/** An event posted from a UI action, tagged with the ID of the window it came from (`null` when unknown). */
interface WindowTargetedEvent : Event {
    val windowId: String?
}

/** An event about one workspace; shown in every window that shows that workspace (`null` when unknown). */
interface WorkspaceTargetedEvent : Event {
    val workspaceId: String?
}
