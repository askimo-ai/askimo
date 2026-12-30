/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.menu

import io.askimo.ui.agent.model.AgentMenuState
import java.awt.Menu
import java.awt.MenuItem

/**
 * A run of items in a native [menu], starting at [start], rebuilt from the Agent menu state. The items before
 * [start] must not change, and each menu holds at most one section.
 */
internal class AwtMenuSection(
    private val menu: Menu,
    private val start: Int,
    private val build: (AgentMenuState) -> List<MenuEntry>,
) {
    private var count = 0
    private var signature: List<Any?>? = null

    /** Replaces the section's items, unless they would come out the same. */
    fun update(state: AgentMenuState) {
        val entries = build(state)
        val newSignature = entries.signature()
        if (newSignature == signature) return
        repeat(count) { menu.remove(start) }
        entries.forEachIndexed { offset, entry -> menu.insert(entry.toAwtMenuItem(), start + offset) }
        count = entries.size
        signature = newSignature
    }
}

/** What an entry looks like, without its click handler. */
internal fun List<MenuEntry>.signature(): List<Any?> = map { entry ->
    when (entry) {
        is MenuEntry.Action -> listOf(entry.label, entry.shortcut, entry.isEnabled, entry.isChecked)
        is MenuEntry.Submenu -> listOf(entry.label, entry.isEnabled, entry.entries.signature())
        MenuEntry.Separator -> MenuEntry.Separator
    }
}

private fun MenuEntry.toAwtMenuItem(): MenuItem = when (this) {
    is MenuEntry.Action -> {
        // Same check-mark convention as the other native toggle items.
        val checkPrefix = when (isChecked) {
            true -> "✓ "
            false -> "  "
            null -> ""
        }
        val item = MenuItem(checkPrefix + label, shortcut?.awtMenuShortcut())
        item.isEnabled = isEnabled
        item.addActionListener { onClick() }
        item
    }

    is MenuEntry.Submenu -> {
        val submenu = Menu(label)
        submenu.isEnabled = isEnabled
        entries.forEach { submenu.add(it.toAwtMenuItem()) }
        submenu
    }

    // AWT draws an item labeled "-" as a separator (Menu.addSeparator does the same).
    MenuEntry.Separator -> MenuItem("-")
}
