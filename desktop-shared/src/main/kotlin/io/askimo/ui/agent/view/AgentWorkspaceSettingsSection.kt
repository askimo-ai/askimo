/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.askimo.core.config.AppConfig
import io.askimo.core.config.EditorConfig
import io.askimo.core.vcs.WorkspaceVcsStatus
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences

@Composable
fun agentWorkspaceSettingsSection() {
    var config by remember { mutableStateOf(AppConfig.editor) }
    val scrollState = rememberScrollState()

    fun update(field: String, value: Int) {
        AppConfig.updateField("editor.$field", value)
        config = AppConfig.editor
        if (field == "maxEditableFileSizeKb") {
            AgentWorkspaceDocumentSessions.invalidateCleanSessions()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(
                        start = Spacing.extraLarge,
                        top = Spacing.extraLarge,
                        bottom = Spacing.extraLarge,
                        end = Spacing.scrollbarGutter,
                    ),
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                Text(
                    text = stringResource("settings.editor.title"),
                    style = AppTextStyles.pageTitle,
                )
                Text(
                    text = stringResource("settings.editor.description"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                editorSettingsGroup(stringResource("settings.editor.files.title")) {
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.max.editable.file.size.label"),
                        hint = stringResource("settings.editor.max.editable.file.size.hint"),
                        value = config.maxEditableFileSizeKb,
                        minValue = EditorConfig.MIN_FILE_SIZE_KB,
                        maxValue = EditorConfig.MAX_FILE_SIZE_KB,
                        onValueChange = { update("maxEditableFileSizeKb", it) },
                    )
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.max.syntax.highlight.size.label"),
                        hint = stringResource("settings.editor.max.syntax.highlight.size.hint"),
                        value = config.maxSyntaxHighlightFileSizeKb,
                        minValue = EditorConfig.MIN_FILE_SIZE_KB,
                        maxValue = EditorConfig.MAX_FILE_SIZE_KB,
                        onValueChange = { update("maxSyntaxHighlightFileSizeKb", it) },
                    )
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.max.search.matches.label"),
                        hint = stringResource("settings.editor.max.search.matches.hint"),
                        value = config.maxSearchMatches,
                        minValue = EditorConfig.MIN_SEARCH_MATCHES,
                        maxValue = EditorConfig.MAX_SEARCH_MATCHES,
                        onValueChange = { update("maxSearchMatches", it) },
                    )
                }

                editorSettingsGroup(stringResource("settings.editor.history.title")) {
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.undo.grouping.label"),
                        hint = stringResource("settings.editor.undo.grouping.hint"),
                        value = config.undoGroupingMillis,
                        minValue = EditorConfig.MIN_UNDO_GROUPING_MILLIS,
                        maxValue = EditorConfig.MAX_UNDO_GROUPING_MILLIS,
                        onValueChange = { update("undoGroupingMillis", it) },
                    )
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.undo.history.limit.label"),
                        hint = stringResource("settings.editor.undo.history.limit.hint"),
                        value = config.undoHistoryLimit,
                        minValue = EditorConfig.MIN_UNDO_HISTORY_LIMIT,
                        maxValue = EditorConfig.MAX_UNDO_HISTORY_LIMIT,
                        onValueChange = { update("undoHistoryLimit", it) },
                    )
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.undo.history.max.chars.label"),
                        hint = stringResource("settings.editor.undo.history.max.chars.hint"),
                        value = config.undoHistoryMaxChars,
                        minValue = EditorConfig.MIN_UNDO_HISTORY_MAX_CHARS,
                        maxValue = EditorConfig.MAX_UNDO_HISTORY_MAX_CHARS,
                        onValueChange = { update("undoHistoryMaxChars", it) },
                    )
                }

                editorSettingsGroup(stringResource("settings.editor.saving.title")) {
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.autosave.delay.label"),
                        hint = stringResource("settings.editor.autosave.delay.hint"),
                        value = config.autosaveDelayMillis,
                        minValue = EditorConfig.MIN_AUTOSAVE_DELAY_MILLIS,
                        maxValue = EditorConfig.MAX_AUTOSAVE_DELAY_MILLIS,
                        onValueChange = { update("autosaveDelayMillis", it) },
                    )
                    AppComponents.settingsIntField(
                        label = stringResource("settings.editor.external.change.poll.label"),
                        hint = stringResource("settings.editor.external.change.poll.hint"),
                        value = config.externalChangePollMillis,
                        minValue = EditorConfig.MIN_EXTERNAL_CHANGE_POLL_MILLIS,
                        maxValue = EditorConfig.MAX_EXTERNAL_CHANGE_POLL_MILLIS,
                        onValueChange = { update("externalChangePollMillis", it) },
                    )
                }

                editorSettingsGroup(stringResource("settings.editor.git.title")) {
                    val isGitStatusEnabled by WorkspaceVcsStatus.enabled.collectAsState()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                        ) {
                            Text(
                                text = stringResource("settings.editor.git.status.label"),
                                style = AppTextStyles.body,
                            )
                            Text(
                                text = stringResource("settings.editor.git.status.hint"),
                                style = AppTextStyles.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = isGitStatusEnabled,
                            onCheckedChange = WorkspaceVcsStatus::setEnabled,
                        )
                    }
                }
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun editorSettingsGroup(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            Text(text = title, style = AppTextStyles.sectionTitle)
            content()
        }
    }
}
