/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

/**
 * A [TextFieldState] for the state-based fields (such as `OutlinedSecureTextField`, which replaces the deprecated
 * `PasswordVisualTransformation`, or the `BasicTextField(state)` overload) that stays in step with a hoisted [value]: edits go to [onValueChange], and a
 * [value] the caller changes itself (an async load, a reset) replaces the text.
 *
 * [SyncedText] remembers the last text both sides agreed on, so a [value] that lags behind fast typing is not
 * mistaken for a change from the caller and does not drop keystrokes.
 */
@Composable
fun rememberSyncedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = rememberTextFieldState(value)
    val synced = remember { SyncedText(value) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(state, value) {
        if (value != synced.text) {
            synced.text = value
            if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != synced.text) {
                synced.text = text
                currentOnValueChange(text)
            }
        }
    }
    return state
}

private class SyncedText(var text: String)
