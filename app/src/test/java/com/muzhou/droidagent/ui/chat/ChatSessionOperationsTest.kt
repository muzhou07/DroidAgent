package com.muzhou.droidagent.ui.chat

import com.muzhou.droidagent.agent.AgentEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSessionOperationsTest {
    @Test
    fun inactivityTimerRestartsWhenTheLastSubagentReturns() {
        val run = ChatRun(conversation("chat"))
        val hour = 60 * 60_000L
        run.recordActivity(AgentEvent.ToolCallStarted("a", "task", "{}"), 0)
        run.recordActivity(AgentEvent.ToolCallStarted("b", "task", "{}"), 0)
        assertFalse(run.isUnresponsive(hour))
        run.recordActivity(AgentEvent.ToolCallFinished("b", "failed", true, null), hour)
        assertFalse(run.isUnresponsive(2 * hour))
        run.recordActivity(AgentEvent.ToolCallFinished("a", "done", false, null), 2 * hour)
        assertFalse(run.isUnresponsive(2 * hour + 60_000))
        assertTrue(run.isUnresponsive(2 * hour + 13 * 60_000))
    }

    @Test
    fun sessionLoadExcludesRunsUntilHistoryIsReady() = runTest {
        val operations = ChatSessionOperations()
        val finishLoading = CompletableDeferred<Unit>()
        var activeSession = "old"
        val switch = launch(start = CoroutineStart.UNDISPATCHED) {
            operations.change {
                finishLoading.await()
                activeSession = "new"
            }
        }

        assertNull(operations.tryStart(conversation(activeSession)))
        finishLoading.complete(Unit)
        switch.join()

        val run = checkNotNull(operations.tryStart(conversation(activeSession)))
        assertEquals("new", run.sessionId)
    }

    @Test
    fun runningChatsAllowSwitchingAndKeepSeparateReservations() = runTest {
        val operations = ChatSessionOperations()
        val first = checkNotNull(operations.tryStart(conversation("first")))
        assertNull(operations.tryStart(conversation("first")))
        operations.change { assertTrue(operations.owns(first)) }

        val second = checkNotNull(operations.tryStart(conversation("second")))
        assertEquals(setOf("first", "second"), operations.runningSessionIds())
        assertTrue(operations.runFor("second") === second)

        operations.complete(first)
        val replacement = checkNotNull(operations.tryStart(conversation("first")))
        operations.complete(first)
        assertFalse(operations.owns(first))
        assertTrue(operations.owns(replacement))
        assertTrue(operations.owns(second))
        assertNull(operations.tryStart(conversation("first")))
    }

    private fun conversation(id: String) = ChatConversation(id, mutableListOf(), ChatConversationUi(emptyList()))
}
