package com.muzhou.droidagent.agent.llm

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal class ResponsesProtocol(config: LlmConfig, emit: suspend (LlmEvent) -> Unit) :
    NativeProtocol(config, emit) {
    private val completedItems = sortedMapOf<Int, JsonObject>()
    private var streamedText = false

    override fun body(messages: List<ChatMessage>, tools: List<ToolDefinition>, stream: Boolean) = buildJsonObject {
        put("model", config.model)
        put("stream", stream)
        put("store", false)
        config.maxTokens?.let { put("max_output_tokens", it) }
        if (config.model.lowercase().matches(Regex("^(gpt-5|o[1-9]).*"))) {
            config.reasoningEffort?.takeUnless { it == "none" }?.let {
                putJsonObject("reasoning") { put("effort", if (it == "max") "high" else it) }
            }
            if (tools.isNotEmpty()) putJsonArray("include") { add("reasoning.encrypted_content") }
        } else {
            config.temperature?.let { put("temperature", it) }
        }
        putJsonArray("input") {
            for (message in messages) {
                when (message.role) {
                    "system", "developer" -> add(buildJsonObject {
                        put("role", "developer")
                        put("content", message.plainText())
                    })
                    "user" -> add(buildJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            message.promptParts().forEach { part ->
                                add(buildJsonObject {
                                    if (part.imageUrl != null) {
                                        put("type", "input_image")
                                        put("image_url", part.imageUrl)
                                        put("detail", "auto")
                                    } else {
                                        put("type", "input_text")
                                        put("text", part.text.orEmpty())
                                    }
                                })
                            }
                        }
                    })
                    "assistant" -> {
                        continuation(message).forEach { add(it) }
                        if (message.plainText().isNotBlank()) add(buildJsonObject {
                            put("role", "assistant")
                            put("content", message.plainText())
                        })
                        message.toolCalls.orEmpty().forEach { call ->
                            add(buildJsonObject {
                                put("type", "function_call")
                                put("call_id", call.id)
                                put("name", call.function.name)
                                put("arguments", call.function.arguments)
                            })
                        }
                    }
                    "tool" -> message.toolCallId?.let { id ->
                        add(buildJsonObject {
                            put("type", "function_call_output")
                            put("call_id", id)
                            put("output", message.plainText())
                        })
                    }
                }
            }
        }
        if (tools.isNotEmpty()) put("tools", buildJsonArray {
            tools.forEach { tool ->
                add(buildJsonObject {
                    put("type", "function")
                    put("name", tool.function.name)
                    put("description", tool.function.description)
                    put("parameters", tool.function.parameters)
                    put("strict", false)
                })
            }
        })
    }

    override suspend fun accept(value: JsonObject, full: Boolean) {
        if (full) {
            complete(value)
            return
        }
        when (value.str("type")) {
            "response.output_text.delta", "response.refusal.delta" -> value.str("delta")?.let {
                if (it.isNotEmpty()) {
                    streamedText = true
                    emit(LlmEvent.Content(it))
                }
            }
            "response.reasoning_summary_text.delta" -> value.str("delta")?.let { emit(LlmEvent.Reasoning(it)) }
            "response.output_item.done" -> value.obj("item")?.let { completedItems[value.num("output_index") ?: 0] = it }
            "response.completed" -> complete(value.obj("response") ?: value)
            "error", "response.failed", "response.incomplete" -> fail(value.obj("response") ?: value)
        }
    }

    private fun fail(value: JsonObject): Nothing = throw LlmException(
        value.obj("error")?.str("message") ?: value.str("message")
        ?: value.obj("incomplete_details")?.str("reason") ?: "Responses API did not complete",
    )

    private suspend fun complete(value: JsonObject) {
        if (value.obj("error") != null || value.str("status") in setOf("failed", "incomplete", "cancelled")) fail(value)
        val items = value.objects("output").ifEmpty { completedItems.values.toList() }
        if (!streamedText) {
            items.filter { it.str("type") == "message" }.flatMap { it.objects("content") }
                .forEach { part -> (part.str("text") ?: part.str("refusal"))?.let { emit(LlmEvent.Content(it)) } }
        }
        items.filter { it.str("type") == "function_call" }.forEachIndexed { index, item ->
            if (item.str("status") == "incomplete") throw LlmException("Responses API function call is incomplete")
            val id = item.str("call_id") ?: throw LlmException("Responses API function call has no call_id")
            val name = item.str("name") ?: throw LlmException("Responses API function call has no name")
            emit(LlmEvent.ToolDelta(index, id, name, item.str("arguments") ?: "{}"))
        }
        remember(items.filter { it.str("type") == "reasoning" && !it.str("encrypted_content").isNullOrBlank() })
        value.obj("usage")?.let { usage ->
            emit(LlmEvent.Used(Usage(
                promptTokens = usage.num("input_tokens") ?: 0,
                completionTokens = usage.num("output_tokens") ?: 0,
                totalTokens = usage.num("total_tokens") ?: 0,
                promptCacheHitTokens = usage.obj("input_tokens_details")?.num("cached_tokens"),
            )))
        }
        finished = true
        reason = value.str("status")
    }
}
