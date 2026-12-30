/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.domain.AgentKind
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles

@Composable
internal fun agentIdentityBadge(
    kind: AgentKind,
    readiness: AgentReadiness?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(5.dp)
    val badgeColors = AppColors.categoricalColors(AppColors.CategoricalHue.at(kind.ordinal))

    Box(
        modifier = modifier
            .size(width = 28.dp, height = 24.dp)
            .clip(shape)
            .background(badgeColors.fill),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = kind.shortName,
            style = AppTextStyles.hint,
            color = badgeColors.onFill,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(8.dp)
                .background(agentReadinessDotColor(readiness), CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
        )
    }
}
