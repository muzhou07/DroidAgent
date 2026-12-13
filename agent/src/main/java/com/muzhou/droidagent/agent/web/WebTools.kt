package com.muzhou.droidagent.agent.web

import com.muzhou.droidagent.agent.tool.ToolException
import com.muzhou.droidagent.agent.util.AgentJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.Base64
import java.util.concurrent.TimeUnit

class WebTools(
    private val http: OkHttpClient = defaultClient(),
) {
    private val cookieJar = object : CookieJar {
        private val cookies = HashMap<String, MutableList<Cookie>>()

        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(cookies) {
            val stored = cookies[url.host] ?: return@synchronized emptyList()
            val now = System.currentTimeMillis()
            stored.removeAll { it.expiresAt < now }
            stored.filter { it.matches(url) }
        }

        override fun saveFromResponse(url: HttpUrl, list: List<Cookie>) = synchronized(cookies) {
            val stored = cookies.getOrPut(url.host) { ArrayList() }
            for (cookie in list) {
                stored.removeAll { it.name == cookie.name && it.path == cookie.path }
                stored.add(cookie)
            }
            if (stored.size > 100) stored.subList(0, stored.size - 100).clear()
        }
    }

    private val fetchClient: OkHttpClient by lazy {
        http.newBuilder().cookieJar(cookieJar).build()
    }

    private val searchClient: OkHttpClient by lazy {
        http.newBuilder()
            .cookieJar(cookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    internal data class SearchHit(val title: String, val url: String, val snippet: String)

    private data class RankedHit(val hit: SearchHit, val index: Int, val score: Int)

    suspend fun search(query: String, maxResults: Int, tavilyKey: String): String =
        withContext(Dispatchers.IO) {
            val engineQuery = prepareQuery(query)
            val terms = extractTerms(engineQuery)
            val errors = ArrayList<String>()
            if (tavilyKey.isNotBlank()) {
                try {
                    searchTavily(engineQuery, maxResults, tavilyKey)?.let { return@withContext it }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    errors.add("Tavily: ${e.message.orEmpty().take(160)}")
                }
            }
            val engines = listOf<Pair<String, suspend () -> String?>>(
                "Bing" to { searchBing(engineQuery, maxResults, terms) },
                "DuckDuckGo" to { searchDuckDuckGo(engineQuery, maxResults, terms) },
            )
            for ((name, engine) in engines) {
                try {
                    engine()?.let { return@withContext it }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    errors.add("$name: ${e.message.orEmpty().take(160)}")
                }
            }
            if (errors.isNotEmpty()) {
                throw ToolException(
                    "Search failed: ${errors.joinToString("; ")}. You can use web_fetch to open a known URL directly.",
                )
            }
            "No relevant results found."
        }

    suspend fun fetch(url: String, maxChars: Int): String = withContext(Dispatchers.IO) {
        var current = validateUrl(url)
        var redirects = 0
        var attempt = 0
        var activeCall: okhttp3.Call? = null
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { activeCall?.cancel() }
        try {
        while (true) {
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", if (attempt == 1) MOBILE_USER_AGENT else DESKTOP_USER_AGENT)
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,text/plain;q=0.7,*/*;q=0.5",
                )
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .header("Cache-Control", "no-cache")
                .build()
            val call = fetchClient.newCall(request)
            activeCall = call
            val response = try {
                call.execute()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (attempt < MAX_ATTEMPTS - 1) {
                    attempt++
                    delay(300L * attempt)
                    continue
                }
                throw ToolException("Page request failed: ${e.message.orEmpty()}")
            }

            if (response.code in 300..399) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) throw ToolException("Page redirect is missing a Location header")
                if (++redirects > MAX_REDIRECTS) throw ToolException("Too many page redirects")
                val next = current.resolve(location) ?: throw ToolException("Invalid redirect URL")
                current = validateUrl(next.toString())
                continue
            }

            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                if ((code == 403 || code == 429 || code >= 500) && attempt < MAX_ATTEMPTS - 1) {
                    attempt++
                    delay(if (code == 429 || code >= 500) 700L * attempt else 250L)
                    continue
                }
                throw ToolException(
                    when (code) {
                        401, 403 -> "Page request failed: HTTP $code (the site may reject automated fetching)"
                        429 -> "Page request failed: HTTP 429 (rate limited)"
                        else -> "Page request failed: HTTP $code"
                    },
                )
            }

            response.use { resp ->
                val contentType = resp.header("Content-Type").orEmpty()
                val mime = contentType.substringBefore(';').trim().lowercase()
                val charset = charsetName(
                    Regex("charset=([^;]+)", RegexOption.IGNORE_CASE)
                        .find(contentType)?.groupValues?.getOrNull(1)?.trim()?.trim('"'),
                )
                val bytes = resp.peekBody(MAX_BODY_BYTES).bytes()
                val isHtml = mime.contains("html") || mime.contains("xml") || mime.isBlank() ||
                    (mime == "application/octet-stream" && looksLikeHtml(bytes))
                return@withContext if (isHtml) {
                    extractHtml(bytes, charset, current, maxChars)
                } else if (mime.startsWith("text/") || mime.contains("json") ||
                    looksLikeJson(bytes) || (mime == "application/octet-stream" && !looksBinary(bytes))
                ) {
                    val text = decodeText(bytes, charset)
                    if (text.contains('\u0000')) {
                        "Unable to extract page content: binary data (URL: $current)"
                    } else {
                        "URL: $current\n\n" + clip(text, maxChars)
                    }
                } else {
                    "Unable to extract page content: unsupported content type ${mime.ifBlank { "unknown" }} (URL: $current)"
                }
            }
        }
        } finally {
            cancelHandle.dispose()
        }
        @Suppress("UNREACHABLE_CODE")
        ""
    }

    private fun extractHtml(
        bytes: ByteArray,
        charset: String?,
        url: HttpUrl,
        maxChars: Int,
    ): String {
        val doc = Jsoup.parse(ByteArrayInputStream(bytes), charset, url.toString())
        val title = doc.title().ifBlank {
            doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
                .ifBlank { url.host }
        }
        val description = doc.selectFirst("meta[name=description],meta[property=og:description]")
            ?.attr("content").orEmpty().trim()
        doc.select(
            "script,style,noscript,svg,iframe,header,footer,nav,aside,form,button,canvas,select,input,textarea,dialog",
        ).remove()
        val candidates = doc.select(
            "article,main,[role=main],#content,.content,.post-content,.entry-content,.article-content,.markdown-body",
        )
        val bodyText = normalizeText(doc.body().wholeText())
        val candidateText = candidates.maxByOrNull { it.text().length }
            ?.let { normalizeText(it.wholeText()) }
            .orEmpty()
        val text = when {
            candidateText.length >= 600 && candidateText.length >= bodyText.length * 0.55 -> candidateText
            bodyText.isNotBlank() -> bodyText
            else -> candidateText
        }
        val body = when {
            text.isNotBlank() -> clip(text, maxChars)
            description.isNotBlank() -> description
            else -> "The page has no extractable content; it may be rendered dynamically"
        }
        return "Title: $title\nURL: $url\n\n$body"
    }

    private fun normalizeText(raw: String): String = raw
        .replace('\u00a0', ' ')
        .replace(Regex("[\\t\\x0B\\f\\r]+"), " ")
        .replace(Regex(" +"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    private suspend fun searchTavily(query: String, maxResults: Int, apiKey: String): String? {
        val payload = AgentJson.json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            kotlinx.serialization.json.buildJsonObject {
                put("api_key", apiKey)
                put("query", query)
                put("max_results", maxResults.coerceIn(1, 10))
                put("include_answer", true)
                put("search_depth", "basic")
            },
        )
        val request = Request.Builder()
            .url("https://api.tavily.com/search")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val body = try {
            withCall(http.newCall(request)) { resp ->
                val text = resp.peekBody(MAX_SEARCH_BYTES).string()
                if (!resp.isSuccessful) {
                    throw ToolException("HTTP ${resp.code} ${text.take(300)}")
                }
                text
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: ToolException) {
            throw e
        } catch (e: Exception) {
            throw ToolException(e.message.orEmpty())
        }
        val root = AgentJson.parseObjectOrNull(body) ?: throw ToolException("The response could not be parsed")
        val results = root["results"]?.jsonArray
        val answer = (root["answer"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        if ((results == null || results.isEmpty()) && answer == null) return null
        return buildString {
            answer?.let { append("Summary: ").append(clipInline(it, MAX_ANSWER_CHARS)).append("\n\n") }
            results?.take(maxResults)?.forEachIndexed { index, element ->
                val obj = element.jsonObject
                append(index + 1).append(". ")
                append(clipInline((obj["title"] as? JsonPrimitive)?.contentOrNull ?: "(untitled)", MAX_TITLE_CHARS))
                    .append('\n')
                append((obj["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()).append('\n')
                val content = (obj["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (content.isNotBlank()) append(clipInline(content, MAX_SNIPPET_CHARS)).append('\n')
                append('\n')
            }
        }.trim()
    }

    private suspend fun searchDuckDuckGo(query: String, maxResults: Int, terms: List<String>): String? {
        val htmlUrl = "https://html.duckduckgo.com/html/".toHttpUrlOrNull()!!
        val liteUrl = "https://lite.duckduckgo.com/lite/".toHttpUrlOrNull()!!
            .newBuilder().addQueryParameter("q", query).build()
        val attempts = listOf<suspend () -> Document>(
            {
                getDocument(
                    htmlUrl,
                    DESKTOP_USER_AGENT,
                    FormBody.Builder().add("q", query).build(),
                )
            },
            {
                getDocument(
                    htmlUrl.newBuilder().addQueryParameter("q", query).build(),
                    DESKTOP_USER_AGENT,
                )
            },
            { getDocument(liteUrl, DESKTOP_USER_AGENT) },
        )
        var lastError: Exception? = null
        for (attempt in attempts) {
            try {
                val doc = attempt()
                val hits = if (doc.select("div.result, div.web-result").isNotEmpty()) {
                    parseDuckHtml(doc).ifEmpty { parseDuckLite(doc) }
                } else {
                    parseDuckLite(doc)
                }
                formatHits(hits, maxResults, terms)?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                lastError = e
            }
        }
        lastError?.let { throw ToolException(it.message.orEmpty()) }
        return null
    }

    private suspend fun searchBing(query: String, maxResults: Int, terms: List<String>): String? {
        val cjk = query.any { it.code in CJK_RANGE }
        val url = "https://www.bing.com/search".toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("q", query)
            .apply {
                if (cjk) {
                    addQueryParameter("setlang", "zh-Hans")
                    addQueryParameter("mkt", "zh-CN")
                } else {
                    addQueryParameter("setlang", "en")
                    addQueryParameter("mkt", "en-US")
                }
            }
            .build()
        val hits = parseBing(getDocument(url, DESKTOP_USER_AGENT))
        return formatHits(hits, maxResults, terms)
    }

    private suspend fun getDocument(
        url: HttpUrl,
        userAgent: String,
        form: FormBody? = null,
    ): Document {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.5")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        if (form == null) builder.get() else builder.post(form)
        return withCall(searchClient.newCall(builder.build())) { resp ->
            if (!resp.isSuccessful) throw ToolException("HTTP ${resp.code}")
            val body = resp.body ?: throw ToolException("Empty response")
            val contentType = resp.header("Content-Type").orEmpty()
            val charset = charsetName(
                Regex("charset=([^;]+)", RegexOption.IGNORE_CASE)
                    .find(contentType)?.groupValues?.getOrNull(1)?.trim()?.trim('"'),
            )
            Jsoup.parse(ByteArrayInputStream(resp.peekBody(MAX_SEARCH_BYTES).bytes()), charset, url.toString())
        }
    }

    /** 绑定协程取消：协程结束/取消时取消 OkHttp 调用。 */
    private suspend fun <T> withCall(call: okhttp3.Call, block: (okhttp3.Response) -> T): T {
        val handle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        return try {
            call.execute().use(block)
        } finally {
            handle.dispose()
        }
    }

    private fun parseDuckHtml(doc: Document): List<SearchHit> =
        doc.select("div.result, div.web-result").mapNotNull { element ->
            val link = element.selectFirst("a.result__a") ?: return@mapNotNull null
            val href = decodeDuckUrl(link.absUrl("href").ifBlank { link.attr("href") })
            if (href.isBlank()) return@mapNotNull null
            SearchHit(
                title = link.text().trim().ifBlank { href },
                url = href,
                snippet = element.selectFirst(".result__snippet")?.text()?.trim().orEmpty(),
            )
        }

    private fun parseDuckLite(doc: Document): List<SearchHit> =
        doc.select("a.result-link").mapNotNull { link ->
            val href = decodeDuckUrl(link.absUrl("href").ifBlank { link.attr("href") })
            if (href.isBlank()) return@mapNotNull null
            val row = link.parents().firstOrNull { it.tagName() == "tr" }
            SearchHit(
                title = link.text().trim().ifBlank { href },
                url = href,
                snippet = row?.selectFirst(".result-snippet")?.text()?.trim().orEmpty(),
            )
        }

    private fun parseBing(doc: Document): List<SearchHit> =
        doc.select("li.b_algo").mapNotNull { element ->
            val link = element.selectFirst("h2 a") ?: return@mapNotNull null
            val href = decodeBingUrl(link.absUrl("href").ifBlank { link.attr("href") })
            if (href.isBlank()) return@mapNotNull null
            SearchHit(
                title = link.text().trim().ifBlank { href },
                url = href,
                snippet = element.selectFirst(".b_caption p")?.text()?.trim()
                    ?: element.selectFirst("p")?.text()?.trim().orEmpty(),
            )
        }

    private fun formatHits(hits: List<SearchHit>, maxResults: Int, terms: List<String>): String? {
        val ranked = rankHits(hits, terms)
        if (ranked.isEmpty()) return null
        return buildString {
            ranked.take(maxResults).forEachIndexed { index, hit ->
                append(index + 1).append(". ").append(clipInline(hit.title, MAX_TITLE_CHARS)).append('\n')
                append(hit.url).append('\n')
                if (hit.snippet.isNotBlank()) {
                    append(clipInline(hit.snippet, MAX_SNIPPET_CHARS)).append('\n')
                }
                append('\n')
            }
        }.trim()
    }

    /** Deduplicate by canonical URL, then rank by query-term overlap while keeping engine order for ties. */
    internal fun rankHits(hits: List<SearchHit>, terms: List<String>): List<SearchHit> {
        val unique = LinkedHashMap<String, Pair<SearchHit, Int>>()
        hits.forEachIndexed { index, hit ->
            val key = canonicalUrl(hit.url)
            if (key.isBlank()) return@forEachIndexed
            val existing = unique[key]
            when {
                existing == null -> unique[key] = hit to index
                hit.snippet.length > existing.first.snippet.length -> unique[key] = hit to index
            }
        }
        return unique.values
            .map { (hit, index) -> RankedHit(hit, index, scoreHit(hit, terms)) }
            .sortedWith(compareByDescending<RankedHit> { it.score }.thenBy { it.index })
            .let { ranked -> if (ranked.any { it.score > 0 }) ranked.filter { it.score >= 0 } else ranked }
            .map { it.hit }
    }

    private fun scoreHit(hit: SearchHit, terms: List<String>): Int {
        if (terms.isEmpty()) return 0
        val title = hit.title.lowercase()
        val snippet = hit.snippet.lowercase()
        val url = hit.url.lowercase()
        var score = 0
        var matched = 0
        for (term in terms) {
            val inTitle = title.contains(term)
            val inSnippet = snippet.contains(term)
            val inUrl = url.contains(term)
            if (inTitle || inSnippet || inUrl) matched++
            score += when {
                inTitle -> 3
                inSnippet -> 2
                inUrl -> 1
                else -> 0
            }
        }
        if (terms.size > 1) {
            val coverage = matched.toDouble() / terms.size
            score += when {
                coverage >= 0.8 -> 6
                coverage >= 0.5 -> 3
                else -> 0
            }
            if (matched == 0) score -= 4
        }
        return score
    }

    private fun canonicalUrl(raw: String): String {
        val url = raw.trim().toHttpUrlOrNull() ?: return raw.trim()
        val builder = url.newBuilder().fragment(null)
        TRACKING_PARAMS.forEach { builder.removeAllQueryParameters(it) }
        val path = url.encodedPath.trimEnd('/')
        return builder
            .encodedPath(path.ifEmpty { "/" })
            .build()
            .toString()
            .lowercase()
    }

    /**
     * The agent extracts keywords from the conversation and composes the query itself; the tool only
     * normalizes whitespace and rejects paragraph-sized input instead of silently rewriting it.
     */
    internal fun prepareQuery(raw: String): String {
        val query = normalizeText(raw).replace(Regex("\\s+"), " ").trim()
        if (query.isBlank()) throw ToolException("Search query is empty")
        if (query.length > MAX_QUERY_CHARS) {
            throw ToolException(
                "Search query is too long (${query.length} chars). Extract 2-5 keywords from the conversation " +
                    "and call web_search again with a short keyword query; do not paste sentences, paragraphs, or page text.",
            )
        }
        return query
    }

    internal fun extractTerms(query: String): List<String> {
        val terms = LinkedHashSet<String>()
        Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase()).forEach { match ->
            val token = match.value
            if (token.length < 2) return@forEach
            if (token.any { it.code in CJK_RANGE }) {
                if (token.length <= 3) {
                    if (token !in STOP_WORDS) terms.add(token)
                } else {
                    for (i in 0..token.length - 2) {
                        val bigram = token.substring(i, i + 2)
                        if (bigram !in STOP_WORDS) terms.add(bigram)
                    }
                }
            } else if (token !in STOP_WORDS) {
                terms.add(token)
            }
        }
        return terms.take(MAX_TERMS)
    }

    private fun clipInline(text: String, maxChars: Int): String {
        val oneLine = text.replace(Regex("[\\r\\n]+"), " ").trim()
        return if (oneLine.length <= maxChars) oneLine else oneLine.take(maxChars - 1).trimEnd() + "…"
    }

    private fun decodeDuckUrl(href: String): String {
        if (!href.contains("uddg=")) return href
        val encoded = href.substringAfter("uddg=").substringBefore('&')
        return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(href)
    }

    private fun decodeBingUrl(href: String): String {
        val url = href.toHttpUrlOrNull() ?: return href
        val raw = url.queryParameter("u") ?: return href
        if (!raw.startsWith("a1")) return href
        return runCatching {
            val encoded = raw.substring(2)
            val padded = encoded + "=".repeat((4 - encoded.length % 4) % 4)
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        }.getOrDefault(href)
    }

    private fun decodeText(bytes: ByteArray, charset: String?): String =
        runCatching { String(bytes, charset?.let(Charset::forName) ?: Charsets.UTF_8) }
            .getOrDefault(String(bytes, Charsets.UTF_8))

    private fun charsetName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Charset.forName(raw).name() }.getOrNull()
    }

    private fun looksLikeHtml(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
            .trimStart()
            .lowercase()
        return head.startsWith("<!doctype") || head.startsWith("<html") ||
            head.startsWith("<head") || head.startsWith("<body") || head.startsWith("<?xml")
    }

    private fun looksLikeJson(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart()
        return head.startsWith("{") || head.startsWith("[")
    }

    private fun looksBinary(bytes: ByteArray): Boolean =
        bytes.take(minOf(bytes.size, 1024)).any { it == 0.toByte() }

    private fun validateUrl(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull() ?: throw ToolException("Invalid URL: $raw")
        if (url.scheme != "http" && url.scheme != "https") throw ToolException("Only http/https URLs are supported")
        return url
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
        private const val MAX_REDIRECTS = 20
        private const val MAX_BODY_BYTES = 10L * 1024 * 1024
        private const val MAX_SEARCH_BYTES = 4L * 1024 * 1024
        private const val MAX_QUERY_CHARS = 200
        private const val MAX_TERMS = 24
        private const val MAX_TITLE_CHARS = 160
        private const val MAX_SNIPPET_CHARS = 300
        private const val MAX_ANSWER_CHARS = 600
        private val CJK_RANGE = 0x4E00..0x9FFF
        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "from", "that", "this", "these", "those", "into",
            "about", "after", "before", "what", "when", "where", "which", "while", "who",
            "how", "why", "are", "was", "were", "has", "have", "had", "not", "you", "your",
            "its", "it's", "can", "could", "should", "would", "will", "does", "did", "but",
            "什么", "如何", "怎么", "怎样", "哪些", "哪个", "这个", "那个", "以及", "我们",
            "你们", "他们", "一个", "可以", "是否", "请问", "帮我",
        )
        private val TRACKING_PARAMS = listOf(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "gclid", "fbclid", "msclkid", "spm", "ref", "ref_src",
        )
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

        private fun clip(text: String, maxChars: Int): String {
            if (text.length <= maxChars) return text
            return text.take(maxChars) + "\n\n… (content truncated, ${text.length} chars total)"
        }
    }
}
