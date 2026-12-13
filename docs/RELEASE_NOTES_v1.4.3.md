# DroidAgent 1.4.3 发布说明 / Release Notes

- 版本 / Version：`1.4.3`（versionCode 10）
- 系统要求 / Requirement：Android 8.0（API 26）及以上
- 发布页 / Releases：<https://github.com/muzhou07/DroidAgent/releases>

---

## 中文

### 网页工具

- **WebView 兜底**：`web_search` 在 HTTP 搜索被反爬拦截或返回无关结果时，使用 WebView 加载 Bing CN / 百度 / 搜狗 / 夸克，提取标题、链接与摘要；`web_fetch` 在 HTTP 抓取失败或遇到人机验证页时，使用 WebView 渲染后提取正文与链接。
- **搜索精准度**：新增结果相关性门控，过滤 Chegg、随机新闻、反爬劫持等无关结果；`site:`、`filetype:`、引号短语与 `-排除` 在结果侧校验；2 个主题词必须同时命中，3 个以上至少命中 2 个。
- **失败可解释**：DuckDuckGo 202/人机验证、搜索引擎空结果会返回明确错误，并提示配置 Tavily 或使用 `web_fetch`，不再把垃圾结果交给模型。
- **安全边界**：WebView 只加载 http(s)，不注入 JS bridge，禁用 file/content 访问与混合内容，启用 Safe Browsing，每次请求后销毁实例。
- **设计参考**：[AAswordman/Operit](https://github.com/AAswordman/Operit)（LGPL-3.0）；仅参考网页搜索/访问的工具设计，未复制源代码。

### 界面与规范

- 思考强度在所有界面统一显示英文 `Off / Low / High / Max`，不随界面语言切换。
- 设置页与聊天页继续在密钥解密失败时显示警示。
- 会话、文件、工作区、MCP 等弹窗保持 Miuix 风格，危险操作使用 `confirmDanger`。

### 兼容性

- 数据库版本仍为 `4`，无模式变更；旧版本数据与配置直接沿用。
- 网页工具不需要新增权限；WebView 使用系统组件。

### 产物与校验

| 产物 | 大小 | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 19,452,354 | `AF2EC5114CF64593CFA2A081AC20F2BE5598C86AEEB2F91C6E473D5992DA94CC` |
| `app-release.apk`（已签名） | 2,372,107 | `4E0D269ADF46012DE58DE816D8A420C149CE0662DEFCCBE432F4469BFD323003` |

- 签名：APK Signature Scheme v2，别名 `droidagent`，RSA 4096
- 证书 SHA-256：`97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### 验证

- `:agent:test`、`:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug`、`:app:assembleRelease` 全部通过。
- 模拟器验证：WebView 搜索兜底可加载 Bing CN / 百度结果页并返回可用链接；免费引擎仍可能触发反爬或限流，配置 Tavily 后稳定性更高。

---

## English

### Web tools

- **WebView fallback**: when HTTP search is blocked by anti-bot pages or returns unrelated results, `web_search` loads Bing CN / Baidu / Sogou / Quark in a WebView and extracts titles, URLs, and snippets; `web_fetch` renders pages in a WebView when HTTP fetching fails or hits a human-verification page.
- **Search precision**: added relevance gating to reject unrelated/hijacked results; `site:`, `filetype:`, quoted phrases, and `-exclude` are validated on results; two subject terms must both match, and three or more require at least two.
- **Explainable failures**: DuckDuckGo 202/human verification and empty engine results return a clear error with guidance to configure Tavily or use `web_fetch` instead of passing garbage to the model.
- **Security boundary**: WebView loads http(s) only, injects no JS bridge, disables file/content access and mixed content, enables Safe Browsing, and is destroyed after each request.
- **Design reference**: [AAswordman/Operit](https://github.com/AAswordman/Operit) (LGPL-3.0); only the web search/visit tool design was referenced, no source code was copied.

### UI and conventions

- Reasoning effort always displays English `Off / Low / High / Max`, regardless of UI language.
- Settings and Chat continue to show warnings when secret decryption fails.
- Dialogs remain Miuix-styled; destructive actions use `confirmDanger`.

### Compatibility

- Database version remains `4`; existing data and settings carry over.
- No new permissions are required; WebView uses the system component.

### Artifacts

| Artifact | Size | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 19,452,354 | `AF2EC5114CF64593CFA2A081AC20F2BE5598C86AEEB2F91C6E473D5992DA94CC` |
| `app-release.apk` (signed) | 2,372,107 | `4E0D269ADF46012DE58DE816D8A420C149CE0662DEFCCBE432F4469BFD323003` |

- Signing: APK Signature Scheme v2, alias `droidagent`, RSA 4096
- Certificate SHA-256: `97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### Verification

- `:agent:test`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, and `:app:assembleRelease` all pass.
- Emulator smoke test: WebView search fallback loaded Bing CN / Baidu result pages and returned usable links; free engines can still rate-limit, so Tavily remains the most stable option.
