/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.Spacing

@Composable
internal fun severityCard(
    severity: EventSeverity,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val accentColor = AppColors.eventSeverityAccentColor(severity)
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(ToastConstants.CARD_CORNER_RADIUS),
        colors = CardDefaults.cardColors(
            containerColor = AppColors.eventSeverityContainerColor(severity),
            contentColor = AppColors.contentColorFor(AppColors.Elevation.RAISED),
        ),
        border = BorderStroke(
            width = ToastConstants.SEVERITY_BORDER_WIDTH_DP.dp,
            color = accentColor.copy(alpha = ToastConstants.SEVERITY_BORDER_ALPHA),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = AppColors.popupElevation),
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(ToastConstants.SEVERITY_ACCENT_WIDTH_DP.dp)
                    .background(accentColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(Spacing.medium),
                content = content,
            )
        }
    }
}
