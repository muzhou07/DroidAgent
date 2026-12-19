package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalHandler
import com.muzhou.droidagent.agent.tool.SubAgentRequest
import com.muzhou.droidagent.agent.tool.SubAgentResult
import com.muzhou.droidagent.agent.tool.SubagentTarget
import com.muzhou.droidagent.agent.tool.TaskTool
import com.muzhou.droidagent.agent.tool.ToolContext
import com.muzhou.droidagent.agent.web.WebTools
import com.muzhou.droidagent.agent.workspace.LocalFileSystem
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SubagentRoutingTest {
    @Test
    fun taskToolExposesAndRoutesToNamedSubagent() = runBlocking {
        val tempDir = Files.createTempDirectory("subagent-routing-test").toFile()
        try {
            var captured: SubAgentRequest? = null
            val context = toolContext(tempDir) { request ->
                captured = request
                SubAgentResult(
                    content = "found two issues",
                    runInfo = SubagentRunInfo("代码审查", "Review / review-model", ReasoningEffort.HIGH, AgentMode.PLAN, 123),
                )
            }
            val tool = TaskTool(
                listOf(SubagentTarget("代码审查", "检查正确性和回归风险")),
                allowModeSelection = true,
            )

            assertTrue(tool.description.contains("代码审查"))
            assertTrue(tool.description.contains("检查正确性和回归风险"))
            assertTrue(tool.parameters.toString().contains("代码审查"))

            assertTrue(tool.parameters.toString().contains("reasoning_effort"))
            val result = tool.execute(
                buildJsonObject {
                    put("description", JsonPrimitive("检查网络模块"))
                    put("prompt", JsonPrimitive("只看本次改动"))
                    put("subagent", JsonPrimitive("代码审查"))
                    put("reasoning_effort", JsonPrimitive("low"))
                    put("mode", JsonPrimitive("plan"))
                },
                context,
            )

            assertFalse(result.isError)
            assertTrue(result.content.contains("Review / review-model"))
            assertTrue(result.content.contains("found two issues"))
            assertEquals("代码审查", captured?.target)
            assertEquals(ReasoningEffort.LOW, captured?.reasoningEffort)
            assertEquals(AgentMode.PLAN, captured?.mode)
            assertEquals("只看本次改动", captured?.prompt)
            assertEquals("1", captured?.depth?.toString())
            assertEquals(
                SubagentRunInfo("代码审查", "Review / review-model", ReasoningEffort.HIGH, AgentMode.PLAN, 123),
                result.subagentRun,
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun invalidEffortDoesNotStartSubagent() = runBlocking {
        val tempDir = Files.createTempDirectory("subagent-routing-test").toFile()
        try {
            val ctx = toolContext(tempDir) { throw AssertionError("Unexpected subagent call") }
            val result = TaskTool(listOf(SubagentTarget("Review", "Check code"))).execute(
                buildJsonObject {
                    put("description", JsonPrimitive("Check"))
                    put("prompt", JsonPrimitive("Check code"))
                    put("subagent", JsonPrimitive("Review"))
                    put("reasoning_effort", JsonPrimitive("unknown"))
                },
                ctx,
            )
            assertTrue(result.isError)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun unknownSubagentIsRejectedWithoutRunning() = runBlocking {
        val tempDir = Files.createTempDirectory("subagent-routing-test").toFile()
        try {
            var captured: SubAgentRequest? = null
            val context = toolContext(tempDir) { request ->
                captured = request
                error("Unexpected subagent call")
            }
            val tool = TaskTool(listOf(SubagentTarget("代码审查", "检查代码")))

            val result = tool.execute(
                buildJsonObject {
                    put("description", JsonPrimitive("检查"))
                    put("prompt", JsonPrimitive("检查本次改动"))
                    put("subagent", JsonPrimitive("不存在的代理"))
                },
                context,
            )

            assertTrue(result.isError)
            assertTrue(result.content.contains("Unknown subagent"))
            assertNull(captured)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun generalSelectionIsRestrictedToTheAdvertisedModels() = runBlocking {
        val tempDir = Files.createTempDirectory("general-model-test").toFile()
        try {
            var captured: SubAgentRequest? = null
            val context = toolContext(tempDir) {
                captured = it
                SubAgentResult("ok", SubagentRunInfo("General", "model", ReasoningEffort.LOW, AgentMode.ACTION))
            }
            val tool = TaskTool(listOf(SubagentTarget("Reviewer", "Reviews code")), listOf("Choice"))
            fun args(model: String) = buildJsonObject {
                put("description", JsonPrimitive("Summarize"))
                put("prompt", JsonPrimitive("Summarize text"))
                put("general_model", JsonPrimitive(model))
                put("reasoning_effort", JsonPrimitive("low"))
            }
            assertTrue(tool.execute(args("Unknown"), context).isError)
            assertNull(captured)
            assertFalse(tool.execute(args("Choice"), context).isError)
            assertNull(captured?.target)
            assertEquals("Choice", captured?.generalModel)
            assertEquals(ReasoningEffort.LOW, captured?.reasoningEffort)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun taskWithoutCustomProfilesKeepsOriginalSchema() = runBlocking {
        val tempDir = Files.createTempDirectory("subagent-routing-test").toFile()
        try {
            var captured: SubAgentRequest? = null
            val context = toolContext(tempDir) { request ->
                captured = request
                SubAgentResult("done", SubagentRunInfo("General", "Main / main-model", ReasoningEffort.LOW, AgentMode.ACTION))
            }
            val tool = TaskTool()

            assertFalse(tool.parameters.toString().contains("\"subagent\":"))
            val result = tool.execute(
                buildJsonObject {
                    put("description", JsonPrimitive("分析"))
                    put("prompt", JsonPrimitive("分析项目结构"))
                },
                context,
            )

            assertFalse(result.isError)
            assertEquals("General", result.subagentRun?.agentName)
            assertNotNull(captured)
            assertNull(captured?.target)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun toolContext(
        root: File,
        runner: suspend (SubAgentRequest) -> SubAgentResult,
    ): ToolContext = ToolContext(
        workspace = Workspace("w", "w", WorkspaceKind.LOCAL, root.absolutePath),
        vfs = LocalFileSystem(root),
        shell = null,
        jobs = null,
        web = WebTools(),
        settings = AgentSettings(),
        session = AgentSessionContext("s"),
        mcp = null,
        approval = ApprovalHandler { ApprovalDecision.ALLOW_ONCE },
        events = {},
        subAgentRunner = runner,
    )
}
