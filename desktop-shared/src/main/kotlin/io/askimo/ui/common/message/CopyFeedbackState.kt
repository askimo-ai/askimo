/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** The "Copied" badge shown for two seconds after copying a message. */
internal class CopyFeedbackState(private val scope: CoroutineScope) {
    var isVisible by mutableStateOf(false)
        private set

    fun show() {
        isVisible = true
        scope.launch {
            delay(2000.milliseconds)
            isVisible = false
        }
    }
}

@Composable
internal fun rememberCopyFeedback(): CopyFeedbackState {
    val scope = rememberCoroutineScope()
    return remember(scope) { CopyFeedbackState(scope) }
}
