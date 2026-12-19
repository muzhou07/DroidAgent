package com.muzhou.droidagent.data

import com.muzhou.droidagent.agent.AgentSettings
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.SubagentRuntime
import com.muzhou.droidagent.agent.tool.SubAgentRequest
import com.muzhou.droidagent.agent.BuiltInSubagents
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.SubagentDefinition
import com.muzhou.droidagent.agent.llm.LlmConfig

/** User-defined subagent configuration. Credentials stay on ModelProvider. */
data class SubagentProfile(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String = "",
    val providerId: String = "",
    val model: String = "",
    val reasoningEffort: ReasoningEffort? = null,
    val enabled: Boolean = true,
    val mode: AgentMode? = null,
) : java.io.Serializable

object SubagentLimits {
    const val MAX_PROFILES = 20
    const val MAX_NAME_LENGTH = 40
    const val MAX_DESCRIPTION_LENGTH = 200
    const val MAX_PROMPT_LENGTH = 8_000
}

enum class SubagentBindingStatus {
    INHERIT,
    AVAILABLE,
    INCOMPLETE,
    PROVIDER_MISSING,
    PROVIDER_DISABLED,
    MODEL_MISSING,
}

data class SubagentBinding(
    val status: SubagentBindingStatus,
    val provider: ModelProvider? = null,
    val model: String = "",
) {
    val usable: Boolean
        get() = status == SubagentBindingStatus.INHERIT || status == SubagentBindingStatus.AVAILABLE
}

data class GeneralSubagentSettings(
    val providerId: String = "",
    val model: String = "",
    val chooseModel: Boolean = false,
    val effort: ReasoningEffort? = null,
    val mode: AgentMode? = null,
)

internal fun AppSettings.effectiveGeneralSubagent() =
    if (customSubagentsEnabled) generalSubagent else GeneralSubagentSettings()

internal fun AppSettings.generalModelChoices(): Map<String, SubagentBinding> {
    if (!effectiveGeneralSubagent().chooseModel) return emptyMap()
    return buildMap {
        providers.filter { it.enabled }.forEach { provider ->
            provider.models.filter { it.isNotBlank() }.distinct().forEach { model ->
                val label = (size + 1).toString() + ". " + provider.name + " / " + model
                put(label, SubagentBinding(SubagentBindingStatus.AVAILABLE, provider, model))
            }
        }
    }
}

fun AppSettings.resolveSubagentBinding(profile: SubagentProfile): SubagentBinding =
    resolveModelBinding(profile.providerId.trim(), profile.model.trim())

internal fun AppSettings.resolveModelBinding(providerId: String, model: String): SubagentBinding {
    if (providerId.isEmpty() && model.isEmpty()) {
        return SubagentBinding(SubagentBindingStatus.INHERIT)
    }
    if (providerId.isEmpty() || model.isEmpty()) {
        return SubagentBinding(SubagentBindingStatus.INCOMPLETE)
    }
    val provider = providers.firstOrNull { it.id == providerId }
        ?: return SubagentBinding(SubagentBindingStatus.PROVIDER_MISSING)
    if (!provider.enabled) {
        return SubagentBinding(SubagentBindingStatus.PROVIDER_DISABLED, provider = provider, model = model)
    }
    if (model !in provider.models) {
        return SubagentBinding(SubagentBindingStatus.MODEL_MISSING, provider = provider, model = model)
    }
    return SubagentBinding(SubagentBindingStatus.AVAILABLE, provider = provider, model = model)
}

internal fun AppSettings.activeSubagentProfiles(profiles: List<SubagentProfile>): List<SubagentProfile> {
    if (!customSubagentsEnabled) return emptyList()
    return profiles.filter { profile ->
        profile.enabled && !profile.name.equals(BuiltInSubagents.general.name, ignoreCase = true) &&
            resolveSubagentBinding(profile).usable
    }
}

fun SubagentProfile.toDefinition(): SubagentDefinition = SubagentDefinition(
    id = id,
    name = name,
    description = description,
    systemPrompt = systemPrompt,
)

internal fun AppSettings.boundSubagentConfig(
    binding: SubagentBinding,
    parent: LlmConfig,
    fixedEffort: ReasoningEffort? = null,
    requestedEffort: ReasoningEffort? = null,
): LlmConfig {
    val effort = (fixedEffort ?: requestedEffort)?.apiValue ?: parent.reasoningEffort
    if (binding.status == SubagentBindingStatus.INHERIT) {
        return parent.copy(reasoningEffort = effort)
    }
    require(binding.status == SubagentBindingStatus.AVAILABLE)
    val provider = requireNotNull(binding.provider)
    return parent.copy(
        baseUrl = provider.baseUrl,
        apiKey = provider.apiKey,
        model = binding.model,
        api = provider.api,
        providerId = provider.id,
        reasoningEffort = effort,
        // Custom headers may carry credentials for the main provider.
        extraHeaders = if (provider.id == activeProvider()?.id) extraHeaders else emptyMap(),
    )
}

internal fun AppSettings.resolveSubagentRuntime(
    parentSettings: AgentSettings,
    profiles: List<SubagentProfile>,
    request: SubAgentRequest,
): SubagentRuntime {
    val profile = request.target?.let { target ->
        profiles.firstOrNull { customSubagentsEnabled && it.enabled && it.name == target }
            ?: throw IllegalStateException("Unknown subagent: $target")
    }
    val general = effectiveGeneralSubagent()
    val definition = profile?.toDefinition() ?: BuiltInSubagents.general
    val binding = when {
        profile != null -> resolveSubagentBinding(profile)
        general.chooseModel && request.generalModel != null -> generalModelChoices()[request.generalModel]
            ?: throw IllegalStateException("Unknown general subagent model")
        else -> resolveModelBinding(general.providerId, general.model)
    }
    fun config() = boundSubagentConfig(
        binding = binding,
        parent = parentSettings.requestConfig(),
        fixedEffort = if (profile != null) profile.reasoningEffort else general.effort,
        requestedEffort = request.reasoningEffort,
    )
    val fixedMode = if (profile == null) general.mode else profile.mode
    val mode = when {
        parentSettings.agentMode == AgentMode.PLAN -> AgentMode.PLAN
        !customSubagentsEnabled -> parentSettings.agentMode
        else -> fixedMode ?: request.mode ?: parentSettings.agentMode
    }
    return when (binding.status) {
        SubagentBindingStatus.INHERIT -> SubagentRuntime(
            definition = definition,
            llmConfig = config(),
            modelLabel = parentSettings.effectiveModelLabel(),
            mode = mode,
        )
        SubagentBindingStatus.AVAILABLE -> {
            val provider = binding.provider
                ?: throw IllegalStateException("Subagent model provider is unavailable")
            SubagentRuntime(
                definition = definition,
                llmConfig = config(),
                modelLabel = "${provider.name} / ${binding.model}",
                mode = mode,
            )
        }
        else -> throw IllegalStateException(
            "Subagent model is unavailable. Update ${definition.name} in Settings → Agent → Subagents.",
        )
    }
}
