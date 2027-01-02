/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import io.askimo.core.error.AppError
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ProviderInstanceSavedEvent
import io.askimo.core.providers.ChatModelFactory
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.ProviderInstanceService
import io.askimo.core.providers.ProviderRegistry
import io.askimo.core.providers.openai.OpenAiSettings
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@AskimoTestHome
class ProviderWizardSaveTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val originalFactory = requireNotNull(ProviderRegistry.getFactory(ModelProvider.OPENAI))
    private val factory = mock<ChatModelFactory<OpenAiSettings>>()
    private val service = mock<ProviderInstanceService>()
    private val closed = CompletableDeferred<Unit>()
    private lateinit var wizard: ProviderWizardViewModel

    @BeforeEach
    fun setUp() {
        whenever(factory.defaultSettings()).thenReturn(OpenAiSettings(apiKey = "test-key"))
        whenever(factory.availableModels(any())).thenReturn(emptyList())
        whenever(service.isDisplayNameAvailable(any(), anyOrNull())).thenReturn(true)
        ProviderRegistry.register(ModelProvider.OPENAI, factory)
        wizard = ProviderWizardViewModel(scope, service) { closed.complete(Unit) }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        ProviderRegistry.register(ModelProvider.OPENAI, originalFactory)
    }

    @Test
    fun `adding saves selected model and emits instance event`() = runBlocking {
        whenever(service.add(any())).thenAnswer { invocation -> Result.success(invocation.getArgument<ProviderInstance>(0)) }
        wizard.initAddMode()
        wizard.selectProviderTypeForNewInstance(ModelProvider.OPENAI)
        wizard.updateNewInstanceDisplayName("Work")
        wizard.selectModelForNewProvider("model-one")
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<ProviderInstanceSavedEvent>().first()
        }

        wizard.saveProvider()
        withTimeout(5_000) { closed.await() }
        val savedEvent = withTimeout(5_000) { event.await() }
        val instance = argumentCaptor<ProviderInstance>()
        verify(service).add(instance.capture())
        assertEquals("Work", instance.firstValue.displayName)
        assertEquals("model-one", instance.firstValue.settings.defaultModel)
        assertEquals(instance.firstValue.id, savedEvent.instanceId)
        assertEquals("Work", savedEvent.displayName)
        assertTrue(savedEvent.isNewInstance)
        assertEquals("Provider \"Work\" added", wizard.successMessage)
        assertTrue(wizard.isSuccessMessageVisible)
    }

    @Test
    fun `editing saves existing identity and emits edit event`() = runBlocking {
        whenever(service.update(any())).thenAnswer { invocation -> Result.success(invocation.getArgument<ProviderInstance>(0)) }
        val existing = ProviderInstance("existing", "Original", ModelProvider.OPENAI, OpenAiSettings(apiKey = "test-key"))
        wizard.initEditMode(existing)
        wizard.updateEditingInstanceDisplayName("Renamed")
        val event = async(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<ProviderInstanceSavedEvent>().first()
        }

        wizard.saveProvider()
        withTimeout(5_000) { closed.await() }
        val savedEvent = withTimeout(5_000) { event.await() }
        val instance = argumentCaptor<ProviderInstance>()
        verify(service).update(instance.capture())
        assertEquals("existing", instance.firstValue.id)
        assertEquals("Renamed", instance.firstValue.displayName)
        assertEquals("existing", savedEvent.instanceId)
        assertFalse(savedEvent.isNewInstance)
        assertEquals("Provider settings updated", wizard.successMessage)
    }

    @Test
    fun `duplicate failure leaves wizard open and reports the name`() = runBlocking {
        whenever(service.add(any())).thenReturn(Result.failure(AppError.DuplicateEntry("display name", "Work")))
        wizard.initAddMode()
        wizard.selectProviderTypeForNewInstance(ModelProvider.OPENAI)
        wizard.updateNewInstanceDisplayName("Work")
        wizard.saveProvider()
        withTimeout(5_000) {
            while (wizard.isTestingConnection) kotlinx.coroutines.delay(10)
        }
        assertEquals("A provider named \"Work\" already exists", wizard.connectionError)
        assertFalse(closed.isCompleted)
        assertEquals(WizardStep.CONFIG, wizard.wizardStep)
    }

    @Test
    fun `missing required fields and duplicate names stop before persistence`() {
        whenever(factory.defaultSettings()).thenReturn(OpenAiSettings())
        wizard.initAddMode()
        wizard.selectProviderTypeForNewInstance(ModelProvider.OPENAI)
        wizard.saveProvider()
        assertEquals("Please fill in all required fields", wizard.connectionError)
        verify(service, never()).add(any())

        wizard.updateProviderField("apiKey", "test-key")
        whenever(service.isDisplayNameAvailable("Work", null)).thenReturn(false)
        wizard.updateNewInstanceDisplayName("Work")
        wizard.saveProvider()
        assertTrue(wizard.displayNameError.orEmpty().contains("Work"))
        verify(service, never()).add(any())
        assertFalse(closed.isCompleted)
    }
}
