package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.LlmClient
import com.muzhou.droidagent.agent.llm.LlmConfig
import com.muzhou.droidagent.agent.llm.LlmEvent
import com.muzhou.droidagent.agent.llm.ToolDefinition
import com.muzhou.droidagent.agent.tool.AgentTool
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalHandler
import com.muzhou.droidagent.agent.tool.Schemas
import com.muzhou.droidagent.agent.tool.ToolContext
import com.muzhou.droidagent.agent.tool.ToolRegistry
import com.muzhou.droidagent.agent.tool.ToolResult
import com.muzhou.droidagent.agent.web.WebTools
import com.muzhou.droidagent.agent.workspace.LocalFileSystem
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AgentLoopTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("agent-loop-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun completesWithoutToolCalls() = runBlocking {
        val harness = harness(listOf(listOf(LlmEvent.Content("hello"), LlmEvent.Finished("stop"))))
        val history = mutableListOf(ChatMessage.user("hi"))

        harness.loop.run(history)

        assertEquals(listOf("user", "assistant"), history.map { it.role })
        assertEquals("hello", history.last().plainText())
        assertEquals(1, harness.client.requests.size)
        assertTrue(harness.committed.any { it.message.role == "assistant" && it.message.plainText() == "hello" })
        assertTrue(harness.events.any { it is AgentEvent.Finished })
    }

    @Test
    fun executesToolAndFeedsResultIntoNextRound() = runBlocking {
        val harness = harness(
            listOf(
                listOf(
                    LlmEvent.ToolDelta(0, "call_1", "echo", "{\"text\":\"ping\"}"),
                    LlmEvent.Finished("tool_calls"),
                ),
                listOf(LlmEvent.Content("done"), LlmEvent.Finished("stop")),
            ),
        )
        val history = mutableListOf(ChatMessage.user("hi"))

        harness.loop.run(history)

        assertEquals(1, harness.echo.executions)
        assertEquals(2, harness.client.requests.size)
        val toolMessage = harness.client.requests[1].first { it.role == "tool" }
        assertEquals("call_1", toolMessage.toolCallId)
        assertEquals("echo:ping", toolMessage.plainText())
        assertEquals(listOf("user", "assistant", "tool", "assistant"), history.map { it.role })
        assertEquals("done", history.last().plainText())
        assertTrue(harness.events.any { it is AgentEvent.ToolCallFinished })
    }

    @Test
    fun deniedMutatingToolIsNotExecuted() = runBlocking {
        var approvals = 0
        val harness = harness(
            responses = listOf(
                listOf(
                    LlmEvent.ToolDelta(0, "call_1", "echo", "{\"text\":\"ping\"}"),
                    LlmEvent.Finished("tool_calls"),
                ),
                listOf(LlmEvent.Content("done"), LlmEvent.Finished("stop")),
            ),
            mutating = true,
            permissionMode = PermissionMode.ASK,
            approval = ApprovalHandler {
                approvals++
                ApprovalDecision.DENY
            },
        )
        val history = mutableListOf(ChatMessage.user("hi"))

        harness.loop.run(history)

        assertEquals(1, approvals)
        assertEquals(0, harness.echo.executions)
        val historyTool = history.first { it.role == "tool" }
        assertEquals(true, historyTool.isError)
        val requestTool = harness.client.requests[1].first { it.role == "tool" }
        assertEquals("call_1", requestTool.toolCallId)
        assertEquals("done", history.last().plainText())
    }

    @Test
    fun reportsErrorWithoutUserMessage() = runBlocking {
        val harness = harness(emptyList())
        val history = mutableListOf(ChatMessage.assistant("no user"))

        harness.loop.run(history)

        assertTrue(harness.events.any { it is AgentEvent.Error && it.fatal })
        assertTrue(harness.client.requests.isEmpty())
    }

    @Test
    fun interruptedStreamDoesNotCommitPartialToolCalls() = runBlocking {
        val harness = harness(emptyList(), failFirst = true)
        val history = mutableListOf(ChatMessage.user("hi"))

        harness.loop.run(history)

        assertTrue(harness.events.any { it is AgentEvent.Error && it.fatal })
        assertFalse("残缺 toolCalls 不应进入历史", history.any { !it.toolCalls.isNullOrEmpty() })
        assertFalse("残缺 toolCalls 不应被提交", harness.committed.any { !it.message.toolCalls.isNullOrEmpty() })
    }

    @Test
    fun usesResolvedSubagentModelConfigForRequests() = runBlocking {
        val runtime = SubagentRuntime(
            definition = SubagentDefinition("sub_review", "Reviewer", "Review code"),
            llmConfig = LlmConfig(
                baseUrl = "https://review.example/v1",
                apiKey = "sub-key",
                model = "review-model",
                reasoningEffort = null,
            ),
            modelLabel = "Review / review-model",
            mode = AgentMode.ACTION,
        )
        val harness = harness(
            responses = listOf(listOf(LlmEvent.Content("reviewed"), LlmEvent.Finished("stop"))),
            settingsOverride = AgentSettings(maxIterations = 4, subagentRuntime = runtime),
        )

        harness.loop.run(mutableListOf(ChatMessage.user("review this")))

        val config = harness.client.configs.single()
        assertEquals("review-model", config.model)
        assertEquals("https://review.example/v1", config.baseUrl)
        assertTrue(config.reasoningEffort == null)
    }

    private fun harness(
        responses: List<List<LlmEvent>>,
        mutating: Boolean = false,
        permissionMode: PermissionMode = PermissionMode.AUTO,
        approval: ApprovalHandler = ApprovalHandler { ApprovalDecision.ALLOW_ONCE },
        failFirst: Boolean = false,
        settingsOverride: AgentSettings? = null,
    ): Harness {
        val client = FakeClient(responses.toMutableList(), failFirst)
        val echo = EchoTool(mutating)
        val events = mutableListOf<AgentEvent>()
        val committed = mutableListOf<CommittedMessage>()
        val workspace = Workspace(
            id = "w",
            name = "w",
            kind = WorkspaceKind.LOCAL,
            path = tempDir.absolutePath,
        )
        val context = ToolContext(
            workspace = workspace,
            vfs = LocalFileSystem(tempDir),
            shell = null,
            jobs = null,
            web = WebTools(),
            settings = settingsOverride ?: AgentSettings(permissionMode = permissionMode, maxIterations = 4),
            session = AgentSessionContext("s"),
            mcp = null,
            approval = approval,
            events = { events += it },
        )
        val loop = AgentLoop(
            client = client,
            registry = ToolRegistry(listOf(echo)),
            toolContext = context,
            workspaceInfo = WorkspaceInfo(
                id = "w",
                name = "w",
                kind = "local",
                location = tempDir.absolutePath,
                shellBackend = null,
                shellAvailable = false,
            ),
            onMessage = { committed += it },
        )
        return Harness(client, echo, events, committed, loop)
    }

    private class Harness(
        val client: FakeClient,
        val echo: EchoTool,
        val events: MutableList<AgentEvent>,
        val committed: MutableList<CommittedMessage>,
        val loop: AgentLoop,
    )

    private class FakeClient(
        private val responses: MutableList<List<LlmEvent>>,
        private val failFirst: Boolean = false,
    ) : LlmClient {
        val requests = mutableListOf<List<ChatMessage>>()
        val configs = mutableListOf<LlmConfig>()

        override suspend fun streamChat(
            config: LlmConfig,
            messages: List<ChatMessage>,
            tools: List<ToolDefinition>,
            onEvent: suspend (LlmEvent) -> Unit,
        ) {
            requests += messages
            configs += config
            if (failFirst && requests.size == 1) {
                onEvent(LlmEvent.ToolDelta(0, "call_1", "echo", "{\"text\":\"pi"))
                throw IllegalStateException("connection reset")
            }
            val events = if (responses.isEmpty()) {
                listOf(LlmEvent.Finished("stop"))
            } else {
                responses.removeAt(0)
            }
            for (event in events) onEvent(event)
        }

        override suspend fun complete(
            config: LlmConfig,
            messages: List<ChatMessage>,
            maxTokens: Int,
            temperature: Double,
        ): String = "summary"
    }

    private class EchoTool(override val mutating: Boolean = false) : AgentTool {
        var executions = 0

        override val name = "echo"
        override val description = "Echo the provided text"
        override val parameters = Schemas.objectSchema(
            mapOf("text" to Schemas.string("Text to echo")),
            required = listOf("text"),
        )

        override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
            executions++
            val text = (arguments["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            return ToolResult("echo:$text")
        }
    }
}
