# DroidAgent 开发指南

> 本文件供在本仓库工作的开发者和 AI 编码工具参考。作者：[muzhou07](https://github.com/muzhou07)。

开始新任务时，如果存在 [本地开发笔记](notes/README.md)，先读其索引和当前任务相关的条目。笔记记录开发偏好和交接状态，以当前用户要求和工作区实际状态为准。

## 0. 项目目标与开发格言

> **拒绝多余功能，只做最纯粹的 Android AI Agent。**

DroidAgent 只做一件事：把 AI Agent 以原生 Android 应用的方式做好——读文件、执行命令、抓取网页、调用工具、完成任务。不做平台，不做生态，不堆功能。

任何改动合入前依次回答：

1. 它是否直接提升 Agent 在手机上完成任务的能力或可靠性？
2. 去掉它，核心流程是否仍然完整？如果完整，就不要加。
3. 它是否引入新的常驻服务、后台进程、账号体系或远程依赖？能不加就不加。
4. 它是否能用更少的设置项、更少的入口表达？能合并就合并。
5. 它是否只是“看起来更完整”，而不是“用起来更可靠”？是则拒绝。

保持：原生 Kotlin + Compose、单机优先、本地优先、无遥测；UI 不使用 WebView，WebView 仅作为网页工具的兜底实现。

## 1. 项目事实

- **形态**：原生 Android 应用，Kotlin + Jetpack Compose，不使用 Node、React Native；WebView 仅用于网页搜索/抓取兜底，不用于应用 UI。
- **包名**：`com.muzhou.droidagent`；Debug 变体为 `com.muzhou.droidagent.debug`。
- **版本**：`1.5.1`（versionCode 12）。
- **SDK**：`minSdk 26`、`targetSdk 35`、`compileSdk 35`。
- **工具链**：JDK 17、Gradle 8.9、AGP 8.7.3、Kotlin 2.0.21。
- **模块**：
  - `app/`：Android UI、应用层、设置、会话存储、SAF 工作区与 Shell/Termux 适配层、AgentRunner。
  - `agent/`：纯 Kotlin/JVM 的 Agent 内核（LLM、工具循环、MCP、VFS 接口、Web）。
  - `agent/` 不应反向依赖 `app/`，也不应引入 `android.*` / `androidx.*` 依赖。
- **许可**：MIT。作者与维护者：`muzhou07`。
- **仓库**：<https://github.com/muzhou07/DroidAgent>

## 2. 产品约束

修改代码时需保持以下行为：

1. 会话创建后**工作区不可修改**。
2. 冷启动进入新对话页，并沿用**上次退出前的工作区**；工作区失效时回退 `default`。
3. 输入区保持附件、思考强度切换与“模型与 API”快捷入口。
4. 模型/网络错误以 `note_error` 消息**持久化到会话**，红色左对齐显示，且**不进入模型上下文**。
5. 思考过程默认折叠：当前推理自动展开；用户可同时展开多个，手动展开的块在下一轮或结束后保持。
6. 普通设置项**实时保存**。专用子代理新增和编辑使用右上角保存按钮，未保存退出时用 MiuixWindowDialog 提示保存或放弃，弹窗内按系统返回键继续编辑；设置子页保留左右滑动过渡。
7. 审批语义保持现状：
   - 三种模式：`ASK` / `AUTO` / `READ_ONLY`。
   - `ASK` 下所有 `mutating` 工具逐次弹窗，可勾选“本会话始终允许”（Shell/删除同样适用）。
8. 底部 Sheet 使用 Material 3；弹窗统一使用 `MiuixWindowDialog`（危险操作 `confirmDanger = true`），弹出菜单、输入框、滑块使用 Miuix 风格。
9. 新对话页为默认页；首条消息后由模型生成会话标题。
10. 应用图标为蓝底白色网络节点，保留 Android 13 `monochrome` 主题图标。
11. Plan / Action 模式：Plan 只提供只读工具与规划能力；Action 可执行完整任务。入口位于输入区思考强度左侧。
12. 多语言：界面文案必须放在 `res/values/strings.xml`（英文默认）与 `res/values-zh/strings.xml`（中文），Compose 使用 `stringResource`，不得在 UI 代码中直接写死文案；语言设置位于设置 → 应用 → 语言。
13. 首次启动引导：仅在 `onboarding_done` 未设置且没有可用提供商/模型时展示；包含提供商、模型、Termux（可选）、默认权限与完成页，可跳过。已有配置的旧版本用户不展示；完成后写入 `onboarding_done`，之后不再出现。

## 3. 代码地图

```
agent/src/main/java/com/muzhou/droidagent/agent/
  AgentLoop.kt          工具调用循环、审批入口、上下文压缩、消息提交
  PromptBuilder.kt      系统提示词、项目规则、压缩提示词
  AgentSettings.kt      PermissionMode / ReasoningEffort / 运行参数
  llm/                  Chat Completions、Responses、Anthropic Messages、Gemini 适配器与 SSE
  history/              历史清洗纯函数（sanitize / forRequest）
  tool/                 AgentTool 接口、内置工具、审批数据结构
  workspace/            VFS 接口、本地文件系统
  shell/                ShellExecutor 接口、进程树工具、后台任务
  mcp/                  Streamable HTTP 客户端与管理器
  web/                  Tavily/Bing/DuckDuckGo 搜索、网页抓取、HTML 正文提取、WebBrowser 接口

app/src/main/java/com/muzhou/droidagent/
  data/                 AppContainer、SettingsRepository、SessionStore、AgentRunner
  data/workspace/       SAF 文件系统与工作区工厂（Android 适配）
  data/web/             WebViewBrowser：网页搜索/抓取兜底（Android 适配）
  data/shell/           内置 Shell / Termux 实现（Android 适配）
  ui/chat/              聊天列表、Composer、审批面板、工具卡片、ViewModel
  ui/onboarding/        首次启动引导（提供商、模型、Termux、权限、完成页）
  ui/markdown/          Markdown 解析/渲染、代码高亮
  ui/settings/          设置骨架、页面路由与共享组件
  ui/settings/model|agent|tools|mcp|app|home  各设置子页（按功能拆分）
  ui/drawer/            侧栏会话树
  ui/files|terminal|workspace
  provider/             WorkspaceDocumentsProvider：默认工作区注册到系统文件应用
```

### 关键数据

- DataStore：`droidagent_settings`，包含 `api_key`、`tavily_key`、`extra_headers`、`agent_mode`、`last_workspace_id`、`onboarding_done` 等。
- SQLite：`droidagent.db`，当前 `DB_VERSION = 9`，启用 WAL。后台完成后未查看的标记保存在 `sessions.unread_completion`。
- 表：`sessions`、`messages`、`workspaces`、`mcp_servers`、`subagent_profiles`。
- 密钥：`SecretCrypto` 使用 Android Keystore（AES/GCM，别名 `droidagent_secret_key_v1`），存储格式 `v1:<Base64(IV+密文)>`。

## 4. 关键流程

### 后台保活

- 启动应用且允许通知时，由 `MainActivity` 启动 `KeepAliveService`。前台服务在回到桌面或划掉最近任务后仍保留，通知可打开应用、切换 CPU 唤醒锁或退出。唤醒锁由用户手动开启，退出或服务销毁时释放。
- 通知的「退出」会关闭应用任务并终止本应用管理的后台 Shell 任务。前台服务由用户打开应用时启动，系统停止服务后不自动重启。

### Agent 循环
`ChatViewModel` → `AgentRunner.run()` → `AgentLoop.run()`：

1. 构建系统提示词（工作区、权限、任务清单、项目规则、MCP 状态）。
2. 流式请求模型，累积文本、推理和工具调用参数。
3. 无工具调用则结束；有工具调用则逐个审批并执行。
4. 工具结果写回历史并持久化，进入下一轮。
5. 接近上下文窗口时调用模型生成摘要，保留最近消息。

- 加载会话期间暂缓新发送或重新生成。每个会话可独立运行一轮，切换会话不影响正在进行的请求。流式消息、审批、停止与落库使用本次运行绑定的会话 ID。
- 重新生成按钮只出现在最新一轮的可重试回答上，点击时校验回答 ID。
- 重新生成期间保留旧回答，完整的新回答通过事务替换旧记录。失败或停止时保留旧回答和本次工具调用记录。
- 停止运行会取消本轮模型、工具、子代理和本轮启动的 Shell 后台任务。MCP 客户端关闭请求并向服务端发送取消通知。

### 首次启动引导
- 入口在 `DroidAgentRoot`：`SettingsRepository.onboardingDone` 为 `null` 时等待 DataStore；为 `false` 且 `shouldShowOnboarding()` 为真时显示 `ui/onboarding/OnboardingScreen`。
- `shouldShowOnboarding()` 在已有可用提供商/模型（含旧版单提供商配置）时返回 `false`，保证升级用户不被打扰。
- 五步：欢迎、提供商与模型（可拉取或手填）、Termux（可选）、默认权限、完成页；跳过或完成都会立即写入 `onboarding_done`。
- Tavily Key 不在引导中配置，保留在 设置 → Agent 设置。
- Termux（可选）夹在提供商与权限之间：展示安装状态、RUN_COMMAND 权限状态，提供下载入口、授权按钮、可复制的 `termux-setup-storage` 与 `allow-external-apps` 命令，以及启用开关；状态可手动重新检测。
- 所有新文案同时在 `values/strings.xml` 与 `values-zh/strings.xml` 中维护。

### 自定义子代理

- 自定义子代理总开关 `custom_subagents_enabled` 默认开启。关闭后保留配置并收起管理入口，从下一次请求起仅提供跟随调用方的内置通用子代理，不影响并发设置。
- 主代理按作用简介优先选择匹配的专用子代理。无匹配时省略 `subagent`，使用内置通用子代理。通用模型默认跟随调用方，也可固定或让主模型从已启用模型中按次选择。只有选择模式提供 `general_model` 枚举，省略时跟随调用方。通用模型和思考强度通过 DataStore 即时保存。
- 用户在 设置 → Agent 设置 → 子代理 → 管理自定义子代理 中增删改配置。字段包含名称、作用简介、模型、思考强度、模式和系统提示词。
- 模型留空表示跟随调用方；显式模型从已有 `ModelProvider` 解析，API Key 不复制。显式模型不可用时任务失败，不静默回退主模型。
- 主代理只把名称与作用简介放进 `task` 工具目录；用户系统提示词只在对应子代理运行时进入系统提示词。
- 主代理传入的任务命令保持第一条 `user` 消息，不拼入系统提示词。
- 子代理继承工作区、工具、MCP、审批、并发、嵌套深度与取消策略。通用和专用子代理可固定 Action 或 Plan，也可由调用方通过 `task.mode` 决定。省略时沿用调用方模式。Plan 调用方的子代理也只能以 Plan 运行。自定义提示词不能扩大权限。
- `subagent_profiles` 在数据库 v5 中创建，v6 新增可空的 reasoning_effort 列，v7 新增 enabled 列（默认启用），v8 新增可空的 agent_mode 列（默认由主代理决定）。每个专用子代理可以单独停用，开关即时保存，不覆盖其他字段。已停用项保留在管理页，不能进入工具目录或被调用。「新增子代理」始终在列表顶部，系统提示词不得显示占位文案。思考强度空值表示自动（主代理通过 task.reasoning_effort 选择，未指定时继承调用方当前强度，手动档位优先），none 是显式档位。不要破坏已有会话、工作区和 MCP 数据。

### 审批
- 审批入口在 `AgentLoop.executeTool()`。
- `AgentTool.mutating = true` 的工具在 `ASK` 模式需要审批。
- `ALLOW_SESSION` 按工具名和执行身份记录在内存中。主代理的授权在同一会话内跨轮复用，删除会话或退出应用进程后失效。子代理的授权仅在本次子代理运行中有效。
- 授权复用前仍检查 Plan、只读与工具开关。MCP 工具目录刷新或 Shell 后端切换后，对应工具需要重新审批。
- 审批 UI 在 `ui/chat/ApprovalSheet.kt`，展示命令、参数与 diff。
- 新增写操作必须经过审批层，并设置 `mutating = true`、实现有意义的 `approvalPreview()`。

### 持久化
- 用户消息、助手消息、工具结果、错误提示统一写入 `messages`。
- `note_error` 只用于 UI 展示，构造请求时会被过滤。
- 写消息使用事务；序号通过 `MAX(seq)+1` 计算。
- 冷启动调用 `deleteEmptyDrafts()` 清理空草稿。

### 设置与密钥
- 聊天快捷入口只写入各自的模式或思考强度字段。
- `SettingsRepository.settingsState` 是全局可空的 `StateFlow`，UI 必须先等它非空再初始化草稿；`settings` 是其非空视图。
- API Key / Tavily Key / 自定义请求头 / MCP 请求头必须加密存储。
- 提供商按 `LlmApi` 选择协议，旧配置缺省为 Chat Completions。主代理、子代理、摘要、标题与模型列表共用提供商协议配置。厂商专用的续接数据存入消息 JSON，仅向匹配的提供商、端点和模型回送。
- 加密失败时**不能回退为明文**，并中止本次保存；解密失败时保留旧密文，不得用空值覆盖提供商配置。
- HTTPS 请求失败**不得自动降级为 HTTP**；需要明文服务时必须由用户显式填写 `http://`。

### 工作区与 Shell
- `WorkspaceKind`：`LOCAL`、`EXTERNAL`、`SAF`。
- 删除工作区必须经确认。默认工作区和仍有关联会话的工作区受保护。移除登记时保留磁盘文件。
- 本地 VFS 使用 canonical path 防路径穿越；符号链接不得越界，删除/重命名 symlink 只操作链接本身，递归删除不跟随 symlink。
- Shell：`ShellProvider` 根据工作区选择 `LocalShellExecutor` 或 `TermuxShellExecutor`。
- Termux 需要 `allow-external-apps=true`、`termux-setup-storage`、`RUN_COMMAND` 权限；未满足时返回明确提示，不静默等待。
- 后台任务由 `ShellJobManager` 以主会话 ID 管理。主代理及同会话的子代理通过 `job_list`、`job_output`、`job_kill` 管理这些任务，删除会话时终止其后台任务。停止当前轮次时按运行 ID 取消该轮启动的任务。Termux 从共享工作区读取取消信号并终止对应的命令进程组。

### MCP
- 仅支持 Streamable HTTP（2025-03-26）。
- `McpManager` 负责连接、工具发现与代理。
- 工具调用名仅由 MCP 工具自身名称生成：前缀 `mcp_`，名称转为小写 ASCII 字母、数字、下划线或连字符，其他字符归一为下划线；重名时追加序号，不包含服务器配置名。
- MCP 工具默认视为 `mutating`，除非服务器声明 `readOnlyHint = true`。
- MCP 调用绑定生成工具代理时的连接与工具清单。刷新后，过期代理会拒绝执行，并提示确认连接后发起新请求。

### Web
- `WebTools` 负责搜索与抓取。
- 搜索优先 Tavily；未配置 Key 时回退 Bing 与 DuckDuckGo。
- 长查询不做本地改写：搜索词由模型从对话中提取 2–5 个关键词后自行构造；`prepareQuery()` 只归一化空白，超过 200 字符的段落查询直接报错，要求模型重新提取关键词（提示词与工具描述中已写明）。
- 结果由 `rankHits()` 按 URL 去重并按关键词重合度排序，摘要与正文均有长度上限。
- Bing 对中文句首虚词（如“如何”）排序极差，提示词要求模型把主体词放在查询最前。
- `web_fetch` 支持任意 http(s) 地址，包括本机、内网与保留地址。
- 抓取使用桌面/移动 UA 重试，支持重定向、编码识别与正文提取。

## 5. 修改代码的规则

### 新增工具
1. 实现 `AgentTool`，提供准确的 `name`、`description`、`parameters`。
2. 写操作设置 `mutating = true`。
3. 实现 `summarize()`；有写操作时实现 `approvalPreview()`。
4. 在 `AgentRunner.prepare()` 注册。
5. 处理异常并返回 `ToolResult(isError = true)`，不要抛出未捕获异常。
6. 控制输出大小，建议不超过 6 万字符，避免超出上下文限制。
7. 需要网络、路径或 Shell 能力时，复用现有安全封装。

### 新增设置
1. `AppSettings` 增加字段，`toAgentSettings()` 按需映射。
2. `SettingsRepository` 增加 DataStore key、读取、保存。
3. 敏感值必须走 `SecretCrypto`。
4. `SettingsViewModel.saveSettings()` 自动保存普通设置。专用子代理草稿通过独立的显式保存流程写入 SQLite。
5. 设置页放在对应分组子页，保持 Miuix 输入框/滑块风格。

### 数据库变更
1. 增加 `DB_VERSION`，在 `onUpgrade` 中写兼容迁移。
2. 不要删除用户已有数据；已有列保持可读。
3. 大表查询确认走索引。
4. 写入使用事务。

### UI 约定

- 设置页由页面持有草稿，子项通过 `onChange(draft.copy(...))` 回传变更。开关或折叠行控制的二级设置项在 `SettingsGroup` 内复用 `ui/settings/components/SettingsComponents.kt` 的 `AnimatedSettingsDetails`。将从属分隔线、控件和说明放在同一动画块，开关关闭时立即禁用交互，收起时保留原值。参考 `AgentSettingsPage.kt` 的自定义子代理与并发执行、`ModelSettingsPage.kt` 的高级设置。
- 设置页优先用短标签和输入示例说明用途，避免重复标题、实现细节和常驻说明段落。必要的风险提示紧邻相关控件，按需显示。
- 中文文案，表达简洁，避免空泛描述。
- 错误统一使用会话内红色消息。
- 思考内容默认折叠；当前推理自动展开，允许同时展开多个。
- 相邻的思考卡片与工具调用卡片使用 6dp 间距。工具调用卡片默认折叠，执行失败时可点开查看错误输出。
- 弹窗统一使用 `MiuixWindowDialog`（危险操作 `confirmDanger = true`），弹出菜单使用 `MiuixDropdownMenu`；底部 Sheet 仍使用 Material 3。
- 新弹出菜单使用自定义锚点定位（4–6dp）。
- 保持深/浅色主题颜色来自 `DsTheme.colors`，不要硬编码颜色。
- 修改界面后同步 `docs/screenshots/`。

### 安全约定
- 不记录 API Key、请求头、用户文件内容到日志。
- 不把密钥、`release.jks`、`keystore.properties` 加入 Git。
- 新增网络请求需设置超时与错误处理。
- 新增文件操作必须限制在工作区内，并防止符号链接越界。
- 处理不可信 MCP/网页/模型输出时，保持“内容不可信”的假设。

## 6. 构建、测试与发布

### 本地构建

```bash
./gradlew :app:assembleDebug
# app/build/outputs/apk/debug/app-debug.apk

./gradlew :app:assembleRelease
# 已签名: app/build/outputs/apk/release/app-release.apk
# 未配置签名: app-release-unsigned.apk
```

签名读取仓库根目录 `keystore.properties`（已忽略）：

```properties
storeFile=release.jks
storePassword=******
keyAlias=droidagent
keyPassword=******
```

缺少该文件时自动回退为 unsigned，便于 CI。**不要提交** `release.jks`、`keystore.properties`。

### 测试

```bash
./gradlew :agent:test :app:testDebugUnitTest :app:lintDebug
```

发布前至少确认：

- 单元测试通过
- `lintDebug` 0 errors
- `assembleDebug` 可安装
- `assembleRelease` 可签名并通过 `apksigner verify`
- 关键手工流程：对话、审批、写文件、Shell、MCP、错误冷启动、上次工作区、Termux（如可用）

### 发布检查
1. 更新 `README.md`（英文主文档）与 `README_zh.md`（中文）的功能、限制与测试覆盖。
2. 更新 `SECURITY.md`（安全相关改动）。
3. 更新对应版本的 `docs/RELEASE_NOTES_vX.Y.Z.md`（用户可见改动、产物、签名指纹）。
4. 更新 `THIRD_PARTY_NOTICES.md`（新增依赖/参考项目）。
5. 更新截图（UI 改动）。
6. 确认 `git status` 不包含密钥、APK、日志、数据库。
7. 使用已签名 APK，不要发布 `app-release-unsigned.apk`。

## 7. 常见坑

- **WSL 构建内存**：`~/.wslconfig` 限制 WSL 最多 8GB；仓库 `gradle.properties` 限制 Gradle 3.5GB、Kotlin 守护进程 1.5GB、`workers.max=2`、关闭并行。不要再在命令行用 `-Dorg.gradle.jvmargs` 覆盖这些值，否则可能触发整机内存耗尽。
- **WSL 构建不稳定**：避免 `-Dkotlin.compiler.execution.strategy=in-process`；必要时加 `--no-daemon`。
- **Termux 不执行**：先查 `allow-external-apps=true`、`termux-setup-storage`、RUN_COMMAND 权限。
- **R8**：新增反射/序列化类型时检查 `app/proguard-rules.pro` 与 `agent/consumer-rules.pro`。
- **数据库**：表结构变更通过 migration 完成。
- API Key：新增加解密逻辑时保持存储格式稳定，避免已有数据无法读取。
- **审批语义**：当前“本会话始终允许”对 Shell/删除仍有效；改语义前先确认产品决策。
- 工作区路径：数据库中的外部路径需要校验存在性与边界。
- **网络请求**：设置超时与错误处理，避免长时间卡住。

## 8. 文档同步清单

任何变更完成后，检查是否需要同步：

- `README.md`：英文主文档（功能、构建、测试、限制、用法）
- `README_zh.md`：中文版 README，与英文版保持同步
- `SECURITY.md`：安全设计、已知风险、报告渠道
- `docs/RELEASE_NOTES_v1.5.0.md`：已发布版本说明与产物
- `docs/RELEASE_NOTES_v1.5.1.md`：当前版本说明与产物
- `THIRD_PARTY_NOTICES.md`：依赖与参考项目
- `AGENTS.md`：开发流程、约束、命令
- `docs/screenshots/`：UI 变化
- `LICENSE` / 作者信息：仅在项目归属变化时修改

## 9. 提交与协作

- 不提交构建产物、日志、临时文件、密钥。
- 修改行为时同步测试与文档。
- 安全问题不要公开披露，按 `SECURITY.md` 的渠道报告。
- 作者：`muzhou07` · <https://github.com/muzhou07>
