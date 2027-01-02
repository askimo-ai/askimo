/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.user

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.user.domain.UserProfile
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class UserProfileDialogUiTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `saving merges interests and preserves unrelated profile preferences`() = runComposeUiTest {
        val original = UserProfile(
            id = "user",
            name = "Ada Lovelace",
            email = "ada@example.test",
            interests = listOf("science", "Pottery"),
            preferences = mapOf("color" to "blue"),
        )
        var saved: UserProfile? = null
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                userProfileDialog(original, onDismiss = {}, onSave = { saved = it })
            }
        }
        onNodeWithText("AL").assertExists()
        onNodeWithText(text("user.profile.email")).performTextClearance()
        onNodeWithText(text("user.interest.science")).performScrollTo().performClick()
        onNodeWithText(text("user.interest.music")).performScrollTo().performClick()
        onNodeWithText(text("user.profile.interests.custom")).performScrollTo().performTextClearance()
        onNodeWithText(text("user.profile.interests.custom")).performTextInput("Pottery, Music, Pottery, ")
        onNodeWithText(text("action.save")).performClick()
        val result = requireNotNull(saved)
        assertNull(result.email)
        assertEquals(setOf("music", "Pottery", "Music"), result.interests.toSet())
        assertEquals(3, result.interests.size)
        assertEquals(original.preferences, result.preferences)
        assertEquals(original.id, result.id)
    }
}
