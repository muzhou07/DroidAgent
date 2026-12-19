package com.muzhou.droidagent

import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.AgentSettings
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.tool.SubAgentRequest
import com.muzhou.droidagent.data.GeneralSubagentSettings
import com.muzhou.droidagent.data.generalModelChoices
import com.muzhou.droidagent.data.resolveSubagentRuntime
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.activeSubagentProfiles
import com.muzhou.droidagent.data.boundSubagentConfig
import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.agent.llm.LlmApi
import com.muzhou.droidagent.data.SubagentBindingStatus
import com.muzhou.droidagent.data.SubagentProfile
import com.muzhou.droidagent.data.resolveSubagentBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentBindingTest {
    @Test
    fun explicitModeTakesPrecedenceAndAutomaticModeFollowsTheRequest() {
        val parent = AgentSettings(agentMode = AgentMode.ACTION)
        val request = SubAgentRequest(description = "Check", prompt = "Inspect only", depth = 1, mode = AgentMode.PLAN)
        val app = settings.copy(generalSubagent = GeneralSubagentSettings(mode = AgentMode.ACTION))

        assertEquals(AgentMode.PLAN, settings.resolveSubagentRuntime(parent, emptyList(), request).mode)
        assertEquals(AgentMode.ACTION, app.resolveSubagentRuntime(parent, emptyList(), request).mode)
        assertEquals(AgentMode.ACTION, settings.resolveSubagentRuntime(parent, emptyList(), request.copy(mode = null)).mode)

        val specialist = profile()
        val named = request.copy(target = specialist.name)
        assertEquals(AgentMode.PLAN, app.resolveSubagentRuntime(parent, listOf(specialist), named).mode)
        val fixed = specialist.copy(mode = AgentMode.PLAN)
        assertEquals(AgentMode.PLAN, app.resolveSubagentRuntime(parent, listOf(fixed), named.copy(mode = AgentMode.ACTION)).mode)
    }

    @Test
    fun planCallerCapsTheModeAndDisabledConfigurationInheritsTheCaller() {
        val parent = AgentSettings(agentMode = AgentMode.PLAN)
        val app = settings.copy(generalSubagent = GeneralSubagentSettings(mode = AgentMode.ACTION))
        val actionRequest = SubAgentRequest(description = "Check", prompt = "Inspect", depth = 1, mode = AgentMode.ACTION)
        assertEquals(AgentMode.PLAN, app.resolveSubagentRuntime(parent, emptyList(), actionRequest).mode)
        val specialist = profile().copy(mode = AgentMode.ACTION)
        assertEquals(
            AgentMode.PLAN,
            app.resolveSubagentRuntime(parent, listOf(specialist), actionRequest.copy(target = specialist.name)).mode,
        )

        val disabled = app.copy(customSubagentsEnabled = false)
        val actionParent = parent.copy(agentMode = AgentMode.ACTION)
        val planRequest = actionRequest.copy(mode = AgentMode.PLAN)
        assertEquals(AgentMode.ACTION, disabled.resolveSubagentRuntime(actionParent, emptyList(), planRequest).mode)
    }

    private val settings = AppSettings(
        providers = listOf(
            ModelProvider(
                id = "main",
                name = "Main",
                baseUrl = "https://main.example/v1",
                models = listOf("main-model"),
            ),
            ModelProvider(
                id = "review",
                name = "Review",
                baseUrl = "https://review.example/v1",
                models = listOf("review-model"),
                api = LlmApi.ANTHROPIC_MESSAGES,
            ),
            ModelProvider(
                id = "disabled",
                name = "Disabled",
                baseUrl = "https://disabled.example/v1",
                models = listOf("disabled-model"),
                enabled = false,
            ),
        ),
    )

    private fun profile(providerId: String = "", model: String = "") = SubagentProfile(
        id = "sub_test",
        name = "Tester",
        description = "Runs tests",
        providerId = providerId,
        model = model,
    )

    @Test
    fun customHeadersStayWithMainProviderAcrossNestedDelegation() {
        val headers = mapOf("X-Custom" to "main-only")
        val app = settings.copy(activeProviderId = "main", extraHeaders = headers)
        val parent = AgentSettings(extraHeaders = headers).requestConfig()
        val review = app.resolveSubagentBinding(profile("review", "review-model"))
        val child = app.boundSubagentConfig(review, parent)
        assertTrue(child.extraHeaders.isEmpty())
        assertEquals("review-model", child.model)
        assertEquals(LlmApi.ANTHROPIC_MESSAGES, child.api)
        assertEquals("review", child.providerId)
        assertEquals("https://review.example/v1", child.baseUrl)
        val main = app.resolveSubagentBinding(profile("main", "main-model"))
        assertEquals(headers, app.boundSubagentConfig(main, child).extraHeaders)
    }

    @Test
    fun effortOverridesWorkForInheritedAndExplicitModelsWithoutChangingCaller() {
        val parent = AgentSettings(reasoningEffort = ReasoningEffort.HIGH).requestConfig()
        val inherited = settings.resolveSubagentBinding(profile())
        val explicit = settings.resolveSubagentBinding(profile("review", "review-model"))
        assertEquals(parent, settings.boundSubagentConfig(inherited, parent))
        for (binding in listOf(inherited, explicit)) {
            assertEquals("high", settings.boundSubagentConfig(binding, parent).reasoningEffort)
            val automatic = settings.boundSubagentConfig(binding, parent, requestedEffort = ReasoningEffort.LOW)
            assertEquals("low", automatic.reasoningEffort)
            val fixed = settings.boundSubagentConfig(binding, parent, ReasoningEffort.NONE, ReasoningEffort.MAX)
            assertEquals("none", fixed.reasoningEffort)
        }
        for (effort in ReasoningEffort.entries) {
            val child = settings.boundSubagentConfig(explicit, parent, effort)
            assertEquals(effort.apiValue, child.reasoningEffort)
            assertEquals("review-model", child.model)
            assertEquals(child, settings.boundSubagentConfig(inherited, child))
            assertEquals(parent.copy(reasoningEffort = effort.apiValue), settings.boundSubagentConfig(inherited, parent, effort))
        }
        assertEquals("high", parent.reasoningEffort)
    }

    @Test
    fun disablingCustomProfilesKeepsDefinitionsForReenable() {
        val inherited = profile()
        val explicit = profile("review", "review-model").copy(id = "second", name = "Reviewer")
        val stored = listOf(inherited, explicit, profile("disabled", "disabled-model"))
        val expected = listOf(inherited, explicit)
        assertEquals(expected, settings.activeSubagentProfiles(stored))
        val off = settings.copy(customSubagentsEnabled = false, parallelSubAgents = true)
        assertTrue(off.activeSubagentProfiles(stored).isEmpty())
        assertEquals(expected, off.copy(customSubagentsEnabled = true).activeSubagentProfiles(stored))
    }

    private val parent = AgentSettings(model = "main-model", reasoningEffort = ReasoningEffort.HIGH)
    private val general = SubAgentRequest(description = "test", prompt = "ping", depth = 1)

    @Test
    fun generalChoosesEnabledModelAndDoesNotOverrideSpecialist() {
        val app = settings.copy(generalSubagent = GeneralSubagentSettings(chooseModel = true, effort = ReasoningEffort.LOW))
        val choices = app.generalModelChoices()
        assertEquals(2, choices.size)
        val key = choices.entries.single { it.value.model == "review-model" }.key
        val request = general.copy(generalModel = key, reasoningEffort = ReasoningEffort.MAX)
        val runtime = app.resolveSubagentRuntime(parent, emptyList(), request)
        assertEquals("review-model", runtime.llmConfig.model)
        assertEquals("low", runtime.llmConfig.reasoningEffort)
        val specialist = app.resolveSubagentRuntime(parent, listOf(profile()), request.copy(target = "Tester"))
        assertEquals("main-model", specialist.llmConfig.model)
        assertEquals("max", specialist.llmConfig.reasoningEffort)
        assertEquals("main-model", app.resolveSubagentRuntime(parent, emptyList(), general).llmConfig.model)
    }

    @Test
    fun fixedGeneralModelAndDisabledCustomization() {
        val app = settings.copy(generalSubagent = GeneralSubagentSettings("review", "review-model"))
        assertTrue(app.generalModelChoices().isEmpty())
        val request = general.copy(generalModel = "untrusted", reasoningEffort = ReasoningEffort.NONE)
        val runtime = app.resolveSubagentRuntime(parent, emptyList(), request)
        assertEquals("review-model", runtime.llmConfig.model)
        assertEquals("none", runtime.llmConfig.reasoningEffort)
        val off = app.copy(customSubagentsEnabled = false)
        assertEquals(parent.requestConfig(), off.resolveSubagentRuntime(parent, emptyList(), general).llmConfig)
    }

    @Test(expected = IllegalStateException::class)
    fun unavailableGeneralModelDoesNotFallBack() {
        val app = settings.copy(generalSubagent = GeneralSubagentSettings("disabled", "disabled-model"))
        app.resolveSubagentRuntime(parent, emptyList(), general)
    }

    @Test
    fun disabledSpecialistIsExcludedWithoutChangingOtherTargets() {
        val first = profile().copy(enabled = false)
        val second = profile().copy(id = "second", name = "Writer")
        val stored = listOf(first, second)
        assertEquals(listOf(second), settings.activeSubagentProfiles(stored))
        assertTrue(settings.activeSubagentProfiles(listOf(first)).isEmpty())
        assertEquals("general", settings.resolveSubagentRuntime(parent, stored, general).definition.id)
        assertTrue(runCatching {
            settings.resolveSubagentRuntime(parent, stored, general.copy(target = first.name))
        }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun emptyBindingInheritsParentModel() {
        val binding = settings.resolveSubagentBinding(profile())
        assertEquals(SubagentBindingStatus.INHERIT, binding.status)
        assertTrue(binding.usable)
    }

    @Test
    fun enabledProviderAndModelAreUsable() {
        val binding = settings.resolveSubagentBinding(profile("review", "review-model"))
        assertEquals(SubagentBindingStatus.AVAILABLE, binding.status)
        assertEquals("Review", binding.provider?.name)
        assertTrue(binding.usable)
    }

    @Test
    fun invalidBindingsAreReportedWithoutFallback() {
        assertEquals(
            SubagentBindingStatus.INCOMPLETE,
            settings.resolveSubagentBinding(profile("review", "")).status,
        )
        assertEquals(
            SubagentBindingStatus.PROVIDER_MISSING,
            settings.resolveSubagentBinding(profile("missing", "model")).status,
        )
        assertEquals(
            SubagentBindingStatus.PROVIDER_DISABLED,
            settings.resolveSubagentBinding(profile("disabled", "disabled-model")).status,
        )
        assertEquals(
            SubagentBindingStatus.MODEL_MISSING,
            settings.resolveSubagentBinding(profile("review", "removed-model")).status,
        )
        assertFalse(settings.resolveSubagentBinding(profile("disabled", "disabled-model")).usable)
    }
}
