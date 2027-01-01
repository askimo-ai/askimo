/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import java.util.Locale

/** The error a render reports when the Mermaid CLI is gone; the chart then shows its setup card. */
internal const val MERMAID_CLI_NOT_AVAILABLE = "mermaid_cli_not_available"

internal const val MERMAID_MIN_ZOOM = 0.5f
internal const val MERMAID_INITIAL_ZOOM = 0.5f
internal const val MERMAID_RESET_ZOOM = 1f

/** What the chart shows. */
internal enum class MermaidChartScreen {
    CHECKING_CLI,
    CLI_SETUP,
    RENDERING,
    ERROR,
    DIAGRAM,
    UNEXPECTED,
}

/** The zoom steps of the inline chart and of its full-screen window. */
internal enum class MermaidZoomScale(private val step: Float, private val max: Float) {
    INLINE(step = 0.1f, max = 3f),
    FULL_SCREEN(step = 0.2f, max = 5f),
    ;

    fun zoomIn(level: Float): Float = (level + step).coerceAtMost(max)

    fun zoomOut(level: Float): Float = (level - step).coerceAtLeast(MERMAID_MIN_ZOOM)
}

internal fun mermaidChartScreen(isCliAvailable: Boolean?, isLoading: Boolean, error: String?, hasImage: Boolean): MermaidChartScreen = when {
    isCliAvailable == null -> MermaidChartScreen.CHECKING_CLI
    !isCliAvailable -> MermaidChartScreen.CLI_SETUP
    isLoading -> MermaidChartScreen.RENDERING
    error != null && error != MERMAID_CLI_NOT_AVAILABLE -> MermaidChartScreen.ERROR
    hasImage -> MermaidChartScreen.DIAGRAM
    else -> MermaidChartScreen.UNEXPECTED
}

/** The Mermaid theme: the one the diagram names, or `dark` or `default` to match the app. */
internal fun mermaidTheme(requested: String, isDarkMode: Boolean): String = when {
    requested.isNotEmpty() && requested.lowercase() != "default" -> requested.lowercase()
    isDarkMode -> "dark"
    else -> "default"
}

/** `#rrggbb` for color components between 0 and 1. */
internal fun mermaidHexColor(red: Float, green: Float, blue: Float): String = "#%02x%02x%02x".format(Locale.ROOT, (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

internal fun mermaidCacheKey(diagram: String, theme: String, backgroundColor: String): String = "$diagram|$theme|$backgroundColor".hashCode().toString()

/**
 * Asks the AI model to fix a diagram that failed to render. Every earlier [attempts] (diagram and error) is
 * listed, so the model can't return a version that already failed.
 */
internal fun mermaidFixPrompt(attempts: List<Pair<String, String>>, originalDiagram: String): String {
    val history = attempts.mapIndexed { index, (diagram, error) ->
        "ATTEMPT ${index + 1}:\nDIAGRAM:\n$diagram\n\nERROR:\n$error"
    }.joinToString("\n\n")
    val intro = listOf(
        "The following Mermaid diagram has failed to render across ${attempts.size} attempt(s).",
        "Here is the FULL history of every version tried and the error it produced.",
        "You MUST NOT produce a diagram identical or equivalent to any version below — doing so will result in the same error repeating.",
    ).joinToString("\n")
    return listOf(
        intro,
        history,
        "ORIGINAL DIAGRAM (for reference only — do not return this verbatim):\n$originalDiagram",
        MERMAID_FIX_RULES,
        "Please fix the diagram syntax and return ONLY the corrected Mermaid diagram code, with no explanation, no markdown fences, and no extra text.",
    ).joinToString("\n\n")
}

private val MERMAID_FIX_RULES = """
        Rules you MUST follow when fixing:
        1. Emoji characters inside node labels are NOT supported — remove all emojis
        2. Edge/link labels (inside `|...|`) with parentheses, colons, or slashes MUST be quoted:
           BAD:  -->|1. User Input (Query)| B
           GOOD: -->|"1. User Input (Query)"| B
        3. subgraph titles MUST use ONLY the `id["Title"]` form — no unquoted text before the bracket:
           BAD:  subgraph Core Logic / Business Services["Core Logic"]
           GOOD: subgraph CoreLogic["Core Logic / Business Services"]
        4. Node labels with colons, parentheses, or ampersands MUST be double-quoted:
           BAD:  B{Presentation Layer: Desktop UI}
           GOOD: B{"Presentation Layer: Desktop UI"}
        5. Cylinder/database nodes `[(Label)]` — label MUST be plain text, NOT a quoted string:
           BAD:  F1[( "AI Provider API: OpenAI" )]
           GOOD: F1[(AI Provider API OpenAI)]
        6. Do NOT use `style`, `classDef`, or `class` styling directives — remove them entirely
        6b. If the diagram uses `requirementDiagram` or any other unsupported type (error says "UnknownDiagramError" or "No diagram type detected"), convert it to a supported equivalent — use `flowchart TD` to represent requirements as nodes and edges
        7. Comments MUST use `%%` (double percent) on their OWN line — never after a statement, never single `%`:
           BAD:  % Data/Flow Connections  or  A --> B; %% comment
           GOOD: %% Data/Flow Connections  (on its own line)
        8. subgraph IDs MUST be unique and MUST NOT match any node ID, AND no edge inside a subgraph may use the subgraph's own ID as source or target — all cause cycle errors:
           BAD:  subgraph D["Core Service Layer"] ... D --> R1  (D is both subgraph ID and edge source)
           BAD:  E_Models["label"] ... subgraph E_Models ... E_Models --> F1
           GOOD: subgraph ServiceLayer["Core Service Layer"] ... SvcNode --> R1  (ServiceLayer never used as node/edge endpoint)
        9. An edge can only carry ONE label — never chain two label syntaxes on the same edge:
           BAD:  A -- "label1" --> |"label2"| B
           GOOD: A -->|"label1"| B   or   A -- "label1" --> B
        10. Do NOT change the diagram type unless it is itself invalid
""".trimIndent()

private val CODE_FENCE_START = Regex("""^```(?:mermaid)?\s*\n?""")
private val CODE_FENCE_END = Regex("""\n?```\s*$""")

/** The AI's diagram without the code fences it sometimes adds. */
internal fun cleanAiDiagram(reply: String): String = reply.replace(CODE_FENCE_START, "").replace(CODE_FENCE_END, "").trim()
