package com.muzhou.droidagent.agent.llm

import com.muzhou.droidagent.agent.util.AgentJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal class AnthropicProtocol(config: LlmConfig, emit: suspend (LlmEvent) -> Unit) :
    NativeProtocol(config, emit) {
    private data class Block(val original: JsonObject, val delta: StringBuilder = StringBuilder(), var signature: String? = null)
    private val blocks = sortedMapOf<Int, Block>()
    private var usage = JsonObject(emptyMap())

    override fun body(messages: List<ChatMessage>, tools: List<ToolDefinition>, stream: Boolean) = buildJsonObject {
        put("model", config.model)
        put("stream", stream)
        put("max_tokens", config.maxTokens ?: 4096)
        val system = messages.filter { it.role == "system" || it.role == "developer" }.joinToString("\n\n") { it.plainText() }
        if (system.isNotEmpty()) put("system", system)
        put("messages", encodeMessages(messages))
        if (tools.isNotEmpty()) put("tools", buildJsonArray {
            tools.forEach { tool ->
                add(buildJsonObject {
                    put("name", tool.function.name)
                    put("description", tool.function.description)
                    put("input_schema", tool.function.parameters)
                })
            }
        })
        val model = config.model.lowercase()
        if (model.matches(Regex("^claude-(opus|sonnet|haiku|fable|mythos)-(4-[6-9]|[5-9]).*"))) {
            config.reasoningEffort?.takeUnless { it == "none" }?.let { effort ->
                putJsonObject("thinking") {
                    put("type", "adaptive")
                    put("display", "summarized")
                }
                putJsonObject("output_config") { put("effort", if (effort == "max") "high" else effort) }
            }
        }
    }

    private fun encodeMessages(messages: List<ChatMessage>): JsonArray {
        val turns = ArrayList<Pair<String, MutableList<JsonObject>>>()
        messages.forEach { message ->
            val role = if (message.role == "assistant") "assistant" else "user"
            val items = when (message.role) {
                "user" -> message.promptParts().map(::userBlock)
                "assistant" -> continuation(message).ifEmpty {
                    buildList {
                        if (message.plainText().isNotEmpty()) add(textBlock(message.plainText()))
                        message.toolCalls.orEmpty().forEach { call ->
                            add(buildJsonObject {
                                put("type", "tool_use")
                                put("id", call.id)
                                put("name", call.function.name)
                                put("input", AgentJson.parseObjectOrNull(call.function.arguments) ?: JsonObject(emptyMap()))
                            })
                        }
                    }
                }
                "tool" -> listOf(buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", message.toolCallId.orEmpty())
                    put("content", message.plainText())
                })
                else -> emptyList()
            }.filterNot { it.str("type") == "text" && it.str("text").isNullOrEmpty() }
            if (items.isNotEmpty()) {
                if (turns.lastOrNull()?.first == role) turns.last().second.addAll(items)
                else turns.add(role to items.toMutableList())
            }
        }
        return JsonArray(turns.map { (role, items) -> buildJsonObject {
            put("role", role)
            put("content", JsonArray(items))
        } })
    }

    private fun userBlock(part: PromptPart): JsonObject {
        val url = part.imageUrl ?: return textBlock(part.text.orEmpty())
        val bytes = url.imageData()
        return buildJsonObject {
            put("type", "image")
            putJsonObject("source") {
                if (bytes == null) {
                    put("type", "url")
                    put("url", url)
                } else {
                    put("type", "base64")
                    put("media_type", bytes.first)
                    put("data", bytes.second)
                }
            }
        }
    }

    private fun textBlock(text: String) = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    override suspend fun accept(value: JsonObject, full: Boolean) {
        if (value.str("type") == "error" || value.obj("error") != null) {
            throw LlmException(value.obj("error")?.str("message") ?: "Anthropic API returned an error")
        }
        if (full) {
            usage = value.obj("usage") ?: usage
            reason = value.str("stop_reason")
            val content = value.objects("content")
            content.forEach { emitOpeningText(it) }
            emitBlocks(content)
            return
        }
        when (value.str("type")) {
            "message_start" -> usage = value.obj("message")?.obj("usage") ?: usage
            "content_block_start" -> value.obj("content_block")?.let {
                blocks[value.num("index") ?: 0] = Block(it)
                emitOpeningText(it)
            }
            "content_block_delta" -> {
                val index = value.num("index") ?: return
                val block = blocks[index] ?: return
                val delta = value.obj("delta") ?: return
                when (delta.str("type")) {
                    "text_delta" -> delta.str("text")?.let {
                        block.delta.append(it)
                        emit(LlmEvent.Content(it))
                    }
                    "thinking_delta" -> delta.str("thinking")?.let {
                        block.delta.append(it)
                        emit(LlmEvent.Reasoning(it))
                    }
                    "input_json_delta" -> delta.str("partial_json")?.let { block.delta.append(it) }
                    "signature_delta" -> block.signature = delta.str("signature")
                }
            }
            "message_delta" -> {
                reason = value.obj("delta")?.str("stop_reason") ?: reason
                value.obj("usage")?.let { usage = JsonObject(usage + it) }
            }
            "message_stop" -> emitBlocks(blocks.values.map(::finalBlock))
        }
    }

    private suspend fun emitOpeningText(block: JsonObject) {
        when (block.str("type")) {
            "text" -> block.str("text")?.takeIf { it.isNotEmpty() }?.let { emit(LlmEvent.Content(it)) }
            "thinking" -> block.str("thinking")?.takeIf { it.isNotEmpty() }?.let { emit(LlmEvent.Reasoning(it)) }
        }
    }

    private fun finalBlock(block: Block) = buildJsonObject {
        block.original.forEach { (key, value) -> put(key, value) }
        when (block.original.str("type")) {
            "text" -> put("text", block.original.str("text").orEmpty() + block.delta)
            "thinking" -> {
                put("thinking", block.original.str("thinking").orEmpty() + block.delta)
                block.signature?.let { put("signature", it) }
            }
            "tool_use" -> if (block.delta.isNotEmpty()) {
                put("input", AgentJson.parseObjectOrNull(block.delta.toString())
                    ?: throw LlmException("Anthropic tool input is incomplete"))
            }
        }
    }

    private suspend fun emitBlocks(content: List<JsonObject>) {
        val calls = content.filter { it.str("type") == "tool_use" }
        if (calls.isNotEmpty() && reason == "max_tokens") {
            throw LlmException("Anthropic reached the output token limit during a tool call")
        }
        calls.forEachIndexed { index, call ->
            val id = call.str("id") ?: throw LlmException("Anthropic tool call has no id")
            val name = call.str("name") ?: throw LlmException("Anthropic tool call has no name")
            emit(LlmEvent.ToolDelta(index, id, name, call.obj("input")?.toString() ?: "{}"))
        }
        if (calls.isNotEmpty() && content.any { it.str("type") in setOf("thinking", "redacted_thinking") }) {
            remember(content)
        }
        val read = usage.num("cache_read_input_tokens")
        val write = usage.num("cache_creation_input_tokens")
        if (usage.isNotEmpty()) emit(LlmEvent.Used(Usage(
            promptTokens = (usage.num("input_tokens") ?: 0) + (read ?: 0) + (write ?: 0),
            completionTokens = usage.num("output_tokens") ?: 0,
            cacheReadInputTokens = read,
            cacheWriteInputTokens = write,
        )))
        finished = true
    }
}
