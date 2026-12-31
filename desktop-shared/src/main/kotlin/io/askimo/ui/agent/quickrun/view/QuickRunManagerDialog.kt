/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

@Composable
internal fun quickRunManagerDialog(
    state: QuickRunPanelState,
    onDismiss: () -> Unit,
) {
    val quickRuns by state.quickRuns.collectAsState()

    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("quick-run-manager"),
        title = { Text(stringResource("quickRun.manager.title")) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                if (quickRuns.items.isEmpty()) {
                    Text(stringResource("quickRun.empty"), style = AppTextStyles.bodySecondary)
                } else {
                    quickRuns.items.forEachIndexed { index, quickRun ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = Spacing.small),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = quickRun.name,
                                style = AppTextStyles.body,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { state.requestEditQuickRun(quickRun.id) },
                                modifier = Modifier.testTag("quick-run-manager-edit-${quickRun.id}"),
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = stringResource("action.edit"),
                                )
                            }
                            IconButton(
                                onClick = { state.requestDeleteQuickRun(quickRun.id) },
                                modifier = Modifier.testTag("quick-run-manager-delete-${quickRun.id}"),
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource("action.delete"),
                                    tint = AppColors.destructiveIconColor(),
                                )
                            }
                        }
                        if (index < quickRuns.items.lastIndex) HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = state::requestAddQuickRun,
                modifier = Modifier.testTag("quick-run-manager-add"),
            ) {
                Text(stringResource("quickRun.action.add"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.close"))
            }
        },
    )
}
