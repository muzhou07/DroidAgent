package com.muzhou.droidagent.agent.llm

import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.agent.util.useCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ProviderLlmClient(private val http: OkHttpClient = OpenAiClient.defaultClient()) : LlmClient {
    private val chat = OpenAiClient(http)

    override suspend fun streamChat(
        config: LlmConfig,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        onEvent: suspend (LlmEvent) -> Unit,
    ) {
        if (config.api == LlmApi.OPENAI_CHAT) chat.streamChat(config, messages, tools, onEvent)
        else request(config, messages, tools, stream = true, emit = onEvent)
    }

    override suspend fun complete(
        config: LlmConfig,
        messages: List<ChatMessage>,
        maxTokens: Int,
        temperature: Double,
    ): String {
        if (config.api == LlmApi.OPENAI_CHAT) return chat.complete(config, messages, maxTokens, temperature)
        val text = StringBuilder()
        request(
            config.copy(maxTokens = maxTokens, temperature = temperature, reasoningEffort = null),
            messages, emptyList(), stream = false,
        ) { if (it is LlmEvent.Content) text.append(it.text) }
        return text.toString().ifBlank { throw LlmException("API returned no text content") }
    }

    private suspend fun request(
        config: LlmConfig,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        stream: Boolean,
        emit: suspend (LlmEvent) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val protocol = when (config.api) {
            LlmApi.OPENAI_RESPONSES -> ResponsesProtocol(config, emit)
            LlmApi.ANTHROPIC_MESSAGES -> AnthropicProtocol(config, emit)
            LlmApi.GEMINI -> GeminiProtocol(config, emit)
            LlmApi.OPENAI_CHAT -> error("Chat Completions has a separate adapter")
        }
        val payload = protocol.body(messages, tools, stream)
        val request = Request.Builder().url(apiEndpoint(config, stream))
            .header("Accept", if (stream) "text/event-stream, application/json" else "application/json")
            .header("User-Agent", "DroidAgent/1.0")
            .llmHeaders(config.api, config.apiKey, config.extraHeaders)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val seconds = config.timeoutSeconds.coerceIn(30, 1800)
        val client = http.newBuilder().callTimeout(seconds, TimeUnit.SECONDS)
            .readTimeout(seconds, TimeUnit.SECONDS).build()
        try {
            client.newCall(request).useCancellable { response ->
                if (!response.isSuccessful) {
                    val error = response.peekBody(16_384).string()
                    val detail = AgentJson.parseObjectOrNull(error)?.obj("error")?.str("message")
                        ?: error.take(500)
                    throw LlmException("API request failed (HTTP ${response.code}): $detail")
                }
                val body = response.body ?: throw LlmException("Response body is empty")
                val contentType = response.header("Content-Type").orEmpty()
                if (!stream || contentType.contains("application/json", ignoreCase = true)) {
                    val raw = response.peekBody(MAX_BODY + 1).string()
                    if (raw.length > MAX_BODY) throw LlmException("API response is too large")
                    protocol.accept(parse(raw), full = true)
                } else {
                    val source = body.source()
                    val data = StringBuilder()
                    suspend fun dispatch() {
                        val raw = data.toString().trim()
                        data.setLength(0)
                        if (raw.isNotEmpty() && raw != "[DONE]") protocol.accept(parse(raw), full = false)
                    }
                    while (!protocol.finished) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (line.isEmpty()) dispatch()
                        if (line.startsWith("data:")) data.append(line.substring(5).trimStart()).append('\n')
                        if (data.length > MAX_FRAME) throw LlmException("API stream event is too large")
                    }
                    if (!protocol.finished) dispatch()
                }
                protocol.finish()
            }
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw LlmException("Network error: ${error.message ?: error.javaClass.simpleName}", error)
        }
    }

    private fun parse(raw: String): JsonObject = AgentJson.parseObjectOrNull(raw)
        ?: throw LlmException("Unable to parse an API response event")

    private companion object {
        const val MAX_BODY = 8L * 1024 * 1024
        const val MAX_FRAME = 2 * 1024 * 1024
    }
}

internal abstract class NativeProtocol(
    protected val config: LlmConfig,
    protected val emit: suspend (LlmEvent) -> Unit,
) {
    private val scope = MessageDigest.getInstance("SHA-256")
        .digest(apiRoot(config.baseUrl, config.api).toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    var finished = false
        protected set
    protected var reason: String? = null

    abstract fun body(messages: List<ChatMessage>, tools: List<ToolDefinition>, stream: Boolean): JsonObject
    abstract suspend fun accept(value: JsonObject, full: Boolean)

    open suspend fun finish() {
        if (!finished) throw LlmException("API stream ended before the response completed")
        emit(LlmEvent.Finished(reason))
    }

    protected fun continuation(message: ChatMessage): List<JsonObject> =
        message.nativeContinuation?.takeIf {
            it.api == config.api && it.endpointFingerprint == scope && it.model == config.model && it.providerId == config.providerId
        }?.parts.orEmpty()

    protected suspend fun remember(parts: List<JsonObject>) {
        if (parts.sumOf { it.toString().length } > 512 * 1024) {
            throw LlmException("Provider continuation is too large to store")
        }
        if (parts.isNotEmpty()) emit(LlmEvent.Continuation(
            NativeContinuation(config.api, scope, config.providerId, config.model, parts),
        ))
    }
}

internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.num(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String) = get(key) as? JsonObject
internal fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal data class PromptPart(val text: String? = null, val imageUrl: String? = null)

internal fun ChatMessage.promptParts(): List<PromptPart> {
    val parts = content as? JsonArray ?: return listOf(PromptPart(text = plainText()))
    return parts.mapNotNull { part ->
        val value = part as? JsonObject
        when (value?.str("type")) {
            "image_url" -> value.obj("image_url")?.str("url")?.let { PromptPart(imageUrl = it) }
            "text" -> value.str("text")?.let { PromptPart(text = it) }
            else -> (part as? JsonPrimitive)?.contentOrNull?.let { PromptPart(text = it) }
        }
    }
}

internal fun String.imageData(): Pair<String, String>? {
    if (!startsWith("data:")) return null
    val header = substringBefore(',')
    require(header.endsWith(";base64") && ',' in this) { "Image data must be base64 encoded" }
    return header.removePrefix("data:").removeSuffix(";base64") to substringAfter(',')
}
