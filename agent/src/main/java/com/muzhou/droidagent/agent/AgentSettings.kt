package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.llm.LlmConfig
import com.muzhou.droidagent.agent.llm.LlmApi
import com.muzhou.droidagent.agent.tool.ToolApprovals
import kotlinx.serialization.Serializable

enum class PermissionMode { ASK, AUTO, READ_ONLY }

enum class AgentMode(val label: String, val apiValue: String) {
    PLAN("Plan", "plan"),
    ACTION("Action", "action"),
}

enum class ReasoningEffort(val apiValue: String, val label: String) {
    NONE("none", "None"),
    LOW("low", "Low"),
    HIGH("high", "High"),
    MAX("max", "Max"),
}

data class AgentSettings(
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val model: String = "deepseek-flash",
    val agentMode: AgentMode = AgentMode.ACTION,
    val reasoningEffort: ReasoningEffort = ReasoningEffort.HIGH,
    val temperature: Double? = 0.7,
    val maxTokens: Int? = null,
    val permissionMode: PermissionMode = PermissionMode.ASK,
    val contextWindowTokens: Int = 64_000,
    val maxIterations: Int = 40,
    val systemPromptExtra: String = "",
    val tavilyApiKey: String = "",
    val termuxEnabled: Boolean = false,
    val parallelSubAgents: Boolean = false,
    val maxParallelSubAgents: Int = 3,
    val requestTimeoutSeconds: Long = 300,
    val extraHeaders: Map<String, String> = emptyMap(),
    val strings: AgentStrings = AgentStrings.Chinese,
    /** 主模型的可读标签，用于 UI 和系统提示词；不参与请求参数。 */
    val modelDisplayName: String = "",
    /** 子代理运行配置；主代理为 null。 */
    val subagentRuntime: SubagentRuntime? = null,
    val api: LlmApi = LlmApi.OPENAI_CHAT,
    val providerId: String? = null,
) {
    fun llmConfig(): LlmConfig = LlmConfig(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        reasoningEffort = reasoningEffort.apiValue,
        temperature = temperature,
        maxTokens = maxTokens,
        extraHeaders = extraHeaders,
        timeoutSeconds = requestTimeoutSeconds,
        api = api,
        providerId = providerId,
    )

    /** 当前执行角色实际使用的请求配置；子代理优先使用其解析后的模型。 */
    fun requestConfig(): LlmConfig = subagentRuntime?.llmConfig ?: llmConfig()

    fun effectiveModelLabel(): String =
        subagentRuntime?.modelLabel?.takeIf { it.isNotBlank() }
            ?: modelDisplayName.takeIf { it.isNotBlank() }
            ?: model
}

data class SubagentDefinition(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String = "",
)

data class SubagentRuntime(
    val definition: SubagentDefinition,
    val llmConfig: LlmConfig,
    val modelLabel: String,
    val mode: AgentMode,
)

@Serializable
data class SubagentRunInfo(
    val agentName: String,
    val modelLabel: String,
    val reasoningEffort: ReasoningEffort?,
    val mode: AgentMode,
    val totalTokens: Int = 0,
)

object BuiltInSubagents {
    val general = SubagentDefinition(
        id = "general",
        name = "General",
        description = "General-purpose fallback for tasks that do not match a custom subagent.",
    )
}

@Serializable
data class TodoItem(
    val content: String,
    val status: String = "pending",
)

data class WorkspaceInfo(
    val id: String,
    val name: String,
    val kind: String,
    val location: String,
    val shellBackend: String?,
    val shellAvailable: Boolean,
)

class AgentSessionContext(
    val sessionId: String,
    val depth: Int = 0,
    val backgroundJobOwnerId: String = sessionId,
    val toolApprovals: ToolApprovals = ToolApprovals(),
    val backgroundJobRunId: String? = null,
) {
    val todos: MutableList<TodoItem> = mutableListOf()
}
