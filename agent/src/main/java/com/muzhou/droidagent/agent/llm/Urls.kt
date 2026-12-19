package com.muzhou.droidagent.agent.llm

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * 规范化 Base URL：
 * - 已带 http/https（含大小写）保持不变；
 * - 以 // 开头时补 https；
 * - 直接填写域名/路径时自动补 https://。
 */
fun normalizeBaseUrl(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) return value
    return when {
        value.startsWith("http://", ignoreCase = true) -> value
        value.startsWith("https://", ignoreCase = true) -> value
        value.startsWith("//") -> "https:$value"
        else -> "https://$value"
    }
}

internal fun apiRoot(baseUrl: String, api: LlmApi): HttpUrl {
    val url = normalizeBaseUrl(baseUrl).toHttpUrlOrNull() ?: throw LlmException("Invalid or empty API Base URL")
    val path = url.encodedPath.trimEnd('/')
    val root = when (api) {
        LlmApi.OPENAI_CHAT -> path.removeSuffix("/chat/completions")
        LlmApi.OPENAI_RESPONSES -> path.removeSuffix("/responses")
        LlmApi.ANTHROPIC_MESSAGES -> path.removeSuffix("/messages")
        LlmApi.GEMINI -> path.replace(Regex("/models/[^/]+:(streamGenerateContent|generateContent)$"), "")
    }.removeSuffix("/models")
    val defaultPath = if (api == LlmApi.GEMINI) "/v1beta" else "/v1"
    return url.newBuilder().encodedPath(root.ifEmpty { defaultPath }).fragment(null).build()
}

internal fun apiEndpoint(config: LlmConfig, stream: Boolean): HttpUrl {
    val url = apiRoot(config.baseUrl, config.api).newBuilder()
    return when (config.api) {
        LlmApi.OPENAI_CHAT -> url.addPathSegments("chat/completions")
        LlmApi.OPENAI_RESPONSES -> url.addPathSegment("responses")
        LlmApi.ANTHROPIC_MESSAGES -> url.addPathSegment("messages")
        LlmApi.GEMINI -> {
            val method = if (stream) "streamGenerateContent" else "generateContent"
            url.addPathSegment("models").addPathSegment(config.model.removePrefix("models/") + ":" + method)
            if (stream) url.setQueryParameter("alt", "sse") else url.removeAllQueryParameters("alt")
        }
    }.build()
}

internal fun Request.Builder.llmHeaders(api: LlmApi, apiKey: String, extraHeaders: Map<String, String>): Request.Builder {
    if (api == LlmApi.ANTHROPIC_MESSAGES) header("anthropic-version", "2023-06-01")
    if (apiKey.isNotBlank()) {
        val key = apiKey.trim()
        when (api) {
            LlmApi.ANTHROPIC_MESSAGES -> header("x-api-key", key)
            LlmApi.GEMINI -> header("x-goog-api-key", key)
            else -> header("Authorization", "Bearer $key")
        }
    }
    extraHeaders.forEach { (key, value) ->
        if (key.isNotBlank() && value.isNotBlank()) header(key.trim(), value)
    }
    return this
}

// 不再提供 https -> http 的自动回退：TLS 失败、连接重置或超时都可能被网络层利用，
// 把 API Key、请求头和对话历史以明文重发。需要明文 HTTP 的用户应显式填写 http:// 地址。
