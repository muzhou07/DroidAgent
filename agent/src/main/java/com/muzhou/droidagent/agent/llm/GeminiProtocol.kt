package com.muzhou.droidagent.agent.llm

import com.muzhou.droidagent.agent.util.AgentJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

internal class GeminiProtocol(config: LlmConfig, emit: suspend (LlmEvent) -> Unit) :
    NativeProtocol(config, emit) {
    private val parts = ArrayList<JsonObject>()
    private var usage: JsonObject? = null

    override fun body(messages: List<ChatMessage>, tools: List<ToolDefinition>, stream: Boolean) = buildJsonObject {
        val system = messages.filter { it.role == "system" || it.role == "developer" }.joinToString("\n\n") { it.plainText() }
        if (system.isNotEmpty()) putJsonObject("systemInstruction") {
            put("parts", JsonArray(listOf(textPart(system))))
        }
        put("contents", encodeContents(messages))
        val generation = buildJsonObject {
            config.temperature?.let { put("temperature", it) }
            config.maxTokens?.let { put("maxOutputTokens", it) }
            thinking()?.let { put("thinkingConfig", it) }
        }
        if (generation.isNotEmpty()) put("generationConfig", generation)
        if (tools.isNotEmpty()) put("tools", JsonArray(listOf(buildJsonObject {
            put("functionDeclarations", buildJsonArray {
                tools.forEach { tool ->
                    add(buildJsonObject {
                        put("name", tool.function.name)
                        put("description", tool.function.description)
                        put("parametersJsonSchema", tool.function.parameters)
                    })
                }
            })
        })))
    }

    private fun thinking(): JsonObject? {
        val effort = config.reasoningEffort ?: return null
        val model = config.model.removePrefix("models/").lowercase()
        return when {
            model.startsWith("gemini-3") || model.startsWith("gemini-4") -> buildJsonObject {
                val level = when (effort) {
                    "none" -> if ("flash" in model) "MINIMAL" else "LOW"
                    "low" -> "LOW"
                    else -> "HIGH"
                }
                put("thinkingLevel", level)
                if (effort != "none") put("includeThoughts", true)
            }
            model.startsWith("gemini-2.5") -> buildJsonObject {
                val budget = when (effort) {
                    "none" -> if ("pro" in model) 128 else 0
                    "low" -> 512
                    "max" -> 8192
                    else -> 4096
                }
                put("thinkingBudget", budget)
                if (effort != "none") put("includeThoughts", true)
            }
            else -> null
        }
    }

    private fun encodeContents(messages: List<ChatMessage>): JsonArray {
        val contents = ArrayList<Pair<String, MutableList<JsonObject>>>()
        val wireIds = HashMap<String, String>()
        messages.forEach { message ->
            val role = if (message.role == "assistant") "model" else "user"
            val items = when (message.role) {
                "user" -> message.promptParts().map(::userPart)
                "assistant" -> assistantParts(message, wireIds)
                "tool" -> listOf(buildJsonObject {
                    putJsonObject("functionResponse") {
                        put("name", message.name.orEmpty())
                        wireIds[message.toolCallId]?.let { put("id", it) }
                        putJsonObject("response") { put("result", message.plainText()) }
                    }
                })
                else -> emptyList()
            }
            if (items.isNotEmpty()) {
                if (contents.lastOrNull()?.first == role) contents.last().second.addAll(items)
                else contents.add(role to items.toMutableList())
            }
        }
        return JsonArray(contents.map { (role, items) -> buildJsonObject {
            put("role", role)
            put("parts", JsonArray(items))
        } })
    }

    private fun assistantParts(message: ChatMessage, wireIds: MutableMap<String, String>): List<JsonObject> {
        val calls = message.toolCalls.orEmpty()
        val native = continuation(message)
        if (native.isNotEmpty()) {
            calls.zip(native.mapNotNull { it.obj("functionCall") }).forEach { (call, original) ->
                original.str("id")?.let { wireIds[call.id] = it }
            }
            return native
        }
        return buildList {
            if (message.plainText().isNotEmpty()) add(textPart(message.plainText()))
            calls.forEach { call ->
                add(buildJsonObject {
                    putJsonObject("functionCall") {
                        put("name", call.function.name)
                        put("args", AgentJson.parseObjectOrNull(call.function.arguments) ?: JsonObject(emptyMap()))
                    }
                })
            }
        }
    }

    private fun textPart(text: String) = buildJsonObject { put("text", text) }

    private fun userPart(part: PromptPart): JsonObject {
        val url = part.imageUrl ?: return textPart(part.text.orEmpty())
        val (mime, bytes) = url.imageData() ?: throw LlmException("Gemini images must be attached as base64 data")
        return buildJsonObject {
            putJsonObject("inlineData") {
                put("mimeType", mime)
                put("data", bytes)
            }
        }
    }

    override suspend fun accept(value: JsonObject, full: Boolean) {
        value.obj("error")?.let { throw LlmException(it.str("message") ?: "Gemini API returned an error") }
        value.obj("promptFeedback")?.str("blockReason")?.let { throw LlmException("Gemini prompt blocked: $it") }
        usage = value.obj("usageMetadata") ?: usage
        val choice = value.objects("candidates").firstOrNull() ?: return
        choice.obj("content")?.objects("parts")?.forEach { part ->
            part.str("text")?.takeIf { it.isNotEmpty() }?.let {
                emit(if (part.str("thought") == "true") LlmEvent.Reasoning(it) else LlmEvent.Content(it))
            }
            appendPart(part)
        }
        val finish = choice.str("finishReason")
        if (finish != null && finish != "FINISH_REASON_UNSPECIFIED") reason = finish
        if (full && reason == null && parts.isNotEmpty()) reason = "STOP"
    }

    private fun appendPart(part: JsonObject) {
        val previous = parts.lastOrNull()
        val text = part.str("text")
        if (previous != null && text != null && part.keys.all { it == "text" || it == "thought" }
            && previous.keys.all { it == "text" || it == "thought" } && previous.str("thought") == part.str("thought")
        ) {
            parts[parts.lastIndex] = JsonObject(previous + ("text" to JsonPrimitive(previous.str("text").orEmpty() + text)))
        } else {
            parts.add(part)
        }
    }

    override suspend fun finish() {
        val finish = reason ?: throw LlmException("Gemini stream ended before the response completed")
        val calls = parts.mapNotNull { it.obj("functionCall") }
        if (finish != "STOP" && !(finish == "MAX_TOKENS" && calls.isEmpty())) {
            throw LlmException("Gemini stopped with $finish")
        }
        calls.forEachIndexed { index, call ->
            val id = call.str("id") ?: "call_" + UUID.randomUUID()
            val name = call.str("name") ?: throw LlmException("Gemini function call has no name")
            emit(LlmEvent.ToolDelta(index, id, name, call.obj("args")?.toString() ?: "{}"))
        }
        if (calls.isNotEmpty() || parts.any { "thoughtSignature" in it }) remember(parts)
        usage?.let {
            emit(LlmEvent.Used(Usage(
                promptTokens = it.num("promptTokenCount") ?: 0,
                completionTokens = (it.num("candidatesTokenCount") ?: 0) + (it.num("thoughtsTokenCount") ?: 0),
                totalTokens = it.num("totalTokenCount") ?: 0,
                promptCacheHitTokens = it.num("cachedContentTokenCount"),
            )))
        }
        finished = true
        super.finish()
    }
}
