package com.muzhou.droidagent.agent.history

import com.muzhou.droidagent.agent.llm.ChatMessage

/**
 * 会话历史清洗的唯一实现。
 *
 * 两处曾经各自维护过一套相同的规则：
 * - `ChatViewModel` 在加载会话 / 重新生成时清洗持久化历史；
 * - `AgentLoop` 在每轮请求前再次清洗。
 *
 * 现在统一到这里，避免孤儿工具结果、被中断的 tool call 等规则出现分叉。
 */
object HistorySanitizer {
    const val INTERRUPTED_TOOL_RESULT = "Tool call was interrupted before returning a result."

    private const val MAX_TOOL_OUTPUT_CHARS = 24_000
    private const val MAX_ASSISTANT_CHARS = 32_000

    /** 结构化清洗：去掉本地 note 消息、孤儿工具结果和空 assistant，并补齐被中断的工具调用。 */
    fun sanitize(messages: List<ChatMessage>): List<ChatMessage> = build(messages, forRequest = false)

    /** 在 [sanitize] 基础上按请求要求清理推理、错误标记与超长内容。 */
    fun forRequest(messages: List<ChatMessage>): List<ChatMessage> = build(messages, forRequest = true)

    private fun build(messages: List<ChatMessage>, forRequest: Boolean): List<ChatMessage> {
        val output = ArrayList<ChatMessage>(messages.size + 4)
        val pending = LinkedHashMap<String, String>()

        fun flushPending() {
            pending.forEach { (id, name) ->
                output.add(ChatMessage.tool(id, name, INTERRUPTED_TOOL_RESULT))
            }
            pending.clear()
        }

        for (message in messages) {
            when (message.role) {
                "note", "note_error" -> continue

                "assistant" -> {
                    val text = message.plainText()
                    if (text.isBlank() && message.toolCalls.isNullOrEmpty()) continue
                    flushPending()
                    output.add(if (forRequest) normalizeForRequest(message, text) else message)
                    message.toolCalls?.forEach { pending[it.id] = it.function.name }
                }

                "tool" -> {
                    val id = message.toolCallId
                    if (id == null || pending.remove(id) == null) continue
                    if (forRequest) {
                        val text = message.plainText()
                        val clean = message.copy(isError = null, subagentRun = null)
                        output.add(
                            if (text.isBlank()) {
                                clean.copyWithContent("(empty tool result)")
                            } else {
                                normalizeForRequest(clean, text)
                            },
                        )
                    } else {
                        output.add(message)
                    }
                }

                else -> {
                    flushPending()
                    output.add(message)
                }
            }
        }
        flushPending()
        return output
    }

    private fun normalizeForRequest(message: ChatMessage, text: String): ChatMessage {
        val normalized = if (message.role == "assistant") {
            message.copy(reasoningContent = null)
        } else {
            message
        }
        return when {
            normalized.role == "tool" && text.length > MAX_TOOL_OUTPUT_CHARS ->
                normalized.copyWithContent(text.take(MAX_TOOL_OUTPUT_CHARS) + "\n…(tool output truncated)")

            normalized.role == "assistant" && text.length > MAX_ASSISTANT_CHARS ->
                normalized.copyWithContent(text.take(MAX_ASSISTANT_CHARS) + "\n…(content truncated)")

            else -> normalized
        }
    }
}
