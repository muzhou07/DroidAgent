package com.muzhou.droidagent.agent.llm

import kotlinx.serialization.Serializable

@Serializable
enum class LlmApi(val label: String, val defaultBaseUrl: String) {
    OPENAI_CHAT("OpenAI Chat Completions", "https://api.openai.com/v1"),
    OPENAI_RESPONSES("OpenAI Responses", "https://api.openai.com/v1"),
    ANTHROPIC_MESSAGES("Anthropic Messages", "https://api.anthropic.com/v1"),
    GEMINI("Gemini API", "https://generativelanguage.googleapis.com/v1beta"),
}

data class LlmConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val reasoningEffort: String? = null,
    val temperature: Double? = 0.7,
    val maxTokens: Int? = null,
    val extraHeaders: Map<String, String> = emptyMap(),
    val timeoutSeconds: Long = 300,
    val api: LlmApi = LlmApi.OPENAI_CHAT,
    val providerId: String? = null,
)
