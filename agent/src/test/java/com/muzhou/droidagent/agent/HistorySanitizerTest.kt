package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.history.HistorySanitizer
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.FunctionCall
import com.muzhou.droidagent.agent.llm.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySanitizerTest {
    private fun call(id: String, name: String = "read_file") =
        ToolCall(id = id, function = FunctionCall(name = name))

    @Test
    fun dropsNotesAndOrphanToolResults() {
        val messages = listOf(
            ChatMessage.user("hello"),
            ChatMessage.note("local note"),
            ChatMessage.note("local error", error = true),
            ChatMessage.tool("orphan", "read_file", "orphan output"),
            ChatMessage.assistant("answer"),
        )

        val sanitized = HistorySanitizer.sanitize(messages)

        assertEquals(listOf("user", "assistant"), sanitized.map { it.role })
    }

    @Test
    fun fillsInterruptedToolCalls() {
        val messages = listOf(
            ChatMessage.user("go"),
            ChatMessage.assistant("", toolCalls = listOf(call("1"), call("2", "grep"))),
            ChatMessage.tool("1", "read_file", "ok"),
        )

        val sanitized = HistorySanitizer.sanitize(messages)

        assertEquals(listOf("user", "assistant", "tool", "tool"), sanitized.map { it.role })
        assertEquals("1", sanitized[2].toolCallId)
        assertEquals("2", sanitized[3].toolCallId)
        assertTrue(sanitized[3].plainText().contains("interrupted"))
    }

    @Test
    fun dropsEmptyAssistantEvenWithReasoning() {
        val messages = listOf(
            ChatMessage.user("hi"),
            ChatMessage.assistant("", reasoning = "thinking"),
        )

        assertEquals(listOf("user"), HistorySanitizer.sanitize(messages).map { it.role })
        assertEquals(listOf("user"), HistorySanitizer.forRequest(messages).map { it.role })
    }

    @Test
    fun requestModeClearsReasoningAndLocalToolMetadata() {
        val subagentRun = SubagentRunInfo("General", "Main / test-model", ReasoningEffort.LOW, AgentMode.PLAN)
        val messages = listOf(
            ChatMessage.user("go"),
            ChatMessage.assistant("text", reasoning = "secret", toolCalls = listOf(call("1"))),
            ChatMessage.tool("1", "task", "out", isError = true).copy(subagentRun = subagentRun),
        )

        val request = HistorySanitizer.forRequest(messages)

        assertNull(request[1].reasoningContent)
        assertNull(request[2].isError)
        assertNull(request[2].subagentRun)

        val history = HistorySanitizer.sanitize(messages)
        assertEquals("secret", history[1].reasoningContent)
        assertEquals(true, history[2].isError)
        assertEquals(subagentRun, history[2].subagentRun)
    }

    @Test
    fun requestModeTruncatesLongToolOutput() {
        val longOutput = "x".repeat(30_000)
        val messages = listOf(
            ChatMessage.user("go"),
            ChatMessage.assistant("", toolCalls = listOf(call("1"))),
            ChatMessage.tool("1", "read_file", longOutput),
        )

        val text = HistorySanitizer.forRequest(messages)[2].plainText()

        assertTrue(text.length < longOutput.length)
        assertTrue(text.endsWith("…(tool output truncated)"))
    }

    @Test
    fun keepsOrderAcrossRounds() {
        val messages = listOf(
            ChatMessage.system("system"),
            ChatMessage.user("u1"),
            ChatMessage.assistant("", toolCalls = listOf(call("a"))),
            ChatMessage.tool("a", "read_file", "r1"),
            ChatMessage.assistant("a1"),
            ChatMessage.user("u2"),
        )

        val sanitized = HistorySanitizer.sanitize(messages)

        assertEquals(
            listOf("system", "user", "assistant", "tool", "assistant", "user"),
            sanitized.map { it.role },
        )
    }

    @Test
    fun partialToolResultKeepsOnlyMatchingIds() {
        val messages = listOf(
            ChatMessage.user("go"),
            ChatMessage.assistant("", toolCalls = listOf(call("a"), call("b"))),
            ChatMessage.tool("b", "grep", "b-result"),
        )

        val sanitized = HistorySanitizer.forRequest(messages)

        assertEquals(listOf("user", "assistant", "tool", "tool"), sanitized.map { it.role })
        // 实际返回的 b 先写入，未返回的 a 在末尾补齐
        assertEquals("b", sanitized[2].toolCallId)
        assertEquals("b-result", sanitized[2].plainText())
        assertEquals("a", sanitized[3].toolCallId)
    }
}
