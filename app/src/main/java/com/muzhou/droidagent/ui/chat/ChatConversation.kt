package com.muzhou.droidagent.ui.chat

import com.muzhou.droidagent.agent.AgentEvent
import com.muzhou.droidagent.agent.TodoItem
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.Usage
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import java.util.UUID

class ChatApproval internal constructor(val request: ApprovalRequest) {
    internal val decision = CompletableDeferred<ApprovalDecision>()
}

internal data class ChatConversationUi(
    val items: List<ChatItem>,
    val isRunning: Boolean = false,
    val todo: List<TodoItem> = emptyList(),
    val usage: Usage? = null,
    val contextStats: AgentEvent.ContextStats? = null,
    val pendingApproval: ChatApproval? = null,
)

internal class ChatConversation(
    val sessionId: String,
    var history: MutableList<ChatMessage>,
    var ui: ChatConversationUi,
)

internal class ChatRun(val conversation: ChatConversation) {
    val sessionId: String get() = conversation.sessionId
    val id = UUID.randomUUID().toString()
    var stopRequested = false
    val approvalMutex = Mutex()
    var job: Job? = null
    var noteWrite: Job? = null

    @Volatile var lastActivityAt = 0L
    private val pendingSubagents = mutableSetOf<String>()

    fun recordActivity(event: AgentEvent, now: Long) {
        lastActivityAt = now
        when (event) {
            is AgentEvent.ToolCallStarted -> if (event.name == "task") pendingSubagents.add(event.toolCallId)
            is AgentEvent.ToolCallFinished -> pendingSubagents.remove(event.toolCallId)
            else -> Unit
        }
    }

    // Child streams are private to their own loops, so the parent may be silent for a long time.
    fun isUnresponsive(now: Long): Boolean =
        pendingSubagents.isEmpty() && conversation.ui.pendingApproval == null &&
            now - lastActivityAt > 12 * 60_000L

    val streamLock = Any()
    val pendingText = LinkedHashMap<String, StringBuilder>()
    val pendingReasoning = LinkedHashMap<String, StringBuilder>()
    var flushJob: Job? = null
}

internal fun ChatUiState.withConversation(ui: ChatConversationUi): ChatUiState = copy(
    items = ui.items,
    isRunning = ui.isRunning,
    todo = ui.todo,
    usage = ui.usage,
    contextStats = ui.contextStats,
    pendingApproval = ui.pendingApproval,
)
