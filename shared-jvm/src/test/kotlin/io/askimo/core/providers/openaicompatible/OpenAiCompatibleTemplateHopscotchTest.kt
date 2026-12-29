/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.openaicompatible

import io.askimo.core.providers.HttpVersion
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiCompatibleTemplateHopscotchTest {

    @Test
    fun `Hopscotch template uses the OpenAI-compatible router endpoint`() {
        val template = OpenAiCompatibleTemplate.HOPSCOTCH
        assertEquals("Hopscotch", template.displayName)
        assertEquals("HS", template.initials)
        assertEquals("https://api.hopscotchlabs.ai/v1", template.baseUrl)
        assertTrue(template.isApiKeyRequired)
        assertEquals("https://platform.hopscotchlabs.ai/keys", template.apiKeyUrl)
        assertEquals("provider.template.hopscotch.tagline", template.taglineKey)
        assertEquals("provider.template.hopscotch.help", template.helpTextKey)
        assertEquals(OpenAiApiMode.CHAT_COMPLETIONS, template.apiMode)
        assertEquals(HttpVersion.HTTP_2, template.httpVersion)
        assertNull(template.modelFetcher)
        assertNull(template.embeddingModelFetcher)
    }
}
