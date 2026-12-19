# DroidAgent

**简体中文** | [English](README.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/muzhou07/DroidAgent)
[![GitHub](https://img.shields.io/badge/GitHub-muzhou07-181717?logo=github)](https://github.com/muzhou07)

DroidAgent 是一个运行在 Android 上的开源 AI Agent。应用使用 Kotlin 与 Jetpack Compose 原生实现，可以在手机上管理工作区、读写文件、执行 Shell、抓取网页、调用 MCP 工具和启动子代理。

> **项目格言：拒绝多余功能，只做最纯粹的 Android AI Agent。**

- **作者**：[muzhou07](https://github.com/muzhou07)
- **仓库**：[muzhou07/DroidAgent](https://github.com/muzhou07/DroidAgent)
- **包名**：`com.muzhou.droidagent`
- **版本**：`1.5.1`
- **系统要求**：Android 8.0（API 26）及以上
- **许可**：MIT

界面与交互参考 DeepSeek 开源的 [chat-demo](https://github.com/deepseek-ai/chat-demo)，Agent 分层设计参考 [deepseek-harness](https://github.com/deepseek-ai/deepseek-harness)，均为 MIT 许可。协议兼容 OpenAI Chat Completions，可用于 DeepSeek、OpenAI、Ollama、LM Studio、vLLM、OneAPI 等服务。

## 截图

| 新对话 | 对话与用量 |
| --- | --- |
| ![新对话](docs/screenshots/newchat.png) | ![对话](docs/screenshots/chat.png) |

| 会话与工作区 | 设置 |
| --- | --- |
| ![侧栏](docs/screenshots/drawer.png) | ![设置](docs/screenshots/settings.png) |

| 工具管理 | 模型与 API |
| --- | --- |
| ![工具管理](docs/screenshots/tools.png) | ![模型与 API](docs/screenshots/model.png) |

| 语言 | Agent 设置 |
| --- | --- |
| ![语言](docs/screenshots/language.png) | ![Agent 设置](docs/screenshots/agent.png) |

| 自定义子代理 | 编辑子代理 |
| --- | --- |
| ![自定义子代理](docs/screenshots/subagents.png) | ![编辑子代理](docs/screenshots/subagent-editor.png) |

| 首次启动 | 模型配置 |
| --- | --- |
| ![首次启动](docs/screenshots/onboarding.png) | ![模型配置](docs/screenshots/onboarding-model.png) |

| Termux 配置（可选） | 配置完成 |
| --- | --- |
| ![Termux 配置](docs/screenshots/onboarding-termux.png) | ![配置完成](docs/screenshots/onboarding-done.png) |

截图用于展示界面，实际布局与版本信息以安装包为准。

## 功能

### 对话与模型

- 多会话管理：新建、切换、重命名、删除。
- 启动进入新对话页，并沿用上次使用的工作区；首条消息后由模型生成会话标题。
- 侧栏按工作区分组会话。搜索会把侧栏与搜索框展开为全屏页面：结果显示会话标题、命中片段并蓝色高亮，空白状态保持清爽。
- 支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages 和 Gemini GenerateContent 的流式接口。在添加或编辑提供商时选择「API 类型」，已有配置默认沿用 Chat Completions。
- 工具调用多轮循环，自动累积流式工具参数。
- 重新生成最新一轮、停止生成、复制回答。
- 切到其他对话后，正在运行的对话会在后台继续，侧栏标题前显示转圈标志。后台运行结束后变为蓝点，重启应用后也会保留，直到点开该对话。切回正在运行的对话可查看待审批操作或停止运行。
- 点击「停止」会中断当前轮次的模型输出、正在执行的工具和子代理，以及本轮启动的后台 Shell 任务。
- 允许通知后，打开应用会启动前台保活。返回桌面或从最近任务划掉应用后，服务和通知仍会保留。点通知可返回应用、切换唤醒锁，或通过「退出」停止服务与后台 Shell 任务。
- 思考强度 None / Low / High / Max（默认 High），可在设置与输入区切换，由各协议适配器按模型支持的档位转换。
- 输入区模型切换：从已启用提供商及其模型中选择，点「完成」后生效。
- 首次启动进入引导页：连接提供商并选择模型、可选配置 Termux（安装状态、RUN_COMMAND 权限、可复制的配置命令）、选择默认权限模式，最后进入完成页；可跳过，不影响进入对话；已有可用配置的旧版本用户不会看到。
- 多提供商与多模型：每个提供商保存名称、Base URL、API Key 与任意数量模型；名称必填且唯一（默认按域名生成，如 Deepseek），Base URL 缺少协议时自动补 `https://`；HTTPS 失败会直接报错，不会自动降级为明文 HTTP。模型列表从 `GET /models` 拉取，可刷新，也可手动添加。编辑提供商弹窗中的修改只是草稿，必须点击「保存」才会写入；直接返回会丢弃修改。多个提供商可同时启用；模型选择弹窗只列出已启用且有模型的提供商，状态点为绿色（连接正常）、红色（连接失败）、灰色（已关闭）。允许关闭最后一个已启用提供商；没有可用模型时明确显示，不再沿用旧模型；旧的单提供商配置会自动迁移。
- Plan / Action 模式切换：Plan 只进行分析、阅读、搜索与规划，运行期不注册写入与命令工具；Action 执行完整任务。输入区图标位于思考强度左侧，设置 → Agent 设置中也可切换。
- 思考过程默认折叠；当前推理自动展开，支持同时展开多个思考块。
- 请求失败时在会话内显示红色错误消息，并持久化到历史；错误不会发送给模型。
- 请求超时与 12 分钟无活动自动停止，避免长任务卡死。
- 每轮显示 Token 与耗时；输入框下方显示轮数、步数、tok/s、缓存命中与上下文占用。
- 附件支持图片（data URL）与文本/代码文件。
- 网页搜索优先 Tavily，未配置 Key 时回退 Bing / DuckDuckGo 和 WebView 结果页兜底；搜索词由模型从对话中提取关键词后自行构造，段落级长查询会被拒绝并要求重试，结果按关键词重合度去重排序并限制摘要长度，避免长网页正文淹没上下文；网页抓取支持重试、重定向、编码识别、正文提取与 WebView 渲染兜底。
- Markdown 渲染支持标题、列表、引用、表格、链接、行内代码与代码高亮。
- 接近上下文窗口时自动生成摘要，保留最近消息。
- 长会话使用 SQLite WAL、事务写入与后台建项；冷启动无需逐会话统计。
- 向上翻阅历史时显示“回到底部”按钮。
- 深色、浅色、跟随系统主题；普通设置项实时保存。
- 界面语言：跟随系统 / 简体中文 / English，设置 → 应用 → 语言中切换，立即生效。
- 沉浸式系统栏：内容延伸到状态栏与导航栏后方，列表与固定底栏自动避让安全区，兼容全面屏手势与三键导航。
- 工具管理支持按显示名、调用名或简介搜索；MCP 工具显示服务器与原始调用名。
- 关于页版本可检查 GitHub 最新 Release，发现新版本时从底部弹出更新提示。

### Agent 工具

| 工具 | 能力 | 审批 |
| --- | --- | --- |
| `read_file` | 带行号读取文本，支持 offset/limit | 否 |
| `write_file` | 创建或覆盖文件 | 是 |
| `edit_file` | 精确字符串替换 | 是 |
| `list_dir` | 浏览目录 | 否 |
| `glob` | 按 glob 模式查找文件 | 否 |
| `grep` | 正则搜索文件内容 | 否 |
| `delete_file` | 删除文件或目录 | 是 |
| `run_shell` | 执行 Shell 命令，支持后台任务 | 是 |
| `job_list` | 列出本会话后台任务 | 否 |
| `job_output` | 读取后台任务增量输出 | 否 |
| `job_kill` | 终止后台任务 | 是 |
| `web_search` | Tavily / Bing / DuckDuckGo / WebView 搜索 | 否 |
| `web_fetch` | 抓取网页并提取正文 | 否 |
| `todo_write` | 在完成步骤、调整计划或遇到阻塞时及时更新任务清单 | 否 |
| `task` | 启动子代理 | 否（子代理内部仍审批） |
| `mcp_<tool>` | MCP 服务器提供的工具 | 默认是，`readOnlyHint` 除外 |

设置 → Agent → 工具管理 可逐个开关内置工具与已连接 MCP 服务器提供的工具；每项显示显示名与模型调用的原始工具名，关闭后不会注册给模型，下次发送消息生效。

### 工作区

- 应用私有工作区：无需额外权限。
- 共享存储工作区：`/storage/emulated/0/DroidAgent/`，内置 Shell 与 Termux 均可访问，需要“所有文件访问权限”。
- SAF 工作区：通过系统目录选择器授权；文件工具可用，Shell 取决于路径能否映射为本地路径。
- 会话创建时绑定工作区，之后不可修改。
- 支持工作区创建、删除与在指定工作区新建会话。
- 内置文件管理器、文本编辑器与终端。文件页仅打开文本/代码文件，最大 1 MB；二进制、图片、压缩包、Office/PDF 等不会加载。默认工作区同时注册到系统文件应用侧栏（类似 Termux），可快速访问。

### Shell 与 Termux

- 内置 Shell 使用 `/system/bin/sh` 与 toybox，工作目录为工作区根目录。
- Termux 通过 `com.termux.RUN_COMMAND` 执行 bash，适用于共享存储工作区。需要：
  - 安装 Termux，并授予 DroidAgent `RUN_COMMAND` 权限；
  - 在 `~/.termux/termux.properties` 开启 `allow-external-apps=true` 并重启 Termux；
  - 在 Termux 执行 `termux-setup-storage`。
- Shell 返回输出、退出码、耗时与超时状态；超时会终止进程树。
- `run_shell` 支持 `run_in_background=true`，立即返回任务 ID，通过 `job_output`、`job_list`、`job_kill` 管理。

### MCP

- 支持 Streamable HTTP（MCP 2025-03-26）：`initialize`、`tools/list`（分页）、`tools/call`。
- 读取并使用 `Mcp-Session-Id` 与 `MCP-Protocol-Version`，兼容 JSON 与 SSE 响应。
- 服务器支持启用/禁用、请求头配置与连接状态查看。
- 工具调用名只由工具自身名称决定：`mcp_<tool>`，仅保留 ASCII 字符；重名工具自动追加序号，不再受服务器配置名影响。

### 权限与安全

- 三种权限模式：
  - **询问**：写文件、删除、Shell、MCP 写工具需要审批。主代理勾选“本会话始终允许”后可跨轮复用授权，删除会话或退出应用进程后失效。子代理的授权仅在本次运行中有效。MCP 工具目录刷新或 Shell 后端切换后，对应工具需要重新审批。
  - **自动**：全部自动执行，风险较高。
  - **只读**：运行期直接拒绝写入与命令执行工具，模型无法强行调用。
- 审批面板展示命令、参数与 diff。
- API Key、Tavily Key、自定义请求头与 MCP 请求头使用 Android Keystore（AES/GCM）加密保存；加密失败时不回退为明文，并中止本次保存。解密失败时保留旧密文，并在设置页与聊天页提示。
- `web_fetch` 支持任意 http(s) 地址，包括 localhost、内网与保留地址。
- 模型 Base URL 支持 HTTP 与 HTTPS。
- 应用禁用云备份与设备迁移。

### 子代理

- `task` 工具启动独立上下文的子代理，适合代码探索与批量分析；主代理优先调用适合当前任务的专用子代理，没有匹配项时使用通用子代理。
- 子代理没有总时长限制。主对话等待所有子代理返回后，重新开始计算无响应时间。单次网络请求和普通工具仍有各自的超时限制，随时可以手动停止。
- 设置 → Agent 设置 → 子代理中的「自定义子代理」默认开启。关闭后，从下一次请求起仅使用内置通用子代理。管理入口随开关收起，已有配置保留，重新开启后即可编辑。并发设置不变。
- 「管理自定义子代理」可新增最多 20 个配置，填写名称、作用简介、系统提示词并选择模型。每个专用子代理都可通过右侧开关独立停用，配置保留，从下一次请求起生效。模型默认跟随调用方，也可选择“模型与 API”中已启用的其他提供商模型。
- 通用子代理的模型和思考强度即时保存。可跟随主模型、固定模型或让主模型按任务选择已启用的模型，未指定时沿用调用方模型。关闭自定义子代理后暂停使用这些配置。
- 专用子代理的名称和作用简介必填。点右上角「保存」生效，退出时可保存或放弃更改。使用其他提供商时，任务内容和工具结果会发给该提供商，主提供商的自定义请求头不会转发。
- 每个子代理可以单独设置思考强度。选「自动」时，主代理通过 `reasoning_effort` 按任务选择强度，未指定时沿用调用方当前强度。手动档位始终优先。None、Low、High、Max 会显式传给模型，部分模型可能拒绝不支持的档位。
- 主代理只读取名称和作用简介来决定委派；用户提示词仅在对应子代理运行时加载。主代理传入的任务说明保持用户消息，不拼入系统提示词。
- 通用和专用子代理可设为 Action、Plan 或交给主代理按任务决定。调用方处于 Plan 时，子代理也使用 Plan。子代理继承工作区、MCP、工具开关、审批模式、并发与取消策略。显式指定的模型不可用时会提示错误。
- 子代理启动的后台 Shell 任务归主会话管理，同一会话的主代理和子代理均可查看、读取输出和终止这些任务。删除会话时终止其后台任务。
- 支持两层嵌套，对话历史独立。任务卡片折叠时显示一行摘要，展开后可查看完整模型名、思考强度、Plan / Action 模式和 Token 用量。
- 并发子代理：设置 → Agent → 子代理可开启并发执行并设置并发数（默认 3，可自行调高，无硬上限）；并发子代理的审批请求会排队，逐次弹出。

## 架构

```
app/                     Android UI 与应用层
  ui/chat                聊天、输入区、审批面板、工具卡片
  ui/onboarding          首次启动引导：提供商、模型、Termux、权限、完成页
  ui/markdown            Markdown 渲染与代码高亮
  ui/settings            设置骨架、路由与功能子页
  ui/files, ui/terminal  文件管理器、编辑器、终端
  ui/drawer              侧栏会话树
  ui/workspace           工作区选择与创建
  data                   设置、加密、SQLite 会话/子代理存储、AgentRunner
  data/workspace         Android SAF 文件系统与工作区工厂
  data/shell             内置 Shell / Termux 实现

agent/                   纯 Kotlin/JVM 库，无 Android 依赖
  llm                    模型协议适配器（SSE、工具调用、思考）
  agent                  Agent Loop、提示词、上下文压缩、Token 估算
  history                历史清洗（Loop 与 UI 共用）
  tool                   工具接口与内置工具
  workspace              VFS 接口与本地文件系统
  shell                  Shell 接口、进程树工具、后台任务
  mcp                    Streamable HTTP 客户端与管理器
  web                    搜索与网页抓取
```

Agent 循环：

1. 构建系统提示词，包括工作区、权限、任务清单、`AGENTS.md` 项目规则与 MCP 状态。
2. 流式调用模型，累积文本、推理与工具调用参数。
3. 无工具调用时结束；有工具调用时逐个审批并执行。
4. 工具结果写回历史并持久化，进入下一轮。
5. 接近上下文窗口时生成摘要并保留最近消息。

## 构建

### 环境

- JDK 17
- Android SDK：Platform 35、Build Tools 36+
- Gradle 8.9 或项目自带 Wrapper
- Android Studio Ladybug 及以上（可选）

### 命令行

```bash
# local.properties
sdk.dir=/path/to/android-sdk

./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

发布构建：

```bash
./gradlew :app:assembleRelease
# 已签名: app/build/outputs/apk/release/app-release.apk
# 未配置签名: app/build/outputs/apk/release/app-release-unsigned.apk
```

签名读取仓库根目录的 `keystore.properties`：

```properties
storeFile=release.jks
storePassword=******
keyAlias=droidagent
keyPassword=******
```

`release.jks` 与 `keystore.properties` 已被 `.gitignore` 忽略。缺少配置时自动构建未签名包，便于 CI。请备份密钥与密码，丢失后无法为已安装用户提供覆盖升级。

WSL 示例：

```powershell
wsl -e bash -lc 'export JAVA_HOME=/path/to/jdk17; \
  cd /path/to/DroidAgent && \
  gradle :app:assembleDebug'
```

### 测试

```bash
./gradlew :agent:test :app:testDebugUnitTest
```

当前测试覆盖：

- Markdown 解析（标题、列表、表格、未闭合代码块）
- 流式工具调用参数累积
- 并行 `task` 工具执行
- Glob 匹配与路径穿越防护
- OpenAI 消息序列化（assistant `content: null`、工具调用）
- 多模态消息解析
- 系统提示词与 Token 估算
- 提供商/模型选择（关闭最后一个、无模型状态、旧模型隔离）
- 文件页格式与大小限制
- `web_fetch` 对非 HTTP/HTTPS 协议的拒绝

## 使用

1. 打开应用，进入“设置 → 模型与 API”：添加提供商（名称、Base URL、API Key），拉取或手动添加至少一个模型，选择当前模型并保持提供商启用。
   - DeepSeek：`https://api.deepseek.com/v1` + `deepseek-flash`
   - OpenAI：`https://api.openai.com/v1` + `gpt-4o`
   - Ollama：`http://<局域网IP>:11434/v1` + 模型名
2. 选择权限模式，首次使用建议“询问”。
3. 点击侧栏工作区行的 `+` 新建会话。垃圾桶可移除没有会话的工作区，并保留其中的文件。默认工作区始终可用。
4. 在输入框描述任务，Agent 会按需调用工具并请求审批。
5. 顶栏文件夹图标查看文件，终端图标执行命令。

### MCP 示例

在“设置 → MCP 服务器”添加：

- 名称：`filesystem`
- URL：`https://your-mcp-server.example.com/mcp`
- 请求头：例如 `Authorization: Bearer xxx`

保存后自动连接，工具以 `mcp_<tool>` 出现（例如 `mcp_filesystem_read_file`）。

## 已知限制

- Android 自带 Shell 为 toybox，`git`、`node`、`python` 等未必存在，可通过 Termux 扩展。
- SAF 目录只有在能映射为本地路径且已授予所有文件权限时才能使用 Shell；文件工具不受影响。
- 图片附件需要模型支持视觉输入。
- 模型接口支持 HTTP 与 HTTPS；使用公网 HTTP 时 API Key 会以明文传输。HTTPS 地址不会自动降级为 HTTP。
- `web_fetch` 可访问本机与内网服务，提示注入可能诱导 Agent 读取工作区数据并外发。
- 聊天中的链接可以触发任意 URI scheme，点击前确认来源。
- 后台长任务受 Android 电池策略限制，建议保持前台运行。
- Termux 需要 `allow-external-apps=true`、共享存储权限与 `RUN_COMMAND` 权限；不满足时回退到内置 Shell。
- 自定义子代理的系统提示词只定义工作方式，不是安全沙箱；需要强制只读时应使用全局只读或 Plan 模式。
- 不同模型的上下文窗口差异仍由全局上下文窗口设置控制；子代理中间消息暂不单独保存为子会话。

## 验证

- 当前自动化测试覆盖数据库升级至 v9、后台对话和完成标记、取消、多种提供商协议、子代理、审批，以及移除工作区时保留文件。
- Android 15 模拟器（1080×1920）完成对话、工具调用、审批、文件写入、Shell、MCP、子代理、附件与网页抓取的端到端测试。
- 本地、共享存储与 SAF 工作区的文件操作和 Shell 可用。
- 冷启动沿用上次工作区；Termux 在共享工作区执行 `echo OK` 返回退出码 0。
- 后台任务 `run_in_background` 与 `job_output(wait=true)` 正常。
- 提供商/模型边界（关闭最后一个提供商、无模型状态、删除全部提供商后重启）与全屏搜索流程已在 Android 模拟器验证。
- 单元测试通过，`lintDebug` 0 errors，`assembleDebug` 与签名 `assembleRelease` 通过。

## 开发与贡献

- [AGENTS.md](AGENTS.md)：开发指南、代码结构、约束与发布流程。
- [SECURITY.md](SECURITY.md)：安全策略、漏洞报告与已知风险。
- [docs/RELEASE_NOTES_v1.5.0.md](docs/RELEASE_NOTES_v1.5.0.md)：v1.5.0 发布说明。
- [docs/RELEASE_NOTES_v1.5.1.md](docs/RELEASE_NOTES_v1.5.1.md)：v1.5.1 发布说明。
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)：第三方许可。

## 上游与致谢

- [deepseek-ai/chat-demo](https://github.com/deepseek-ai/chat-demo)（MIT）：界面与交互参考。
- [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness)（MIT）：Agent 分层、工具调用、MCP 与工作区设计参考。
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）：菜单、输入框与滑块风格参考。
- [AAswordman/Operit](https://github.com/AAswordman/Operit)（LGPL-3.0）：网页搜索/访问工具设计参考；未复制源代码。
- [OkHttp](https://square.github.io/okhttp/)（Apache-2.0）、[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)（Apache-2.0）、[Jsoup](https://jsoup.org/)（MIT）、AndroidX / Jetpack Compose（Apache-2.0）。

DroidAgent 为独立实现，与 DeepSeek 官方无隶属关系。

## 作者

**muzhou07**

- GitHub：<https://github.com/muzhou07>
- 项目主页：<https://github.com/muzhou07/DroidAgent>

## License

[MIT](LICENSE) © 2026 muzhou07
