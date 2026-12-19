package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.FunctionCall
import com.muzhou.droidagent.agent.llm.FunctionDefinition
import com.muzhou.droidagent.agent.llm.LlmApi
import com.muzhou.droidagent.agent.llm.LlmConfig
import com.muzhou.droidagent.agent.llm.LlmEvent
import com.muzhou.droidagent.agent.llm.ModelCatalog
import com.muzhou.droidagent.agent.llm.ProviderLlmClient
import com.muzhou.droidagent.agent.llm.ToolCall
import com.muzhou.droidagent.agent.llm.ToolDefinition
import com.muzhou.droidagent.agent.llm.obj
import com.muzhou.droidagent.agent.llm.objects
import com.muzhou.droidagent.agent.llm.str
import com.muzhou.droidagent.agent.tool.Schemas
import com.muzhou.droidagent.agent.util.AgentJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

class ProviderLlmClientTest {
    private val history = listOf(ChatMessage.system("Fixture instructions"), ChatMessage.user("Find fixtures"))
    private val tools = listOf(ToolDefinition(function = FunctionDefinition(
        "find", "Find a fixture", Schemas.objectSchema(mapOf("name" to Schemas.string("name"))),
    )))

    @Test
    fun responsesKeepsFunctionCallIdsAndOpaqueReasoning() = runBlocking {
        val gateway = Gateway(
            stream(
                """{"type":"response.output_text.delta","delta":"Looking"}""",
                """{"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"opaque"},{"type":"function_call","call_id":"call_1","name":"find","arguments":"{\"name\":\"fixture\"}"}],"usage":{"input_tokens":12,"output_tokens":5}}}""",
            ),
            json("""{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Found"}]}]}"""),
            json("""{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Title"}]}]}"""),
        )
        val config = config(LlmApi.OPENAI_RESPONSES, "gpt-5")
        val events = gateway.run(config, history, tools)
        assertEquals("Looking", events.filterIsInstance<LlmEvent.Content>().single().text)
        assertEquals(12, events.filterIsInstance<LlmEvent.Used>().single().usage.promptTokens)
        val call = events.filterIsInstance<LlmEvent.ToolDelta>().single()
        assertEquals("call_1", call.id)
        val reply = gateway.run(config, followUp(events), tools)
        assertEquals("Found", reply.filterIsInstance<LlmEvent.Content>().single().text)
        val (request, body) = gateway.requests[1]
        assertEquals("/proxy/v1/responses", request.url.encodedPath)
        assertEquals("Bearer fixture-key", request.header("Authorization"))
        val input = body.objects("input")
        assertEquals("opaque", input.single { it.str("type") == "reasoning" }.str("encrypted_content"))
        assertEquals("call_1", input.single { it.str("type") == "function_call_output" }.str("call_id"))
        assertEquals("false", body.str("store"))
        assertEquals("Title", gateway.client.complete(config, history, maxTokens = 32))
        assertEquals("false", gateway.requests.last().second.str("stream"))
    }

    @Test
    fun anthropicReplaysSignedThinkingAndGroupsToolResults() = runBlocking {
        val gateway = Gateway(
            stream(
                """{"type":"message_start","message":{"usage":{"input_tokens":11,"cache_read_input_tokens":4}}}""",
                """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Consider"}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"opaque-signature"}}""",
                """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"find","input":{}}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"name\":\"a"}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"}"}}""",
                """{"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"toolu_2","name":"find","input":{"name":"b"}}}""",
                """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":9}}""",
                """{"type":"message_stop"}""",
            ),
            json("""{"type":"message","content":[{"type":"text","text":"Done"}],"stop_reason":"end_turn"}"""),
        )
        val config = config(LlmApi.ANTHROPIC_MESSAGES, "claude-sonnet-4-6")
        val events = gateway.run(config, history, tools)
        assertEquals("Consider", events.filterIsInstance<LlmEvent.Reasoning>().single().text)
        assertEquals(15, events.filterIsInstance<LlmEvent.Used>().single().usage.promptTokens)
        assertEquals("""{"name":"a"}""", events.filterIsInstance<LlmEvent.ToolDelta>().first().arguments)
        val answer = gateway.run(config, followUp(events), tools).filterIsInstance<LlmEvent.Content>().single()
        assertEquals("Done", answer.text)
        val (request, body) = gateway.requests.last()
        assertEquals("/proxy/v1/messages", request.url.encodedPath)
        assertEquals("fixture-key", request.header("x-api-key"))
        assertEquals("2023-06-01", request.header("anthropic-version"))
        assertNull(request.header("Authorization"))
        assertEquals("Fixture instructions", body.str("system"))
        val turns = body.objects("messages")
        assertEquals(listOf("user", "assistant", "user"), turns.map { it.str("role") })
        assertEquals("opaque-signature", turns[1].objects("content").first().str("signature"))
        assertEquals(listOf("toolu_1", "toolu_2"), turns[2].objects("content").map { it.str("tool_use_id") })
    }

