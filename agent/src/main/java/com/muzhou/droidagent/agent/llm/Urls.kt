package com.muzhou.droidagent.agent.llm

/**
 * 规范化 Base URL：
 * - 已带 http/https（含大小写）保持不变；
 * - 以 // 开头时补 https；
 * - 直接填写域名/路径时自动补 https://。
 */
fun normalizeBaseUrl(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) return value
    return when {
        value.startsWith("http://", ignoreCase = true) -> value
        value.startsWith("https://", ignoreCase = true) -> value
        value.startsWith("//") -> "https:$value"
        else -> "https://$value"
    }
}

// 不再提供 https -> http 的自动回退：TLS 失败、连接重置或超时都可能被网络层利用，
// 把 API Key、请求头和对话历史以明文重发。需要明文 HTTP 的用户应显式填写 http:// 地址。
