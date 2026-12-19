package com.muzhou.droidagent

import android.app.Application
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.PermissionMode
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.LlmClient
import com.muzhou.droidagent.agent.llm.LlmConfig
import com.muzhou.droidagent.agent.llm.LlmEvent
import com.muzhou.droidagent.agent.llm.ToolDefinition
import com.muzhou.droidagent.agent.mcp.McpManager
import com.muzhou.droidagent.agent.shell.ShellExecutor
import com.muzhou.droidagent.agent.shell.ShellJobManager
import com.muzhou.droidagent.agent.shell.ShellResult
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalHandler
import com.muzhou.droidagent.agent.web.WebTools
import com.muzhou.droidagent.data.AgentRunner
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AgentRunnerSessionTest {
    @Test
    fun sessionApprovalSurvivesNewTurnsButRespectsCurrentPolicyAndDeletion() = runBlocking {
        val fixture = Fixture(this)
        val approvals = mutableListOf<Boolean>()
        var decision = ApprovalDecision.ALLOW_ONCE
        val approval = ApprovalHandler {
            approvals += it.isSubagent
            decision
        }
        suspend fun write(session: String, path: String, settings: AppSettings = AppSettings()) {
            fixture.run(session, listOf(write(path), finish()), approval, settings)
        }

        write("chat", "once.txt")
        decision = ApprovalDecision.ALLOW_SESSION
        write("chat", "grant.txt")
        decision = ApprovalDecision.DENY
        write("chat", "later.txt")
        write("chat", "plan.txt", AppSettings(agentMode = AgentMode.PLAN))
        write("chat", "readonly.txt", AppSettings(permissionMode = PermissionMode.READ_ONLY))
        write("other", "other.txt")
        fixture.runner.forgetSession("chat")
        write("chat", "after_forget.txt")

        assertEquals(listOf(false, false, false, false), approvals)
        assertEquals(setOf("once.txt", "grant.txt", "later.txt"), fixture.workspaceFiles())
    }

    @Test
    fun subagentApprovalDoesNotReuseOrChangeMainSessionApproval() = runBlocking {
        val fixture = Fixture(this)
        val approvals = mutableListOf<Boolean>()
        val approval = ApprovalHandler {
            approvals += it.isSubagent
            if (it.isSubagent && approvals.count { isSubagent -> isSubagent } > 1) {
                ApprovalDecision.DENY
            } else {
                ApprovalDecision.ALLOW_SESSION
            }
        }
        fixture.run("chat", listOf(write("main.txt"), finish()), approval)
        fixture.run("chat", listOf(delegate(), write("first.txt"), finish(), finish()), approval)
        fixture.run("chat", listOf(delegate(), write("second.txt"), finish(), write("later.txt"), finish()), approval)

        assertEquals(listOf(false, true, true), approvals)
        assertEquals(setOf("main.txt", "first.txt", "later.txt"), fixture.workspaceFiles())
    }

    @Test
    fun nestedSubagentsCanWaitForAnHourAndReturnTheirResults() = runTest {
        val fixture = Fixture(this)
        val results = fixture.run(
            session = "chat",
            responses = listOf(delegate(), delegate(), write("long.txt"), finish(), finish(), finish()),
            approval = ApprovalHandler {
                assertTrue(it.isSubagent)
                delay(60 * 60_000L)
                ApprovalDecision.ALLOW_ONCE
            },
        )
        assertEquals(setOf("long.txt"), fixture.workspaceFiles())
        val delegates = results.filter { it.name == "task" }
        assertEquals(2, delegates.size)
        assertTrue(delegates.all { it.isError != true && it.plainText().contains("done") })
    }

    @Test
    fun nestedSubagentsSeeAndCanStopJobsOwnedByTheirMainSessionOnly() = runBlocking {
        val fixture = Fixture(this)
        val shell = object : ShellExecutor {
            override val available = true
            override val backendName = "Fixture Shell"

            override suspend fun run(command: String, timeoutMs: Long): ShellResult = awaitCancellation()
        }
        val ownJob = fixture.jobs.start("chat", "fixture job", shell)
        val otherJob = fixture.jobs.start("other", "other job", shell)
        try {
            val results = fixture.run(
                session = "chat",
                responses = listOf(
                    delegate(),
                    delegate(),
                    call("job_list"),
                    call("job_output", """{"job_id":"${ownJob.id}"}"""),
                    call("job_kill", """{"job_id":"${ownJob.id}"}"""),
                    call("job_kill", """{"job_id":"${otherJob.id}"}"""),
                    finish(),
                    finish(),
                    finish(),
                ),
                approval = ApprovalHandler { ApprovalDecision.ALLOW_ONCE },
            )
            val listing = results.single { it.name == "job_list" }
            assertTrue(listing.plainText().contains(ownJob.id))
            assertFalse(listing.plainText().contains(otherJob.id))
            assertTrue(results.single { it.name == "job_output" }.plainText().startsWith("[${ownJob.id}"))
            assertEquals(
                listOf("Killed ${ownJob.id}.", "Background job not found: ${otherJob.id}"),
                results.filter { it.name == "job_kill" }.map { it.plainText() },
            )
            assertTrue(fixture.jobs.list("chat").single().killed)
            assertTrue(fixture.jobs.list("other").single().running)
        } finally {
            fixture.jobs.killOwner("chat")
            fixture.jobs.killOwner("other")
        }
    }

    private class Fixture(scope: CoroutineScope) {
        val context: Application = RuntimeEnvironment.getApplication()
        val workspace = WorkspaceFactory.defaultWorkspace(context)
        val jobs = ShellJobManager(context.cacheDir, scope)
        private val client = ScriptedClient()
        val runner = AgentRunner(context, McpManager(), WebTools(), client, jobs)

        suspend fun run(
            session: String,
            responses: List<List<LlmEvent>>,
            approval: ApprovalHandler,
            settings: AppSettings = AppSettings(),
        ): List<ChatMessage> {
            client.responses.addAll(responses)
            client.toolResults.clear()
            runner.run(
                sessionId = session,
                workspace = workspace,
                settings = settings,
                history = mutableListOf(ChatMessage.user("test")),
                approval = approval,
                onEvent = {},
                onMessage = {},
            )
            assertTrue("All scripted responses should be consumed", client.responses.isEmpty())
            return client.toolResults.distinctBy { it.toolCallId }
        }

        fun workspaceFiles(): Set<String> = File(checkNotNull(workspace.path)).list().orEmpty().toSet()
    }

    private class ScriptedClient : LlmClient {
        val responses = ArrayDeque<List<LlmEvent>>()
        val toolResults = mutableListOf<ChatMessage>()

        override suspend fun streamChat(
            config: LlmConfig,
            messages: List<ChatMessage>,
            tools: List<ToolDefinition>,
            onEvent: suspend (LlmEvent) -> Unit,
        ) {
            toolResults += messages.filter { it.role == "tool" }
            responses.removeFirst().forEach { onEvent(it) }
        }

        override suspend fun complete(
            config: LlmConfig,
            messages: List<ChatMessage>,
            maxTokens: Int,
            temperature: Double,
        ): String = "summary"
    }

    private var callNumber = 0

    private fun call(name: String, args: String = "{}") =
        listOf(LlmEvent.ToolDelta(0, "call_${++callNumber}", name, args), LlmEvent.Finished("tool_calls"))

    private fun delegate() = call("task", """{"description":"fixture","prompt":"test"}""")

    private fun write(path: String) = call("write_file", """{"path":"$path","content":"fixture"}""")

    private fun finish() = listOf(LlmEvent.Content("done"), LlmEvent.Finished("stop"))
}
