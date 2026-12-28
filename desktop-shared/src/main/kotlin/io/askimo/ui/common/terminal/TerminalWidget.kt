/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.terminal

import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.TerminalColor
import com.jediterm.terminal.TextStyle
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import java.awt.Color
import java.awt.Dimension
import java.io.File
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JScrollBar
import javax.swing.UIManager
import javax.swing.plaf.basic.BasicScrollBarUI

/**
 * Creates and configures a JediTerm terminal widget with theme colors.
 */
internal fun createTerminalWidget(
    backgroundColor: Color,
    foregroundColor: Color,
    workDir: String,
    windowId: String?,
): JediTermWidget = createTerminalWidget(
    backgroundColor = backgroundColor,
    foregroundColor = foregroundColor,
    workDir = workDir,
    connector = createTtyConnector(workDir),
    windowId = windowId,
)

internal fun createTerminalWidget(
    backgroundColor: Color,
    foregroundColor: Color,
    workDir: String,
    connector: PtyTtyConnector,
    windowId: String?,
): JediTermWidget {
    val settingsProvider = terminalSettingsProvider(backgroundColor, foregroundColor)

    return JediTermWidget(settingsProvider).apply {
        this.ttyConnector = connector
        addHyperlinkFilter(TerminalLinkFilter(File(workDir), connector.pid, windowId))

        // Force initial size to prevent buffer errors
        // This ensures the terminal buffer is properly initialized before rendering
        try {
            terminalPanel?.setSize(800, 600)

            // Apply theme colors to scrollbar
            terminalPanel?.let { panel ->
                applyThemeToScrollBar(panel, backgroundColor, foregroundColor)
            }
        } catch (_: Exception) {
            // Ignore if setting size fails
        }
    }
}

internal fun terminalSettingsProvider(backgroundColor: Color, foregroundColor: Color): DefaultSettingsProvider = object : DefaultSettingsProvider() {
    private val hyperlinkColor = com.jediterm.core.Color(0x56, 0xA8, 0xFF)

    override fun getDefaultBackground(): TerminalColor = TerminalColor {
        com.jediterm.core.Color(backgroundColor.red, backgroundColor.green, backgroundColor.blue)
    }

    override fun getDefaultForeground(): TerminalColor = TerminalColor {
        com.jediterm.core.Color(foregroundColor.red, foregroundColor.green, foregroundColor.blue)
    }

    // JediTerm still seeds StyleState (and so the cursor colors) from this deprecated method,
    // whose default is black on white; without it the cursor stays black in dark mode.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getDefaultStyle(): TextStyle = TextStyle(getDefaultForeground(), getDefaultBackground())

    override fun getHyperlinkColor(): TextStyle = TextStyle(TerminalColor { hyperlinkColor }, null)

    override fun getHyperlinkHighlightingMode(): HyperlinkStyle.HighlightMode = HyperlinkStyle.HighlightMode.HOVER

    // Enable antialiasing for better text rendering
    override fun useAntialiasing(): Boolean = true

    // CRITICAL: Disable copy on select - this prevents automatic selection behavior
    override fun copyOnSelect(): Boolean = false

    // CRITICAL: Disable paste on middle mouse button
    override fun pasteOnMiddleMouseClick(): Boolean = false

    // Don't fill character backgrounds to prevent grid effect
    override fun shouldFillCharacterBackgroundIncludingLineSpacing(): Boolean = false

    // Set proper buffer size to prevent out of bounds errors
    override fun getBufferMaxLinesCount(): Int = 10000
}

/**
 * Applies theme colors to JediTerm's scrollbar and other UI components.
 */
private fun applyThemeToScrollBar(panel: JComponent, bgColor: Color, fgColor: Color) {
    try {
        // Find and style the vertical scrollbar
        for (component in panel.components) {
            if (component is JScrollBar) {
                component.apply {
                    background = bgColor
                    foreground = fgColor

                    // Custom scrollbar UI with theme colors
                    setUI(object : BasicScrollBarUI() {
                        override fun configureScrollBarColors() {
                            // Thumb color (the draggable part)
                            thumbColor = Color(
                                (fgColor.red * 0.3 + bgColor.red * 0.7).toInt(),
                                (fgColor.green * 0.3 + bgColor.green * 0.7).toInt(),
                                (fgColor.blue * 0.3 + bgColor.blue * 0.7).toInt(),
                            )
                            thumbDarkShadowColor = thumbColor
                            thumbHighlightColor = thumbColor
                            thumbLightShadowColor = thumbColor

                            // Track color (the background)
                            trackColor = bgColor
                            trackHighlightColor = bgColor
                        }

                        override fun createDecreaseButton(orientation: Int) = JButton().apply { preferredSize = Dimension(0, 0) }

                        override fun createIncreaseButton(orientation: Int) = JButton().apply { preferredSize = Dimension(0, 0) }
                    })
                }
            }
        }

        // Calculate outline/border color (similar to AppComponents.outlineVariant)
        val outlineColor = Color(
            (fgColor.red * 0.15 + bgColor.red * 0.85).toInt(),
            (fgColor.green * 0.15 + bgColor.green * 0.85).toInt(),
            (fgColor.blue * 0.15 + bgColor.blue * 0.85).toInt(),
        )

        // Calculate surfaceVariant color (for text field background)
        val surfaceVariantColor = Color(
            (fgColor.red * 0.08 + bgColor.red * 0.92).toInt(),
            (fgColor.green * 0.08 + bgColor.green * 0.92).toInt(),
            (fgColor.blue * 0.08 + bgColor.blue * 0.92).toInt(),
        )

        // Calculate button background (subtle)
        val buttonBgColor = Color(
            (fgColor.red * 0.12 + bgColor.red * 0.88).toInt(),
            (fgColor.green * 0.12 + bgColor.green * 0.88).toInt(),
            (fgColor.blue * 0.12 + bgColor.blue * 0.88).toInt(),
        )

        // Set UIManager defaults for find dialog and other components
        UIManager.put("TextField.background", surfaceVariantColor)
        UIManager.put("TextField.foreground", fgColor)
        UIManager.put("TextField.caretForeground", fgColor)
        UIManager.put("TextField.border", BorderFactory.createLineBorder(outlineColor, 1))

        UIManager.put("Panel.background", bgColor)
        UIManager.put("Panel.foreground", fgColor)

        UIManager.put("Button.background", buttonBgColor)
        UIManager.put("Button.foreground", fgColor)

        // Checkbox styling for "Ignore Case" checkbox in find dialog
        UIManager.put("CheckBox.background", bgColor)
        UIManager.put("CheckBox.foreground", fgColor)
        UIManager.put("CheckBox.select", fgColor) // Checkmark color
        UIManager.put("CheckBox.border", BorderFactory.createLineBorder(outlineColor, 1))

        // Label styling (for "Find:" label)
        UIManager.put("Label.background", bgColor)
        UIManager.put("Label.foreground", fgColor)
    } catch (_: Exception) {
        // Ignore if theming fails
    }
}
