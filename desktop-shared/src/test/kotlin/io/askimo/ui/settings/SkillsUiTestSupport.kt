/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import io.askimo.core.i18n.LocalizationManager

/**
 * Non-composable stand-in for the UI's `stringResource`, so a test can read a label outside of
 * `setContent` (for example to find a node by its text).
 */
internal fun stringResource(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)
