package com.muzhou.droidagent.data.web

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.muzhou.droidagent.agent.web.BrowserLink
import com.muzhou.droidagent.agent.web.BrowserPage
import com.muzhou.droidagent.agent.web.BrowserSearchHit
import com.muzhou.droidagent.agent.web.WebBrowser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import kotlin.coroutines.resume

/**
 * WebView 兜底：用于 JS 渲染页或 HTTP 搜索被反爬拦截的场景。
 * 只加载 http(s)，不注入 JS bridge，不允许 file/content 访问。
 * 设计参考 Operit 的网页访问/搜索结果提取思路，代码为独立实现。
 */
class WebViewBrowser(
    private val context: Context,
) : WebBrowser {
    private val mobileUserAgent =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    override suspend fun search(query: String, maxResults: Int): List<BrowserSearchHit>? =
        withContext(Dispatchers.Main) {
            val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
            val engines = listOf(
                SearchEngine("https://cn.bing.com/search?q=$encoded&FORM=HDRSC1", bingJs),
                SearchEngine("https://www.baidu.com/s?wd=$encoded", baiduJs),
                SearchEngine("https://www.sogou.com/web?query=$encoded", sogouJs),
                SearchEngine("https://quark.sm.cn/s?q=$encoded", quarkJs),
            )
            for (engine in engines) {
                val hits = try {
                    withTimeoutOrNull(20_000) { load(engine.url, engine.js) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }?.let(::parseSearchHits).orEmpty()
                if (hits.isNotEmpty()) return@withContext hits.take(maxResults.coerceIn(1, 10))
            }
            null
        }

    override suspend fun fetch(url: String, maxChars: Int): BrowserPage? =
        withContext(Dispatchers.Main) {
            val js = fetchJs(maxChars.coerceIn(1_000, 40_000))
            val first = try {
                withTimeoutOrNull(20_000) { load(url, js) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val page = first?.let(::parsePage)
            if (page != null && page.text.isNotBlank()) return@withContext page
            // 少数站点会根据 UA 返回不同内容，桌面 UA 再试一次。
            val second = try {
                withTimeoutOrNull(20_000) { load(url, js, desktopUserAgent) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            second?.let(::parsePage)
        }

    private suspend fun load(
        url: String,
        script: String,
        userAgent: String = mobileUserAgent,
    ): String? = suspendCancellableCoroutine { continuation ->
        val webView = createWebView(userAgent)
        var finished = false

        fun complete(value: String?) {
            if (finished) return
            finished = true
            runCatching { webView.stopLoading() }
            runCatching { webView.destroy() }
            if (continuation.isActive) continuation.resume(value)
        }

        val client = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val scheme = request.url.scheme?.lowercase()
                // 阻止 intent://、file://、market:// 等外部 scheme。
                return scheme != "http" && scheme != "https"
            }

            override fun onPageFinished(view: WebView, loadedUrl: String?) {
                // 给 SPA/异步渲染留出一点时间，再执行提取脚本。
                view.postDelayed(
                    {
                        if (!finished) {
                            runCatching {
                                view.evaluateJavascript(script) { raw ->
                                    complete(decodeJsResult(raw))
                                }
                            }.onFailure { complete(null) }
                        }
                    },
                    450L,
                )
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) complete(null)
            }
        }
        webView.webViewClient = client
        continuation.invokeOnCancellation {
            runCatching { webView.stopLoading() }
            runCatching { webView.destroy() }
        }
        runCatching { webView.loadUrl(url) }.onFailure { complete(null) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(userAgent: String): WebView {
        val webView = WebView(context)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            loadsImagesAutomatically = false
            blockNetworkImage = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            this.userAgentString = userAgent
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.settings.safeBrowsingEnabled = true
        }
        return webView
    }

    private fun decodeJsResult(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            when (val value = JSONTokener(raw).nextValue()) {
                is String -> value
                is JSONObject -> value.toString()
                else -> null
            }
        }.getOrNull()
    }

    private fun parseSearchHits(raw: String?): List<BrowserSearchHit> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = org.json.JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = resolveSearchUrl(item.optString("url").trim())
                    val title = item.optString("title").trim()
                    if (!url.startsWith("http://") && !url.startsWith("https://")) continue
                    if (title.isBlank()) continue
                    add(
                        BrowserSearchHit(
                            title = title.take(200),
                            url = url,
                            snippet = item.optString("snippet").trim().take(500),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Bing 搜索结果常包一层 /ck/a?u=a1...，尽量还原真实目标地址。 */
    private fun resolveSearchUrl(raw: String): String {
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return raw
        val host = uri.host.orEmpty().lowercase()
        if (!host.endsWith("bing.com")) return raw
        val encoded = uri.getQueryParameter("u").orEmpty()
        if (!encoded.startsWith("a1")) return raw
        return runCatching {
            val value = encoded.substring(2)
            val padded = value + "=".repeat((4 - value.length % 4) % 4)
            String(Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
        }.getOrDefault(raw)
    }

    private fun parsePage(raw: String?): BrowserPage? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val linksArray = obj.optJSONArray("links")
            val links = buildList {
                if (linksArray != null) {
                    for (index in 0 until linksArray.length()) {
                        val item = linksArray.optJSONObject(index) ?: continue
                        val url = item.optString("url").trim()
                        val text = item.optString("text").trim()
                        if (url.startsWith("http://") || url.startsWith("https://")) {
                            add(BrowserLink(text.take(160), url))
                        }
                    }
                }
            }
            BrowserPage(
                title = obj.optString("title").trim(),
                url = obj.optString("url").trim(),
                text = obj.optString("text").trim(),
                links = links.distinctBy { it.url },
            )
        }.getOrNull()
    }

    private data class SearchEngine(val url: String, val js: String)

    private val bingJs = searchJs(
        resultSelector = "li.b_algo",
        linkSelector = "h2 a",
        snippetSelector = ".b_caption p, p",
    )

    private val baiduJs = searchJs(
        resultSelector = ".result, .c-container",
        linkSelector = "h3 a",
        snippetSelector = ".c-abstract, .c-span-last, .content-right_8Zs40",
    )

    private val sogouJs = searchJs(
        resultSelector = ".vrwrap, .rb",
        linkSelector = "h3 a",
        snippetSelector = ".str-text, .text-layout, .space-txt",
    )

    private val quarkJs = searchJs(
        resultSelector = ".result, .item, .card",
        linkSelector = "a",
        snippetSelector = ".snippet, .desc, p",
    )

    private fun searchJs(
        resultSelector: String,
        linkSelector: String,
        snippetSelector: String,
    ): String = """
        (function () {
          const out = [];
          const seen = new Set();
          const add = (title, url, snippet) => {
            try {
              if (!title || !url || !/^https?:/i.test(url) || seen.has(url)) return;
              seen.add(url);
              out.push({ title: title.trim().slice(0, 200), url: url, snippet: (snippet || '').trim().slice(0, 500) });
            } catch (e) {}
          };
          document.querySelectorAll('$resultSelector').forEach((root) => {
            const link = root.querySelector('$linkSelector');
            if (!link) return;
            const snippetNode = root.querySelector('$snippetSelector');
            add(link.innerText, link.href, snippetNode ? snippetNode.innerText : root.innerText);
          });
          if (out.length === 0) {
            document.querySelectorAll('a[href]').forEach((link) => {
              const title = (link.innerText || '').trim();
              if (title.length < 8 || title.length > 240) return;
              if (/^(登录|注册|首页|下载|更多|下一页|上一页)$/.test(title)) return;
              add(title, link.href, link.parentElement ? link.parentElement.innerText : '');
            });
          }
          return JSON.stringify(out.slice(0, 30));
        })();
    """.trimIndent()

    private fun fetchJs(maxChars: Int): String = """
        (function () {
          const text = (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').trim();
          const links = [];
          const seen = new Set();
          document.querySelectorAll('a[href]').forEach((a) => {
            const url = a.href || '';
            const text = (a.innerText || '').trim();
            if (!/^https?:/i.test(url) || !text || seen.has(url)) return;
            seen.add(url);
            links.push({ text: text.slice(0, 160), url: url });
          });
          return JSON.stringify({
            title: document.title || '',
            url: location.href,
            text: text.slice(0, $maxChars),
            links: links.slice(0, 20)
          });
        })();
    """.trimIndent()
}
