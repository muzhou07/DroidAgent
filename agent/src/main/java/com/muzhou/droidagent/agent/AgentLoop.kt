package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.history.HistorySanitizer
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.LlmEvent
import com.muzhou.droidagent.agent.llm.LlmClient
import com.muzhou.droidagent.agent.llm.NativeContinuation
import com.muzhou.droidagent.agent.llm.ToolCall
import com.muzhou.droidagent.agent.llm.FunctionCall
import com.muzhou.droidagent.agent.llm.Usage
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalRequest
import com.muzhou.droidagent.agent.tool.TaskTool
import com.muzhou.droidagent.agent.tool.ToolContext
import com.muzhou.droidagent.agent.tool.ToolPolicy
import com.muzhou.droidagent.agent.tool.ToolRegistry
import com.muzhou.droidagent.agent.tool.ToolResult
import com.muzhou.droidagent.agent.util.AgentJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** 同一轮的多个 `task` 调用在开启并行子代理时才允许并发执行。 */
internal fun shouldRunParallelToolCalls(names: List<String>, settings: AgentSettings): Boolean =
    settings.parallelSubAgents && names.size > 1 && names.all { it == "task" }

data class CommittedMessage(
    val id: String,
    val message: ChatMessage,
    val usage: Usage? = null,
    val elapsedMs: Long = 0L,
    val firstTokenMs: Long = 0L,
)

class ToolCallAccumulator {
    private class Acc(var id: String?, val name: StringBuilder, val args: StringBuilder)

    private val calls = sortedMapOf<Int, Acc>()

    fun accept(delta: LlmEvent.ToolDelta) {
        val acc = calls.getOrPut(delta.index) { Acc(null, StringBuilder(), StringBuilder()) }
        delta.id?.takeIf { it.isNotBlank() }?.let { acc.id = it }
        delta.name?.let { acc.name.append(it) }
        delta.arguments?.let { acc.args.append(it) }
    }

    fun build(): List<ToolCall> = calls.mapNotNull { (index, acc) ->
        val name = acc.name.toString().trim()
        if (name.isEmpty()) return@mapNotNull null
        ToolCall(
            id = acc.id ?: "call_${index}_${UUID.randomUUID().toString().take(6)}",
            function = FunctionCall(name = name, arguments = acc.args.toString()),
        )
    }
}

