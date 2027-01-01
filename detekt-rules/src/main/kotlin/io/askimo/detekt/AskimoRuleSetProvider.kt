/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import dev.detekt.api.Config
import dev.detekt.api.RuleName
import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

class AskimoRuleSetProvider : RuleSetProvider {
    override val ruleSetId: RuleSetId = RuleSetId("askimo")

    override fun instance(): RuleSet = RuleSet(
        id = ruleSetId,
        rules = mapOf(
            RuleName("ButtonLabelTypography") to { config: Config ->
                ButtonLabelTypography(config)
            },
            RuleName("DesignDocReference") to { config: Config ->
                DesignDocReference(config)
            },
            RuleName("DialogTitleTypography") to { config: Config ->
                DialogTitleTypography(config)
            },
            RuleName("HardcodedTypography") to { config: Config ->
                HardcodedTypography(config)
            },
            RuleName("NestedScrollInScrollingWrapper") to { config: Config ->
                NestedScrollInScrollingWrapper(config)
            },
            RuleName("NullKeyTriggeredEffect") to { config: Config ->
                NullKeyTriggeredEffect(config)
            },
            RuleName("RawDialogButton") to { config: Config ->
                RawDialogButton(config)
            },
            RuleName("RememberCoroutineScopeInConditionalComposable") to { config: Config ->
                RememberCoroutineScopeInConditionalComposable(config)
            },
            RuleName("SingleLineTextFieldKeyEvent") to { config: Config ->
                SingleLineTextFieldKeyEvent(config)
            },
            RuleName("UnsafeLaunchInStreamingCallback") to { config: Config ->
                UnsafeLaunchInStreamingCallback(config)
            },
            RuleName("UnthemedMenuItems") to { config: Config ->
                UnthemedMenuItems(config)
            },
        ),
    )
}
