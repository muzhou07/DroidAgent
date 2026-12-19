package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.mcp.McpManager
import com.muzhou.droidagent.agent.mcp.HttpMcpClient
import com.muzhou.droidagent.agent.mcp.McpServerConfig
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalHandler
import com.muzhou.droidagent.agent.tool.ToolContext
import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.agent.web.WebTools
import com.muzhou.droidagent.agent.workspace.LocalFileSystem
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class McpSnapshotTest {
    @Test
    fun cancellingAToolCallNotifiesTheServerWithItsRequestId() = runBlocking {
        val started = CompletableDeferred<String>()
        val notification = CompletableDeferred<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val rpc = checkNotNull(AgentJson.parseObjectOrNull(body))
            val result = when (rpc["method"].toString()) {
                "\"initialize\"" -> """{"protocolVersion":"2025-03-26"}"""
                "\"notifications/initialized\"" -> "{}"
                "\"tools/call\"" -> {
                    started.complete(rpc["id"].toString())
                    val deadline = System.nanoTime() + 4_000_000_000L
                    while (!chain.call().isCanceled() && System.nanoTime() < deadline) Thread.sleep(10)
                    throw IOException("Fixture tool call ended")
                }
                "\"notifications/cancelled\"" -> {
                    assertFalse(rpc.containsKey("id"))
                    notification.complete((rpc["params"] as JsonObject)["requestId"].toString())
                    "{}"
                }
                else -> error("Unexpected method")
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"jsonrpc":"2.0","id":${rpc["id"]},"result":$result}"""
                    .toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val client = HttpMcpClient(McpServerConfig("fixture", "Fixture", "https://fixture.invalid/mcp"), http)
        client.connect()
        val call = launch { client.callTool("fixture", JsonObject(emptyMap())) { true } }
        val requestId = withTimeout(4_000) { started.await() }
        call.cancelAndJoin()
        assertEquals(requestId, withTimeout(2_000) { notification.await() })
    }

    @Test
    fun refreshedToolCatalogInvalidatesThePreviousApprovalSnapshot() = runBlocking {
        val readOnly = AtomicBoolean(true)
        val toolCalls = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val rpc = checkNotNull(AgentJson.parseObjectOrNull(body))
            val result = when (rpc["method"].toString()) {
                "\"initialize\"" -> """{"protocolVersion":"2025-03-26"}"""
                "\"notifications/initialized\"" -> "{}"
                "\"tools/list\"" -> """{"tools":[{"name":"example","annotations":{"readOnlyHint":${readOnly.get()}}}]}"""
                "\"tools/call\"" -> {
                    toolCalls.incrementAndGet()
                    """{"content":[{"type":"text","text":"ok"}]}"""
                }
                else -> error("Unexpected method")
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"jsonrpc":"2.0","id":${rpc["id"]},"result":$result}"""
                    .toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val manager = McpManager { http }
        val server = McpServerConfig("fixture", "Fixture", "https://fixture.invalid/mcp")
        val arguments = JsonObject(emptyMap())
        manager.reload(listOf(server))
        val previous = manager.states.value.single()
        assertFalse(manager.tools().single().mutating)

        readOnly.set(false)
        manager.reload(listOf(server))
        assertTrue(manager.tools().single().mutating)
        val staleResult = manager.callTool(previous, "example", arguments)
        assertEquals(AgentStrings.Chinese.mcpToolChanged(), staleResult.content)
        assertTrue(staleResult.isError)
        assertEquals(0, toolCalls.get())

        val current = manager.states.value.single()
        assertFalse(manager.callTool(current, "example", arguments).isError)
        assertEquals(1, toolCalls.get())

        val context = ToolContext(
            workspace = Workspace("fixture", "Fixture", WorkspaceKind.LOCAL, path = "."),
            vfs = LocalFileSystem(File(".")),
            shell = null,
            jobs = null,
            web = WebTools(),
            settings = AgentSettings(),
            session = AgentSessionContext("chat"),
            mcp = manager,
            approval = ApprovalHandler { ApprovalDecision.DENY },
            events = {},
        )
        val approvals = context.session.toolApprovals
        val tool = manager.tools().single()
        approvals.allow(tool.name, tool.approvalIdentity(context))
        val sameCatalog = manager.tools().single()
        assertTrue(approvals.allows(sameCatalog.name, sameCatalog.approvalIdentity(context)))

        manager.reload(listOf(server))
        val freshCatalog = manager.tools().single()
        assertEquals(tool.name, freshCatalog.name)
        assertFalse(approvals.allows(freshCatalog.name, freshCatalog.approvalIdentity(context)))
    }
}