class AgentLoop(
    private val client: LlmClient,
    private val registry: ToolRegistry,
    private val toolContext: ToolContext,
    private val workspaceInfo: WorkspaceInfo,
    private val onMessage: suspend (CommittedMessage) -> Unit,
) {
    private val settingsProvider: () -> AgentSettings = { toolContext.settings }
    private val historyLock = Any()
    private val eventSink: (AgentEvent) -> Unit = toolContext.events
    private var projectRules: String? = null

    suspend fun run(history: MutableList<ChatMessage>) {
        projectRules = readProjectRules()
        val settings = settingsProvider()
        val maxRounds = settings.maxIterations.coerceIn(1, 200)
        if (history.none { it.role == "user" }) {
            eventSink(AgentEvent.Error(settings.strings.noUserMessage(), fatal = true))
            return
        }
        var round = 0
        while (round < maxRounds) {
            currentCoroutineContext().ensureActive()
            round++
            eventSink(AgentEvent.TurnStarted)
            val system = buildSystemPrompt()
            maybeCompact(history, system)
            val finalSystem = buildSystemPrompt()
            val toolDefinitions = registry.all().map { tool ->
                com.muzhou.droidagent.agent.llm.ToolDefinition(
                    function = com.muzhou.droidagent.agent.llm.FunctionDefinition(
                        name = tool.name,
                        description = tool.description,
                        parameters = tool.parameters,
                    ),
                )
            }
            val systemTokens = TokenEstimator.estimateText(finalSystem)
            val toolTokens = toolDefinitions.sumOf { definition ->
                TokenEstimator.estimateText(definition.function.name) +
                    TokenEstimator.estimateText(definition.function.description) +
                    TokenEstimator.estimateText(definition.function.parameters.toString()) + 8
            }
            val messageTokens = TokenEstimator.estimateMessages(history)
            eventSink(
                AgentEvent.ContextStats(
                    systemTokens = systemTokens,
                    toolTokens = toolTokens,
                    messageTokens = messageTokens,
                    totalTokens = systemTokens + toolTokens + messageTokens,
                    windowTokens = settings.contextWindowTokens,
                ),
            )
            val requestMessages = mergeSystemMessages(
                listOf(ChatMessage.system(finalSystem)) + HistorySanitizer.forRequest(history),
            )
            val messageId = "asst_" + UUID.randomUUID().toString().take(8)
            val text = StringBuilder()
            val reasoning = StringBuilder()
            val accumulator = ToolCallAccumulator()
            var streamError: String? = null
            var usage: Usage? = null
            var nativeContinuation: NativeContinuation? = null
            var firstTokenMs = 0L
            val roundStart = System.currentTimeMillis()
            try {
                client.streamChat(
                    config = settings.requestConfig(),
                    messages = requestMessages,
                    tools = toolDefinitions,
                ) { event ->
                    when (event) {
                        is LlmEvent.Content -> {
                            if (firstTokenMs == 0L) {
                                firstTokenMs = System.currentTimeMillis() - roundStart
                            }
                            text.append(event.text)
                            eventSink(AgentEvent.AssistantDelta(messageId, event.text))
                        }
                        is LlmEvent.Reasoning -> {
                            if (firstTokenMs == 0L) {
                                firstTokenMs = System.currentTimeMillis() - roundStart
                            }
                            reasoning.append(event.text)
                            eventSink(AgentEvent.ReasoningDelta(messageId, event.text))
                        }
                        is LlmEvent.ToolDelta -> accumulator.accept(event)
                        is LlmEvent.Used -> usage = event.usage
                        is LlmEvent.Continuation -> nativeContinuation = event.value
                        is LlmEvent.Finished -> Unit
                    }
                }
            } catch (cancelled: CancellationException) {
                val elapsedMs = System.currentTimeMillis() - roundStart
                if (text.isNotBlank() || reasoning.isNotBlank()) {
                    val partial = ChatMessage.assistant(text.toString(), reasoning.toString())
                    history.add(partial)
                    withContext(NonCancellable) {
                        onMessage(
                            CommittedMessage(
                                id = messageId,
                                message = partial,
                                usage = usage,
                                elapsedMs = elapsedMs,
                                firstTokenMs = firstTokenMs,
                            ),
                        )
                    }
                }
                eventSink(AgentEvent.Cancelled)
                return
            } catch (e: Exception) {
                streamError = e.message ?: e.javaClass.simpleName
            }

            val elapsedMs = System.currentTimeMillis() - roundStart
            val toolCalls = accumulator.build()
            // 流在工具参数中途断掉时，accumulator 里的 toolCalls 可能是不完整 JSON。
            // 只保留已经生成的文本/推理，绝不把残缺工具调用写入历史和数据库。
            if (streamError != null && text.isEmpty() && reasoning.isEmpty()) {
                eventSink(AgentEvent.Error(settings.strings.modelRequestFailed(streamError.toString()), fatal = true))
                eventSink(AgentEvent.Finished)
                return
            }
            if (text.isEmpty() && reasoning.isEmpty() && toolCalls.isEmpty()) {
                eventSink(AgentEvent.Error(settings.strings.modelEmptyResponse(), fatal = true))
                eventSink(AgentEvent.Finished)
                return
            }

            val assistant = ChatMessage.assistant(
                text = text.toString(),
                reasoning = reasoning.toString().takeIf { it.isNotBlank() },
                toolCalls = if (streamError != null) null else toolCalls,
                nativeContinuation = if (streamError == null) nativeContinuation else null,
            )
            history.add(assistant)
            withContext(NonCancellable) {
                onMessage(
                    CommittedMessage(
                        id = messageId,
                        message = assistant,
                        usage = usage,
                        elapsedMs = elapsedMs,
                        firstTokenMs = firstTokenMs,
                    ),
                )
            }
            eventSink(AgentEvent.RoundCommitted(messageId))
            eventSink(
                AgentEvent.UsageUpdated(
                    messageId = messageId,
                    usage = usage,
                    elapsedMs = elapsedMs,
                    firstTokenMs = firstTokenMs,
                ),
            )

            if (streamError != null) {
                eventSink(AgentEvent.Error(settings.strings.responseInterrupted(streamError.toString()), fatal = true))
                eventSink(AgentEvent.Finished)
                return
            }

            if (toolCalls.isEmpty()) {
                eventSink(AgentEvent.Finished)
                return
            }

            if (shouldRunParallelToolCalls(toolCalls.map { it.function.name }, settings)) {
                runToolCallsInParallel(toolCalls, history)
            } else {
                for (call in toolCalls) {
                    runToolCall(call, history)
                }
            }
        }
        eventSink(AgentEvent.Error(settings.strings.maxRoundsReached(maxRounds), fatal = false))
        eventSink(AgentEvent.Finished)
    }

    private suspend fun runToolCall(call: ToolCall, history: MutableList<ChatMessage>) {
        currentCoroutineContext().ensureActive()
        eventSink(AgentEvent.ToolCallStarted(call.id, call.function.name, call.function.arguments))
        commitToolResult(call, executeCall(call), history)
    }

    /** 先为全部调用广播 Started（卡片按调用顺序出现），再在信号量限制下并发执行。 */
    private suspend fun runToolCallsInParallel(calls: List<ToolCall>, history: MutableList<ChatMessage>) {
        val limit = toolContext.settings.maxParallelSubAgents.coerceIn(1, calls.size)
        calls.forEach { call ->
            eventSink(AgentEvent.ToolCallStarted(call.id, call.function.name, call.function.arguments))
        }
        coroutineScope {
            val permits = Semaphore(limit)
            calls.forEach { call ->
                launch {
                    val result = permits.withPermit { executeCall(call) }
                    commitToolResult(call, result, history)
                }
            }
        }
    }

    private suspend fun executeCall(call: ToolCall): ToolResult {
        val args = parseArguments(call.function.arguments)
        return if (args == null) {
            ToolResult(
                toolContext.settings.strings.invalidToolArguments(call.function.arguments.take(500)),
                isError = true,
            )
        } else {
            executeTool(call, args)
        }
    }

    private suspend fun commitToolResult(
        call: ToolCall,
        result: ToolResult,
        history: MutableList<ChatMessage>,
    ) {
        val toolMessage = ChatMessage.tool(call.id, call.function.name, result.content, result.isError)
            .copy(subagentRun = result.subagentRun)
        synchronized(historyLock) { history.add(toolMessage) }
        withContext(NonCancellable) {
            onMessage(CommittedMessage("msg_" + UUID.randomUUID().toString().take(8), toolMessage))
        }
        eventSink(
            AgentEvent.ToolCallFinished(
                toolCallId = call.id,
                output = result.content,
                isError = result.isError,
                summary = result.summary,
                subagentRun = result.subagentRun,
            ),
        )
    }

    private suspend fun executeTool(call: ToolCall, args: JsonObject): ToolResult {
        val tool = registry.find(call.function.name)
            ?: return ToolResult(toolContext.settings.strings.unknownTool(call.function.name), isError = true)
        ToolPolicy.blockedReason(tool, toolContext.settings)?.let { reason ->
            return ToolResult(reason, isError = true)
        }
        if (tool.mutating && toolContext.settings.permissionMode == PermissionMode.ASK) {
            val approvals = toolContext.session.toolApprovals
            val identity = tool.approvalIdentity(toolContext)
            if (!approvals.allows(tool.name, identity)) {
                val preview = runCatching { tool.approvalPreview(args, toolContext) }
                    .getOrElse {
                        com.muzhou.droidagent.agent.tool.ApprovalPreview(
                            title = tool.summarize(args),
                            detail = args.toString().take(4000),
                        )
                    }
                val decision = toolContext.approval.request(
                    ApprovalRequest(
                        toolName = tool.name,
                        title = preview.title,
                        detail = preview.detail,
                        diff = preview.diff,
                        isSubagent = toolContext.session.depth > 0,
                    ),
                )
                currentCoroutineContext().ensureActive()
                when (decision) {
                    ApprovalDecision.DENY -> return ToolResult(
                        toolContext.settings.strings.approvalDenied(tool.name),
                        isError = true,
                    )
                    ApprovalDecision.ALLOW_SESSION -> approvals.allow(tool.name, identity)
                    ApprovalDecision.ALLOW_ONCE -> Unit
                }
            }
        }
        return try {
            // A subagent runs its own loop with individually bounded requests and tools.
            if (tool is TaskTool) {
                tool.execute(args, toolContext)
            } else {
                withTimeout(600_000) { tool.execute(args, toolContext) }
            }
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            ToolResult(toolContext.settings.strings.toolTimeout(tool.name), isError = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ToolResult(toolContext.settings.strings.toolFailed(e.message), isError = true)
        }
    }

    private fun parseArguments(raw: String): JsonObject? {
        if (raw.isBlank()) return JsonObject(emptyMap())
        return AgentJson.parseObjectOrNull(raw)
    }

    private fun buildSystemPrompt(): String = PromptBuilder.build(
        settings = toolContext.settings,
        workspace = workspaceInfo,
        todos = toolContext.session.todos,
        projectRules = projectRules,
        mcpSummary = toolContext.mcp?.summary() ?: emptyList(),
        depth = toolContext.session.depth,
        todoWriteAvailable = registry.find("todo_write") != null,
    )

    private suspend fun readProjectRules(): String? {
        val candidates = listOf("AGENTS.md", "DROIDAGENT.md", "CLAUDE.md", ".droidagent/INSTRUCTIONS.md")
        val found = ArrayList<String>()
        for (name in candidates) {
            val text = runCatching {
                if (toolContext.vfs.exists(name)) toolContext.vfs.readText(name, maxBytes = 256 * 1024) else null
            }.getOrNull() ?: continue
            found.add("### $name\n${text.take(6000)}")
            if (found.size >= 2) break
        }
        return found.joinToString("\n\n").ifBlank { null }
    }

    private suspend fun maybeCompact(history: MutableList<ChatMessage>, systemPrompt: String) {
        val window = settingsProvider().contextWindowTokens
        if (window < 8_000) return
        val estimated = TokenEstimator.estimateMessages(history) + TokenEstimator.estimateText(systemPrompt)
        if (estimated < (window * 0.75).toInt()) return
        if (history.size <= 2) return
        var split = (history.size - 8).coerceAtLeast(0)
        while (split > 0 && history[split].role == "tool") split--
        if (split <= 0) return
        val dropped = history.subList(0, split).toList()
        val transcript = dropped.joinToString("\n\n") { message ->
            "[${message.role}] " + message.plainText().take(3000)
        }
        val summary = try {
            client.complete(
                config = settingsProvider().requestConfig(),
                messages = listOf(
                    ChatMessage.system("You are a conversation summarizer. Output only the summary body."),
                    ChatMessage.user(PromptBuilder.compactionPrompt(transcript)),
                ),
                maxTokens = 1400,
                temperature = 0.2,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val summaryText = summary?.takeIf { it.isNotBlank() }
            ?: "(Earlier ${dropped.size} messages were omitted to save context. Modified files remain in the workspace.)"
        history.subList(0, split).clear()
        history.add(
            0,
            ChatMessage.system(
                "[Conversation summary]\n$summaryText\n\n(Above is a summary of earlier conversation; continue based on the real files in the workspace.)",
            ),
        )
    }

    /** 合并连续 system 消息，避免压缩摘要和主提示词形成两条 system。 */
    private fun mergeSystemMessages(messages: List<ChatMessage>): List<ChatMessage> {
        val result = ArrayList<ChatMessage>(messages.size)
        for (message in messages) {
            val previous = result.lastOrNull()
            if (message.role == "system" && previous?.role == "system") {
                val combined = listOf(previous.plainText(), message.plainText())
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                result[result.lastIndex] = ChatMessage.system(combined)
            } else {
                result.add(message)
            }
        }
        return result
    }
}
