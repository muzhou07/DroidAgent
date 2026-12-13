package com.muzhou.droidagent.agent.web

/**
 * 网页工具的可选浏览器后端。agent 模块保持纯 JVM；Android 侧用 WebView 实现，
 * 在 JS 渲染页、反爬拦截或免费搜索接口不可用时作为兜底。
 */
interface WebBrowser {
    suspend fun search(query: String, maxResults: Int): List<BrowserSearchHit>?

    suspend fun fetch(url: String, maxChars: Int): BrowserPage?
}

data class BrowserSearchHit(
    val title: String,
    val url: String,
    val snippet: String = "",
)

data class BrowserPage(
    val title: String,
    val url: String,
    val text: String,
    val links: List<BrowserLink> = emptyList(),
)

data class BrowserLink(
    val text: String,
    val url: String,
)
