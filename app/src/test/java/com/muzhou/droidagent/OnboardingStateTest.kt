package com.muzhou.droidagent

import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.data.shouldShowOnboarding
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingStateTest {
    private val provider = ModelProvider(
        id = "deepseek",
        name = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        models = listOf("deepseek-chat"),
    )

    @Test
    fun showsOnFreshInstall() {
        assertTrue(shouldShowOnboarding(AppSettings(), done = false))
    }

    @Test
    fun hidesAfterDone() {
        assertFalse(shouldShowOnboarding(AppSettings(), done = true))
    }

    @Test
    fun hidesForConfiguredProvider() {
        val settings = AppSettings(providers = listOf(provider), activeProviderId = provider.id, activeModel = "deepseek-chat")
        assertFalse(shouldShowOnboarding(settings, done = false))
    }

    @Test
    fun showsWhenProvidersHaveNoModels() {
        val settings = AppSettings(providers = listOf(provider.copy(models = emptyList())))
        assertTrue(shouldShowOnboarding(settings, done = false))
    }

    @Test
    fun hidesForLegacySingleProviderKey() {
        val settings = AppSettings(apiKey = "sk-legacy")
        assertFalse(shouldShowOnboarding(settings, done = false))
    }
}
