package com.muzhou.droidagent.ui.chat

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** Loading prevents new sends until the visible session is ready. Existing runs keep their own reservations. */
internal class ChatSessionOperations {
    private val changes = Mutex()
    private val runs = ConcurrentHashMap<String, ChatRun>()

    fun tryStart(conversation: ChatConversation): ChatRun? {
        if (!changes.tryLock()) return null
        try {
            val run = ChatRun(conversation)
            return run.takeIf { runs.putIfAbsent(run.sessionId, run) == null }
        } finally {
            changes.unlock()
        }
    }

    fun runFor(sessionId: String): ChatRun? = runs[sessionId]

    fun runningSessionIds(): Set<String> = runs.keys.toSet()

    fun owns(run: ChatRun): Boolean = runFor(run.sessionId) === run

    fun complete(run: ChatRun) {
        runs.remove(run.sessionId, run)
    }

    suspend fun change(block: suspend () -> Unit) {
        changes.withLock { block() }
    }
}
