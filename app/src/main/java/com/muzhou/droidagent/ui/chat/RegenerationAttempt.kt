package com.muzhou.droidagent.ui.chat

import com.muzhou.droidagent.agent.AgentEvent
import com.muzhou.droidagent.agent.CommittedMessage

internal class RegenerationAttempt(
    private val saveToolMessage: suspend (CommittedMessage) -> Unit,
) {
    private var finalReply: CommittedMessage? = null
    private var finished = false
    private var failed = false
    var hasToolMessages = false
        private set

    suspend fun onMessage(committed: CommittedMessage) {
        val message = committed.message
        if (message.role == "tool" || !message.toolCalls.isNullOrEmpty()) {
            // Retain tool actions even if the next model request fails.
            saveToolMessage(committed)
            hasToolMessages = true
        } else if (message.role == "assistant") {
            finalReply = committed
        }
    }

    fun onEvent(event: AgentEvent) {
        when (event) {
            AgentEvent.Finished -> finished = true
            is AgentEvent.Error, AgentEvent.Cancelled -> failed = true
            else -> Unit
        }
    }

    fun completedReply(): CommittedMessage? =
        finalReply?.takeIf { finished && !failed && it.message.plainText().isNotBlank() }
}
