/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun appShellHeaderHeight(): Dp = maxOf(48.dp, (48f * LocalFontScale.current).dp) + Spacing.large * 2
