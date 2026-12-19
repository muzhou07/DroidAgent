package com.muzhou.droidagent

import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.agent.llm.LlmApi
import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.data.migrateProviders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMigrationTest {
    @Test
    fun existingProviderDefaultsToChatCompletionsAndNewProtocolRoundTrips() {
        val json = AgentJson.json
        val old = json.decodeFromString(
            ModelProvider.serializer(),
            """{"id":"old","name":"Old provider","baseUrl":"https://fixture.invalid/v1","models":["model"]}""",
        )
        assertEquals(LlmApi.OPENAI_CHAT, old.api)
        val updated = old.copy(api = LlmApi.GEMINI)
        val raw = json.encodeToString(ModelProvider.serializer(), updated)
        assertEquals(updated, json.decodeFromString(ModelProvider.serializer(), raw))
    }

    @Test
    fun freshInstallDoesNotCreatePhantomProvider() {
        val providers = migrateProviders(
            stored = emptyList(),
            storedBaseUrl = null,
            legacyApiKey = "",
            legacyModel = "deepseek-flash",
            providersCleared = false,
        )
        assertTrue("全新安装不应生成默认提供商：$providers", providers.isEmpty())
    }

    @Test
    fun legacyBaseUrlMigratesToProvider() {
        val providers = migrateProviders(
            stored = emptyList(),
            storedBaseUrl = "https://api.deepseek.com/v1",
            legacyApiKey = "sk-legacy",
            legacyModel = "deepseek-chat",
            providersCleared = false,
        )
        assertEquals(1, providers.size)
        assertEquals("https://api.deepseek.com/v1", providers.single().baseUrl)
        assertEquals("sk-legacy", providers.single().apiKey)
        assertEquals(listOf("deepseek-chat"), providers.single().models)
    }

    @Test
    fun clearedProvidersStayEmpty() {
        val providers = migrateProviders(
            stored = emptyList(),
            storedBaseUrl = "https://api.deepseek.com/v1",
            legacyApiKey = "",
            legacyModel = "deepseek-flash",
            providersCleared = true,
        )
        assertTrue(providers.isEmpty())
    }

    @Test
    fun storedProvidersWinOverLegacyFields() {
        val provider = ModelProvider(
            id = "p",
            name = "Custom",
            baseUrl = "https://example.com/v1",
            models = listOf("m"),
        )
        val providers = migrateProviders(
            stored = listOf(provider),
            storedBaseUrl = "https://api.deepseek.com/v1",
            legacyApiKey = "sk-legacy",
            legacyModel = "deepseek-chat",
            providersCleared = false,
        )
        assertEquals(listOf(provider), providers)
    }
}
