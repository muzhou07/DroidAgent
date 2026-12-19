package com.muzhou.droidagent.agent.llm

import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.agent.util.useCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object ModelCatalog {
    private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
        extraHeaders: Map<String, String> = emptyMap(),
        api: LlmApi = LlmApi.OPENAI_CHAT,
    ): List<String> = withContext(Dispatchers.IO) {
        val endpoint = apiRoot(baseUrl, api).newBuilder().addPathSegment("models").build()
        val result = linkedSetOf<String>()
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        repeat(10) {
            val url = endpoint.newBuilder().apply {
                cursor?.let { setQueryParameter(if (api == LlmApi.GEMINI) "pageToken" else "after_id", it) }
            }.build()
            val request = Request.Builder().url(url).get().llmHeaders(api, apiKey, extraHeaders).build()
            val page = client.newCall(request).useCancellable { response ->
                val body = response.peekBody(MAX_RESPONSE_BYTES + 1).string()
                if (!response.isSuccessful) error("HTTP ${response.code}: ${body.take(300)}")
                if (body.length > MAX_RESPONSE_BYTES) error("Model catalog is too large")
                AgentJson.parseObjectOrNull(body) ?: error("Unable to parse model catalog")
            }
            val entries = page.objects(if (api == LlmApi.GEMINI) "models" else "data")
            entries.forEach { entry ->
                val methods = entry["supportedGenerationMethods"] as? JsonArray
                val id = if (api == LlmApi.GEMINI) {
                    entry.str("name")?.removePrefix("models/")?.takeIf {
                        methods == null || methods.any { (it as? JsonPrimitive)?.contentOrNull == "generateContent" }
                    }
                } else entry.str("id")
                id?.takeIf { it.isNotBlank() }?.let(result::add)
            }
            val next = when (api) {
                LlmApi.GEMINI -> page.str("nextPageToken")
                LlmApi.ANTHROPIC_MESSAGES -> page.str("last_id")?.takeIf { page.str("has_more") == "true" }
                else -> null
            }
            if (next.isNullOrBlank() || !seenCursors.add(next)) return@withContext result.sorted()
            cursor = next
        }
        result.sorted()
    }
}
