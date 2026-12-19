package com.muzhou.droidagent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegenerationTargetTest {
    @Test
    fun latestAnswerIsTheTargetEvenWithAFollowingNote() {
        val state = ChatUiState(items = listOf(
            ChatItem.User("first", "First question"),
            answer("old"),
            ChatItem.User("latest", "Latest question"),
            answer("new"),
            ChatItem.Note("done", "Background job finished"),
        ))

        assertEquals("new", state.regenerationTargetKey())
    }

    @Test
    fun latestQuestionWithNoAnswerCannotFallBackToAnOlderAnswer() {
        val state = ChatUiState(items = listOf(
            ChatItem.User("first", "First question"),
            answer("old"),
            ChatItem.User("latest", "Latest question"),
            ChatItem.Note("error", "Request failed", error = true),
        ))

        assertNull(state.regenerationTargetKey())
    }

    @Test
    fun runningRegenerationTemporarilyHidesTheTarget() {
        val state = ChatUiState(
            isRunning = true,
            items = listOf(ChatItem.User("prompt", "Question"), answer("old")),
        )

        assertNull(state.regenerationTargetKey())
    }

    @Test
    fun failedRegenerationLeavesTheOriginalAnswerAvailableAfterItsToolRecords() {
        val state = ChatUiState(items = listOf(
            ChatItem.User("prompt", "Question"),
            answer("original"),
            ChatItem.Assistant(
                key = "tools",
                toolCalls = listOf(UiToolCall("call", "read_file", "{}", status = ToolStatus.DONE)),
                streaming = false,
            ),
            ChatItem.Note("error", "Regeneration failed", error = true),
        ))

        assertEquals("original", state.regenerationTargetKey())
    }

    @Test
    fun interruptedLatestResponseCanStillBeRetried() {
        val state = ChatUiState(items = listOf(
            ChatItem.User("prompt", "Question"),
            ChatItem.Assistant(key = "interrupted", streaming = false, interrupted = true),
        ))

        assertEquals("interrupted", state.regenerationTargetKey())
    }

    private fun answer(key: String) = ChatItem.Assistant(key, text = "Answer", streaming = false)
}
