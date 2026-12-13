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
    fun relevanceGateRejectsPoisonedSearchResults() {
        val tools = WebTools()
        val terms = tools.extractTerms("Kotlin coroutines latest version 2025 release")
        val garbage = listOf(
            WebTools.SearchHit("Study pack | Chegg.com", "https://www.chegg.com/study-pack", "From core classes to tough upper levels."),
            WebTools.SearchHit("LESSON Definition", "https://www.merriam-webster.com/dictionary/lesson", "lesson meaning"),
        )
        assertTrue("完全无关的结果应被过滤：${tools.filterRelevant(garbage, terms)}", tools.filterRelevant(garbage, terms).isEmpty())
        assertEquals("没有相关结果时不应返回垃圾结果", null, tools.formatHits(garbage, 5, terms))
    }

    @Test
    fun relevanceGateKeepsMatchingResults() {
        val tools = WebTools()
        val terms = tools.extractTerms("Kotlin coroutines latest version 2025 release")
        val hits = listOf(
            WebTools.SearchHit(
                "kotlinx.coroutines 1.11.0 release",
                "https://github.com/Kotlin/kotlinx.coroutines/releases",
                "Latest version announcement",
            ),
        )
        assertEquals(1, tools.filterRelevant(hits, terms).size)
        assertTrue(tools.formatHits(hits, 5, terms)?.contains("kotlinx.coroutines") == true)
    }

    @Test
    fun searchOperatorsAreAppliedToResults() {
        val tools = WebTools()
        val query = "site:arxiv.org diffusion model survey"
        val terms = tools.extractTerms(query)
        val hits = listOf(
            WebTools.SearchHit("Diffusion", "https://en.wikipedia.org/wiki/Diffusion", "diffusion model"),
            WebTools.SearchHit("Diffusion survey", "https://arxiv.org/abs/1234", "diffusion model survey"),
        )
        val filtered = tools.filterRelevant(hits, terms, query)
        assertEquals(1, filtered.size)
        assertTrue(filtered.single().url.contains("arxiv.org"))

        val fileQuery = "filetype:pdf transformer attention survey"
        val fileHits = listOf(
            WebTools.SearchHit("Transformer", "https://example.com/transformer.html", "transformer attention"),
            WebTools.SearchHit("Survey", "https://example.com/survey.pdf", "transformer attention survey"),
        )
        assertEquals(
            "filetype 应过滤非目标扩展名",
            1,
            tools.filterRelevant(fileHits, tools.extractTerms(fileQuery), fileQuery).size,
        )

        val phraseQuery = "\"attention is all you need\" transformer"
        val phraseHits = listOf(
            WebTools.SearchHit("Attention", "https://example.com/a", "attention definition"),
            WebTools.SearchHit("Paper", "https://arxiv.org/abs/1706.03762", "Attention is all you need"),
        )
        assertEquals(
            "引号短语应精确过滤",
            1,
            tools.filterRelevant(phraseHits, tools.extractTerms(phraseQuery), phraseQuery).size,
        )
    }

    @Test
    fun twoTermQueryRequiresBothSubjectTerms() {
        val tools = WebTools()
        val query = "git rebase"
        val hits = listOf(
            WebTools.SearchHit("Git", "https://git-scm.com/", "Git is a version control system"),
            WebTools.SearchHit("git rebase guide", "https://git-scm.com/docs/git-rebase", "Rewrite commits with rebase"),
        )
        val filtered = tools.filterRelevant(hits, tools.extractTerms(query), query)
        assertEquals(1, filtered.size)
        assertTrue(filtered.single().url.contains("git-rebase"))
    }

    @Test
    fun negativeOperatorExcludesResults() {
        val tools = WebTools()
        val query = "kubernetes ingress -nginx"
        val hits = listOf(
            WebTools.SearchHit("Ingress", "https://kubernetes.io/docs/concepts/services-networking/ingress/", "Kubernetes ingress"),
            WebTools.SearchHit("Ingress NGINX", "https://kubernetes.github.io/ingress-nginx/", "Kubernetes ingress nginx"),
        )
        val filtered = tools.filterRelevant(hits, tools.extractTerms(query), query)
        assertEquals(1, filtered.size)
        assertTrue(filtered.single().url.contains("kubernetes.io"))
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