    @Test
    fun geminiReplaysSignedPartsAndKeepsResponseIds() = runBlocking {
        val gateway = Gateway(
            stream(
                """{"candidates":[{"content":{"parts":[{"functionCall":{"id":"native-id","name":"find","args":{"name":"a"}},"thoughtSignature":"opaque-gemini"}]}}]}""",
                """{"candidates":[{"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":20,"candidatesTokenCount":6,"thoughtsTokenCount":4}}""",
            ),
            stream(
                """{"candidates":[{"content":{"parts":[{"text":"Ready"}]},"finishReason":"STOP"}]}""",
            ),
        )
        val config = config(LlmApi.GEMINI, "gemini-3-flash", "https://fixture.invalid/proxy/v1beta")
        val events = gateway.run(config, history, tools)
        assertEquals(10, events.filterIsInstance<LlmEvent.Used>().single().usage.completionTokens)
        assertEquals("Ready", gateway.run(config, followUp(events), tools).filterIsInstance<LlmEvent.Content>().single().text)
        val (request, body) = gateway.requests.last()
        assertEquals("/proxy/v1beta/models/gemini-3-flash:streamGenerateContent", request.url.encodedPath)
        assertEquals("sse", request.url.queryParameter("alt"))
        assertEquals("fixture-key", request.header("x-goog-api-key"))
        assertNull(request.url.queryParameter("key"))
        val turns = body.objects("contents")
        assertEquals("opaque-gemini", turns[1].objects("parts").single().str("thoughtSignature"))
        assertEquals("native-id", turns[2].objects("parts").single().obj("functionResponse")?.str("id"))
        assertTrue(body.objects("tools").single().objects("functionDeclarations").single().containsKey("parametersJsonSchema"))
    }

    @Test
    fun chatCompletionsRemainsDefaultAndDoesNotSendNativeMetadata() = runBlocking {
        val gateway = Gateway(json("""{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""))
        val config = LlmConfig("https://fixture.invalid/v1", "fixture-key", "fixture")
        val message = ChatMessage.assistant("old answer", nativeContinuation = com.muzhou.droidagent.agent.llm.NativeContinuation(
            LlmApi.GEMINI, "https://other.invalid/v1beta", "another-provider", "other-model",
            listOf(checkNotNull(AgentJson.parseObjectOrNull("""{"thoughtSignature":"opaque"}"""))),
        ))
        val events = gateway.run(config, history + message, emptyList())
        assertEquals("ok", events.filterIsInstance<LlmEvent.Content>().single().text)
        assertEquals("/v1/chat/completions", gateway.requests.single().first.url.encodedPath)
        assertFalse(gateway.requests.single().second.toString().contains("opaque"))
    }

    @Test
    fun geminiCatalogPagesThroughGenerativeModelsWithHeaderAuthentication() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models") { request ->
            val body = when {
                request.requestHeaders.getFirst("x-goog-api-key") != "fixture-key" -> null
                request.requestURI.rawQuery == "pageToken=next" ->
                    """{"models":[{"name":"models/gemini-b","supportedGenerationMethods":["generateContent"]}]}"""
                request.requestURI.rawQuery == null ->
                    """{"models":[{"name":"models/gemini-a","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"next"}"""
                else -> null
            }
            val bytes = body.orEmpty().toByteArray()
            request.sendResponseHeaders(if (body == null) 400 else 200, bytes.size.toLong())
            request.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val models = ModelCatalog.fetchModels(
                "http://127.0.0.1:${server.address.port}/v1beta", "fixture-key", api = LlmApi.GEMINI,
            )
            assertEquals(listOf("gemini-a", "gemini-b"), models)
        } finally {
            server.stop(0)
        }
    }

    private fun followUp(events: List<LlmEvent>): List<ChatMessage> {
        val calls = events.filterIsInstance<LlmEvent.ToolDelta>().map {
            ToolCall(checkNotNull(it.id), function = FunctionCall(checkNotNull(it.name), checkNotNull(it.arguments)))
        }
        val native = events.filterIsInstance<LlmEvent.Continuation>().single().value
        val assistant = ChatMessage.assistant("", toolCalls = calls, nativeContinuation = native)
        // A restored SQLite message uses the same JSON round trip.
        val restored = AgentJson.json.decodeFromString(
            ChatMessage.serializer(), AgentJson.json.encodeToString(ChatMessage.serializer(), assistant),
        )
        return history + restored + calls.map { ChatMessage.tool(it.id, it.function.name, "fixture result") }
    }

    private fun config(api: LlmApi, model: String, base: String = "https://fixture.invalid/proxy/v1") =
        LlmConfig(base, "fixture-key", model, api = api, providerId = "fixture-provider")

    private data class Wire(val body: String, val type: String)
    private fun json(body: String) = Wire(body, "application/json")
    private fun stream(vararg frames: String) = Wire(frames.joinToString("\n\n", postfix = "\n\n") { "data: $it" }, "text/event-stream")

    private class Gateway(vararg responses: Wire) {
        private val fixtures = ArrayDeque(responses.toList())
        val requests = mutableListOf<Pair<Request, JsonObject>>()
        private val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val bytes = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            requests += request to checkNotNull(AgentJson.parseObjectOrNull(bytes))
            val next = fixtures.removeFirst()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", next.type).body(next.body.toResponseBody(next.type.toMediaType())).build()
        }.build()
        val client = ProviderLlmClient(http)
        suspend fun run(config: LlmConfig, messages: List<ChatMessage>, tools: List<ToolDefinition>): List<LlmEvent> {
            val events = mutableListOf<LlmEvent>()
            client.streamChat(config, messages, tools) { events.add(it) }
            return events
        }
    }
}
