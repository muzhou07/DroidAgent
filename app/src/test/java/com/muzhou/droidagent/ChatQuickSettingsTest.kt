package com.muzhou.droidagent

import android.app.Application
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.PermissionMode
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.GeneralSubagentSettings
import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.data.SecretCipher
import com.muzhou.droidagent.data.SecretCrypto
import com.muzhou.droidagent.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatQuickSettingsTest {
    @Test
    fun quickSettingsPreserveOtherPreferencesEvenWhenEncryptionIsUnavailable() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val originalCipher = SecretCrypto.cipher
        var canEncrypt = true
        SecretCrypto.cipher = object : SecretCipher {
            override fun encryptOrNull(plain: String): String? = if (canEncrypt) "test:$plain" else null
            override fun decryptOrNull(stored: String): String? = stored.takeIf { it.startsWith("test:") }
                ?.removePrefix("test:")
        }
        try {
            val repository = SettingsRepository(RuntimeEnvironment.getApplication(), scope)
            val provider = ModelProvider(
                id = "fixture",
                name = "Fixture",
                baseUrl = "https://example.invalid/v1",
                apiKey = "fixture-key",
                models = listOf("example"),
            )
            repository.save(
                AppSettings(
                    providers = listOf(provider),
                    activeProviderId = provider.id,
                    activeModel = "example",
                    permissionMode = PermissionMode.READ_ONLY,
                    extraHeaders = mapOf("X-Fixture" to "value"),
                    generalSubagent = GeneralSubagentSettings(mode = AgentMode.PLAN),
                ),
            )
            val before = withTimeout(5_000) {
                repository.settingsState.filterNotNull().first { it.activeProviderId == provider.id }
            }

            canEncrypt = false
            repository.saveAgentMode(AgentMode.PLAN)
            repository.saveReasoningEffort(ReasoningEffort.LOW)
            val after = withTimeout(5_000) {
                repository.settingsState.filterNotNull().first {
                    it.agentMode == AgentMode.PLAN && it.reasoningEffort == ReasoningEffort.LOW
                }
            }
            assertEquals(before.copy(agentMode = AgentMode.PLAN, reasoningEffort = ReasoningEffort.LOW), after)
        } finally {
            scope.cancel()
            SecretCrypto.cipher = originalCipher
        }
    }
}
