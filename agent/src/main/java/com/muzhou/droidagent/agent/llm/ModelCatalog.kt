package com.muzhou.droidagent.agent.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 读取 OpenAI 兼容服务的模型列表（GET {baseUrl}/models）。
 * 仅用于设置页填充模型候选，手动添加的模型始终保留。
 */
object ModelCatalog {
    private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun fetchModels(
        baseUrl: String,
        apiKey: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): List<String> {
        val normalized = normalizeBaseUrl(baseUrl)
        require(normalized.isNotBlank()) { "Base URL is empty" }
        val root = normalized.trimEnd('/')
        // 只使用用户配置的地址，禁止 TLS 失败后自动降级到明文 HTTP。
        return requestModels("$root/models", apiKey, extraHeaders)
    }

    private fun requestModels(
        url: String,
        apiKey: String,
        extraHeaders: Map<String, String>,
    ): List<String> {
        val builder = Request.Builder().url(url).get()
        if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
        extraHeaders.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) builder.header(key, value)
        }
        client.newCall(builder.build()).execute().use { response ->
            val body = response.peekBody(MAX_RESPONSE_BYTES).string()
            if (!response.isSuccessful) {
                error("HTTP ${response.code}: ${body.take(300)}")
            }
            val rootObject = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                ?: return emptyList()
            val data = rootObject["data"]?.jsonArray ?: return emptyList()
            return data.mapNotNull { element ->
                element.jsonObject["id"]?.jsonPrimitive?.contentOrNull
            }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        }
    }
}
