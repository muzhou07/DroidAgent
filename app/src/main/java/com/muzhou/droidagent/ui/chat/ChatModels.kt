package com.muzhou.droidagent.ui.chat

import com.muzhou.droidagent.agent.TodoItem
import com.muzhou.droidagent.agent.AgentEvent
import com.muzhou.droidagent.agent.SubagentRunInfo
import com.muzhou.droidagent.agent.llm.Usage
import com.muzhou.droidagent.agent.mcp.McpServerState
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.Session
import com.muzhou.droidagent.data.SessionSearchHit

enum class ToolStatus { WAITING, RUNNING, DONE, ERROR }

data class UiToolCall(
    val id: String,
    val name: String,
    val arguments: String,
    val output: String = "",
    val status: ToolStatus = ToolStatus.WAITING,
    val summary: String? = null,
    val subagentRun: SubagentRunInfo? = null,
)

sealed interface ChatItem {
    val key: String

    data class User(
        override val key: String,
        val text: String,
        val attachments: List<String> = emptyList(),
        val imageCount: Int = 0,
        val createdAt: Long = System.currentTimeMillis(),
    ) : ChatItem

    data class Assistant(
        override val key: String,
        val text: String = "",
        val reasoning: String = "",
        val toolCalls: List<UiToolCall> = emptyList(),
        val streaming: Boolean = true,
        val interrupted: Boolean = false,
        val createdAt: Long = System.currentTimeMillis(),
        val usage: Usage? = null,
        val elapsedMs: Long = 0L,
        val firstTokenMs: Long = 0L,
    ) : ChatItem

    data class Note(
        override val key: String,
        val text: String,
        val error: Boolean = false,
    ) : ChatItem
}

data class ChatUiState(
    val ready: Boolean = false,
    val sessions: List<Session> = emptyList(),
    val searchHits: List<SessionSearchHit> = emptyList(),
    val session: Session? = null,
    val workspaces: List<Workspace> = emptyList(),
    val workspace: Workspace? = null,
    val items: List<ChatItem> = emptyList(),
    val isRunning: Boolean = false,
    val runningSessionIds: Set<String> = emptySet(),
    val unreadCompletedSessionIds: Set<String> = emptySet(),
    val error: String? = null,
    /** 密钥/提供商密文无法解密时的常驻提示，设置页与聊天页都会展示。 */
    val secretWarning: String? = null,
    val todo: List<TodoItem> = emptyList(),
    val pendingApproval: ChatApproval? = null,
    val usage: Usage? = null,
    val settings: AppSettings = AppSettings(),
    val mcpStates: List<McpServerState> = emptyList(),
    val contextStats: AgentEvent.ContextStats? = null,
)

internal val ChatItem.Assistant.showsActions: Boolean
    get() = !streaming && (toolCalls.isEmpty() || interrupted) && (text.isNotBlank() || interrupted)

internal fun ChatUiState.regenerationTargetKey(): String? {
    if (isRunning) return null
    val userIndex = items.indexOfLast { it is ChatItem.User }
    if (userIndex < 0) return null
    return items.subList(userIndex + 1, items.size)
        .lastOrNull { it is ChatItem.Assistant && it.showsActions }?.key
}

data class AttachmentInput(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
    val isImage: Boolean,
)
