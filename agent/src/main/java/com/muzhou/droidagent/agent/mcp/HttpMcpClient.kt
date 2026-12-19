package com.muzhou.droidagent.agent.mcp

import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.agent.util.runCancellable
import com.muzhou.droidagent.agent.util.truncateTail
import com.muzhou.droidagent.agent.util.useCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * MCP Streamable HTTP 客户端（MCP 2025-03-26）。
 * 同时兼容直接返回 application/json 的服务器。
 */
class HttpMcpClient(
    private val config: McpServerConfig,
    private val http: OkHttpClient = defaultHttp(),
) {
    private val mutex = Mutex()
    private val nextId = AtomicLong(1)
    private var sessionId: String? = null
    private var protocolVersion: String? = null
    private var connected = false

    fun matches(other: McpServerConfig): Boolean =
        other.url == config.url && other.headers == config.headers

    suspend fun connect() = mutex.withLock {
        if (connected) return@withLock
        if (!config.url.startsWith("http://") && !config.url.startsWith("https://")) {
            throw McpException("MCP URL must be an http(s) URL")
        }
        val params = buildJsonObject {
            put("protocolVersion", LATEST_PROTOCOL)
            put("capabilities", buildJsonObject { })
            put("clientInfo", buildJsonObject {
                put("name", "DroidAgent")
                put("version", "1.0.0")
            })
        }
        val result = rpc("initialize", params, isNotification = false, force = true)
        protocolVersion = (result?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull ?: LATEST_PROTOCOL
        notify("notifications/initialized", null, force = true)
        connected = true
    }

    suspend fun listTools(): List<McpToolInfo> {
        connect()
        return mutex.withLock {
            val tools = ArrayList<McpToolInfo>()
            var cursor: String? = null
            var guard = 0
            do {
                val params = if (cursor == null) null else buildJsonObject { put("cursor", cursor) }
                val result = rpcLocked("tools/list", params)
                val array = result?.get("tools") as? JsonArray ?: break
                array.forEach { element ->
                    runCatching {
                        AgentJson.json.decodeFromString(McpToolInfo.serializer(), element.toString())
                    }.getOrNull()?.let(tools::add)
                }
                cursor = (result["nextCursor"] as? JsonPrimitive)?.contentOrNull
                guard++
            } while (cursor != null && guard < 20)
            tools
        }
    }

    internal suspend fun callTool(
        name: String,
        arguments: JsonObject,
        isCurrent: suspend () -> Boolean,
    ): McpToolResult? {
        val result = mutex.withLock {
            if (!connected || !isCurrent()) return null
            rpcLocked(
                "tools/call",
                buildJsonObject {
                    put("name", name)
                    put("arguments", arguments)
                },
            )
        } ?: throw McpException("MCP tool call returned no result")
        return runCatching {
            AgentJson.json.decodeFromString(McpToolResult.serializer(), result.toString())
        }.getOrElse {
            val text = result["content"]?.toString() ?: result.toString()
            McpToolResult(content = listOf(McpContent(type = "text", text = text)))
        }
    }

    suspend fun close() = mutex.withLock {
        if (sessionId != null) {
            try {
                withContext(Dispatchers.IO) {
                    val request = Request.Builder()
                        .url(config.url)
                        .delete()
                        .header("Mcp-Session-Id", sessionId!!)
                        .apply { config.headers.forEach { (k, v) -> header(k, v) } }
                        .build()
                    http.newCall(request).useCancellable { }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 关闭失败不影响本地状态清理。
            }
        }
        connected = false
        sessionId = null
        protocolVersion = null
    }

    private suspend fun rpc(
        method: String,
        params: JsonObject?,
        isNotification: Boolean,
        force: Boolean = false,
    ): JsonObject? {
        if (!force) {
            connect()
            return mutex.withLock { rpcLocked(method, params, isNotification) }
        }
        return rpcLocked(method, params, isNotification)    }

    private suspend fun notify(
        method: String,
        params: JsonObject?,
        force: Boolean = false,
    ) {
        rpc(method, params, isNotification = true, force = force)
    }

    private suspend fun rpcLocked(
        method: String,
        params: JsonObject?,
        isNotification: Boolean = false,
    ): JsonObject? = withContext(Dispatchers.IO) {
        val id = if (isNotification) null else nextId.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        val requestBuilder = Request.Builder()
            .url(config.url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
        config.headers.forEach { (key, value) -> if (key.isNotBlank()) requestBuilder.header(key, value) }
        sessionId?.let { requestBuilder.header("Mcp-Session-Id", it) }
        protocolVersion?.let { requestBuilder.header("MCP-Protocol-Version", it) }
        val call = http.newCall(requestBuilder.build())
        try {
            call.runCancellable { activeCall ->
                val response: Response = try {
                    activeCall.execute()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    throw McpException("Unable to connect to MCP server: ${e.message}")
                }
                response.use { resp ->
                    resp.header("Mcp-Session-Id")?.let { sessionId = it }
                    if (!resp.isSuccessful) {
                        if (resp.code == 400 || resp.code == 404) {
                            // 会话失效/路由不存在：下一次调用应重新 initialize。
                            connected = false
                            sessionId = null
                            protocolVersion = null
                        }
                        val body = runCatching {
                            resp.peekBody(MAX_RESPONSE_BYTES).string()
                        }.getOrNull().orEmpty()
                        throw McpException("MCP request failed HTTP ${resp.code}: ${truncateTail(body, 400)}")
                    }
                    if (isNotification || resp.code == 202 || resp.code == 204) return@runCancellable null
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    val body = resp.body ?: throw McpException("MCP response is empty")
                    val length = body.contentLength()
                    if (length > MAX_RESPONSE_BYTES) {
                        throw McpException("MCP response is too large (${length} bytes)")
                    }
                    if (contentType.contains("text/event-stream")) {
                        val result = readSseForId(body.source(), id)
                        result ?: throw McpException("No matching id found in MCP SSE response")
                    } else {
                        parseRpcResult(resp.peekBody(MAX_RESPONSE_BYTES).string())
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (method == "tools/call" && id != null && call.isExecuted()) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(1_500) {
                        try {
                            rpcLocked("notifications/cancelled", buildJsonObject { put("requestId", id) }, isNotification = true)
                        } catch (cancelledNotification: CancellationException) {
                            throw cancelledNotification
                        } catch (_: Exception) {
                            // The original HTTP call is already locally cancelled.
                        }
                    }
                }
            }
            throw cancelled
        }
    }

    private fun readSseForId(
        source: okio.BufferedSource,
        expectedId: Long?,
    ): JsonObject? {
        var data = StringBuilder()

        fun dispatch(): JsonObject? {
            val raw = data.toString().trim()
            data = StringBuilder()
            if (raw.isEmpty() || expectedId == null) return null
            val obj = AgentJson.parseObjectOrNull(raw) ?: return null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
            return if (id == expectedId) unwrapRpc(obj) else null
        }

        var total = 0
        while (true) {
            val line = source.readUtf8Line() ?: break
            total += line.length + 1
            if (total > MAX_RESPONSE_BYTES) {
                throw McpException("MCP SSE response is too large")
            }
            if (line.isEmpty()) {
                dispatch()?.let { return it }
                continue
            }
            if (line.startsWith("data:")) {
                data.append(line.removePrefix("data:").trimStart()).append('\n')
            }
        }
        // 某些服务器最后一条事件没有末尾空行。
        return dispatch()
    }

    private fun parseRpcResult(text: String): JsonObject {
        val obj = AgentJson.parseObjectOrNull(text)
            ?: throw McpException("MCP returned an unparseable response: ${truncateTail(text, 300)}")
        return unwrapRpc(obj) ?: JsonObject(emptyMap())
    }

    private fun unwrapRpc(obj: JsonObject): JsonObject? {
        (obj["error"] as? JsonObject)?.let { error ->
            val message = (error["message"] as? JsonPrimitive)?.contentOrNull
                ?: error.toString()
            throw McpException("MCP error: $message")
        }
        return when (val result = obj["result"]) {
            null -> null
            is JsonObject -> result
            else -> buildJsonObject { put("value", result) }
        }
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024
        const val LATEST_PROTOCOL = "2025-03-26"
        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()
    }
}
