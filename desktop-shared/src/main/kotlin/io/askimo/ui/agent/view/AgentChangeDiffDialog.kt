/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.askimo.core.vcs.diff.truncation
import io.askimo.ui.agent.git.view.gitChangeCounts
import io.askimo.ui.agent.git.view.gitDiffView
import io.askimo.ui.agent.run.model.AgentChangeDiff
import io.askimo.ui.agent.run.state.AgentChangeReview
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** The changes an agent made to [path]: its content before the agent changed it compared with now. */
@Composable
internal fun agentChangeDiffDialog(
    review: AgentChangeReview,
    path: String,
    onDismiss: () -> Unit,
) {
    var diff by remember(path) { mutableStateOf<AgentChangeDiff?>(null) }
    LaunchedEffect(review, path) { diff = review.loadDiff(path) }

    AppComponents.scaffoldDialogFixedBody(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("agents.changes.diff.title", path)) },
    ) {
        when (val current = diff) {
            null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

            is AgentChangeDiff.Ready -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource("agents.changes.diff.subtitle"), style = AppTextStyles.caption)
                    gitChangeCounts(current.diff.added, current.diff.removed)
                }
                gitDiffView(
                    filePath = path,
                    patch = current.diff.patch,
                    truncation = current.diff.truncation(),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = Spacing.small),
                )
            }

            AgentChangeDiff.NoChanges -> diffMessage(stringResource("agents.changes.diff.noChanges"))

            AgentChangeDiff.Binary -> diffMessage(stringResource("agents.changes.diff.binary"))

            AgentChangeDiff.TooLarge -> diffMessage(stringResource("agents.changes.diff.tooLarge"))

            AgentChangeDiff.Unavailable -> diffMessage(stringResource("agents.changes.diff.unavailable"))
        }
    }
}

@Composable
private fun diffMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, style = AppTextStyles.caption)
    }
}
