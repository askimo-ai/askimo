/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.telemetry.LlmInstanceStats
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class TokenUsageChartCardTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    private fun ComposeUiTest.show(total: Long, calls: Int, models: List<LlmInstanceStats>, period: TokenUsagePeriod) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                tokenUsageChartCard(total, calls, models, period)
            }
        }
        waitForIdle()
    }

    private fun stat(key: String, model: String, tokens: Long, calls: Int) = LlmInstanceStats(instanceKey = key, provider = "ignored", model = model, calls = calls, tokens = tokens, avgDurationMs = 0, errors = 0)

    @Test
    fun `zero tokens displays the selected period empty message`() {
        val periods = listOf(
            TokenUsagePeriod.Past24Hours,
            TokenUsagePeriod.PastWeek,
            TokenUsagePeriod.PastMonth,
            TokenUsagePeriod.Custom(Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z")),
        )
        periods.forEach { period ->
            runComposeUiTest {
                show(0, 2, listOf(stat("openai:one", "hidden", 10, 2)), period)
                onAllNodesWithText(text(period.emptyKey)).assertCountEquals(1)
                onAllNodesWithText("hidden").assertCountEquals(0)
                onAllNodesWithText(text("discover.tokens.stat.tokens")).assertCountEquals(0)
            }
        }
    }

    @Test
    fun `models retain order labels percentages and call counts`() = runComposeUiTest {
        show(
            1_000,
            9,
            listOf(
                stat("openai:first", "123e4567-e89b-12d3-a456-426614174000:model-a", 666, 4),
                stat("anthropic:second", "", 333, 3),
                stat("local:third", "vendor:model-c", 1, 2),
            ),
            TokenUsagePeriod.PastWeek,
        )
        onAllNodesWithText("model-a").assertCountEquals(2)
        onAllNodesWithText("Anthropic", useUnmergedTree = true).assertCountEquals(2)
        onAllNodesWithText("vendor:model-c").assertCountEquals(1)
        onAllNodesWithText("${LocalizationManager.formatDouble(1.0, 1)}K").assertCountEquals(1)
        onAllNodesWithText("66%").assertCountEquals(1)
        onAllNodesWithText("33%").assertCountEquals(1)
        onAllNodesWithText("0%").assertCountEquals(1)
        onAllNodesWithText(LocalizationManager.getString("discover.tokens.calls", LocalizationManager.formatNumber(4))).assertCountEquals(1)
        val first = onNodeWithText("66%").getUnclippedBoundsInRoot()
        val second = onNodeWithText("33%").getUnclippedBoundsInRoot()
        val third = onNodeWithText("0%").getUnclippedBoundsInRoot()
        assertTrue(first.top < second.top && second.top < third.top)
    }

    @Test
    fun `nonzero total without models shows empty top model placeholder`() = runComposeUiTest {
        show(42, 1, emptyList(), TokenUsagePeriod.PastMonth)
        onAllNodesWithText("—").assertCountEquals(1)
        onAllNodesWithText(text("discover.tokens.stat.top_model")).assertCountEquals(1)
    }

    @Test
    fun `blank top model falls back to provider name`() = runComposeUiTest {
        show(5, 1, listOf(stat("openai:instance", "", 5, 1)), TokenUsagePeriod.PastWeek)
        onAllNodesWithText("Openai", useUnmergedTree = true).assertCountEquals(3)
    }
}
