/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

@Composable
fun aiMessageEditDialog(
    message: ChatMessageDTO,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val textFieldState = rememberTextFieldState(message.content)
    val textScrollState = rememberScrollState()

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 950.dp,
        maxHeightFraction = 0.9f,
        title = {
            Text(
                text = stringResource("message.ai.edit"),
            )
        },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
            Spacer(modifier = Modifier.width(Spacing.small))

            primaryButton(
                onClick = {
                    onSave(textFieldState.text.toString())
                    onDismiss()
                },
            ) {
                Text(stringResource("action.save"))
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp),
        ) {
            OutlinedTextField(
                state = textFieldState,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(end = Spacing.medium),
                textStyle = AppTextStyles.body,
                colors = AppColors.outlinedTextFieldColors(),
                label = { Text(stringResource("message.ai.edit.content.label")) },
                scrollState = textScrollState,
            )

            VerticalScrollbar(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight(),
                adapter = rememberScrollbarAdapter(textScrollState),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}
