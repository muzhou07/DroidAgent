package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.shell.ShellExecutor
import com.muzhou.droidagent.agent.shell.ShellJobManager
import com.muzhou.droidagent.agent.shell.ShellResult
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalHandler
import com.muzhou.droidagent.agent.tool.ShellTool
import com.muzhou.droidagent.agent.tool.ToolContext
import com.muzhou.droidagent.agent.web.WebTools
import com.muzhou.droidagent.agent.workspace.LocalFileSystem
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShellJobOwnershipTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun backgroundShellRegistersUnderMainSessionAndCanBeCleanedUpByOwner() = runBlocking {
        val jobs = ShellJobManager(temp.root, this)
        val shell = object : ShellExecutor {
            override val available = true
            override val backendName = "Fixture Shell"
            override suspend fun run(command: String, timeoutMs: Long): ShellResult = awaitCancellation()
        }
        val ctx = ToolContext(
            workspace = Workspace("fixture", "Fixture", WorkspaceKind.LOCAL, path = temp.root.absolutePath),
            vfs = LocalFileSystem(temp.root),
            shell = shell,
            jobs = jobs,
            web = WebTools(),
            settings = AgentSettings(),
            session = AgentSessionContext("subagent", depth = 2, backgroundJobOwnerId = "chat"),
            mcp = null,
            approval = ApprovalHandler { ApprovalDecision.DENY },
            events = {},
        )
        try {
            val result = ShellTool().execute(buildJsonObject {
                put("command", "fixture")
                put("run_in_background", true)
            }, ctx)
            assertFalse(result.isError)
            assertEquals("chat", jobs.list("chat").single().ownerId)
            assertTrue(jobs.list("subagent").isEmpty())
            jobs.killOwner("chat")
            assertTrue(jobs.list("chat").single().killed)
        } finally {
            coroutineContext.cancelChildren()
        }
    }

    @Test
    fun stoppingARunCancelsOnlyTheBackgroundJobsItStarted() = runBlocking {
        val jobs = ShellJobManager(temp.root, this)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val shell = object : ShellExecutor {
            override val available = true
            override val backendName = "Fixture Shell"

            override suspend fun run(command: String, timeoutMs: Long): ShellResult {
                if (!command.contains("current")) awaitCancellation()
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        try {
            val current = jobs.start("chat", "current", shell, runId = "turn-current")
            val earlier = jobs.start("chat", "earlier", shell, runId = "turn-earlier")
            val other = jobs.start("other", "other", shell, runId = "turn-other")
            started.await()
            jobs.stopRun("turn-current")
            assertTrue(cancelled.isCompleted)
            assertTrue(jobs.list("chat").single { it.id == current.id }.killed)
            assertTrue(jobs.list("chat").single { it.id == earlier.id }.running)
            assertTrue(jobs.list("other").single { it.id == other.id }.running)
        } finally {
            coroutineContext.cancelChildren()
        }
    }
}
