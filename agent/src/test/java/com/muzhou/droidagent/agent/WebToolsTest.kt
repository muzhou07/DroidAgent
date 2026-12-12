package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.tool.ToolException
import com.muzhou.droidagent.agent.web.WebTools
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class WebToolsTest {
    @Test
    fun webFetchRejectsNonHttpSchemes() = runBlocking {
        val tools = WebTools()
        listOf("file:///data/data/", "ftp://example.com/", "javascript:alert(1)").forEach { url ->
            val error = runCatching { tools.fetch(url, 1000) }.exceptionOrNull()
            assertTrue("应拒绝 $url，实际：$error", error is ToolException)
        }
    }

    @Test
    fun webFetchReadsLocalhostHtml() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread(name = "web-tools-test") {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) {
                        // consume request headers
                    }
                    val body = "<html><head><title>Local</title></head><body><main>Hello web</main></body></html>"
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val response = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/html; charset=UTF-8\r\n")
                        append("Content-Length: ").append(bytes.size).append("\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().use { out ->
                        out.write(response)
                        out.write(bytes)
                        out.flush()
                    }
                }
            }
        }
        try {
            val text = WebTools().fetch("http://127.0.0.1:${server.localPort}/", 1000)
            assertTrue(text.contains("Hello web"))
        } finally {
            server.close()
            worker.join(2000)
        }
    }

    @Test
    fun keywordQueryIsPassedThroughUnchanged() {
        val tools = WebTools()
        assertEquals("Kotlin coroutine cancellation", tools.prepareQuery("  Kotlin   coroutine\n cancellation  "))
    }

    @Test
    fun paragraphQueryIsRejectedWithKeywordGuidance() {
        val tools = WebTools()
        val error = runCatching { tools.prepareQuery("背景资料：".repeat(80)) }.exceptionOrNull()
        assertTrue("段落查询应被拒绝：$error", error is ToolException)
        assertTrue("应提示提取关键词：${error?.message}", error?.message?.contains("Extract 2-5 keywords") == true)
    }

    @Test
    fun termsSkipStopWordsAndSplitCjk() {
        val tools = WebTools()
        val terms = tools.extractTerms("Kotlin coroutines for Android 协程 取消")
        assertTrue("应保留英文词：$terms", terms.contains("kotlin") && terms.contains("coroutines"))
        assertTrue("应过滤停用词：$terms", !terms.contains("for"))
        assertTrue("中文应按二元组切分：$terms", terms.contains("协程") && terms.contains("取消"))
    }

    @Test
    fun rankHitsDeduplicatesAndPrefersTermMatches() {
        val tools = WebTools()
        val hits = listOf(
            WebTools.SearchHit("Unrelated blog", "https://example.com/post?utm_source=x", ""),
            WebTools.SearchHit("Kotlin coroutines guide", "https://kotlinlang.org/docs/coroutines", "Cancel jobs"),
            WebTools.SearchHit("Kotlin coroutines guide", "https://kotlinlang.org/docs/coroutines/", "Duplicate"),
        )
        val ranked = tools.rankHits(hits, listOf("kotlin", "coroutines"))
        assertEquals("相同页面应去重，无关结果应过滤", 1, ranked.size)
        assertEquals("命中关键词的结果应排在最前", "https://kotlinlang.org/docs/coroutines", ranked.first().url)

        val unrelatedOnly = tools.rankHits(listOf(hits[0]), listOf("kotlin", "coroutines"))
        assertEquals("没有更好的结果时不应清空列表", 1, unrelatedOnly.size)
    }
}
