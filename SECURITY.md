# 安全策略

DroidAgent 是一个可以读写工作区、执行 Shell 并调用外部 MCP 服务的 Agent 工具。请仅在受信任的设备与工作区中使用。

- 作者 / 维护者：[muzhou07](https://github.com/muzhou07)
- 仓库：<https://github.com/muzhou07/DroidAgent>

## 支持的版本
仅对最新发布版本提供安全修复，当前为 `v1.4.3`。

## 报告漏洞
优先使用 GitHub 私有漏洞报告：

<https://github.com/muzhou07/DroidAgent/security/advisories/new>

请勿在公开 Issue 中披露可利用细节。报告中建议包含：
- 受影响的版本与 Android 版本；
- 复现步骤；
- 影响范围（文件访问、命令执行、MCP、网络请求等）；
- 建议的修复方向（如有）。

## 安全设计说明
- API Key、Tavily Key、自定义请求头与 MCP 请求头使用 Android Keystore（AES/GCM）加密存储；Keystore 不可用时不会回退为明文，保存会整体失败并提示。解密失败时保留旧密文，不会用空值覆盖提供商配置。应用禁用云备份与设备迁移，避免密钥随备份外流。
- 写文件、删除、Shell、MCP 写工具默认需要用户审批；支持只读模式。在“询问”模式下勾选“本会话始终允许”会按工具名放行本会话后续调用，Shell/删除等高风险工具请谨慎勾选。
- 工具路径被限制在工作区根目录内，拒绝 `..` 路径穿越；本地文件系统会解析符号链接并拒绝越界路径。删除/重命名 symlink 时只操作链接本身，递归删除不跟随符号链接。
- WebView 仅用于 `web_search` / `web_fetch` 兜底：只加载 http(s)，不注入 JavaScript bridge，禁用 file/content 访问与混合内容，启用 Safe Browsing，并在每次请求结束后销毁实例。网页内容、搜索查询与页面脚本均视为不可信。
- `web_fetch` 支持任意 http(s) 地址，包括本机、内网与保留地址。
- 模型接口支持 HTTP 与 HTTPS；HTTP 不提供传输加密。HTTPS 请求失败时不会自动降级为 HTTP，必须由用户显式配置 `http://` 地址。
- MCP 请求头与 URL 由用户配置，请只添加可信服务器。
- 默认工作区通过 `WorkspaceDocumentsProvider` 注册到系统文件应用，受 `android.permission.MANAGE_DOCUMENTS` 签名权限保护，仅暴露 `filesDir/workspaces/default`，不会暴露其他应用数据或工作区。

## 已知风险
- 自动执行模式会跳过审批，请仅在沙箱或可恢复的工作区中使用。
- Termux Shell 与共享存储工作区可访问工作区之外的文件系统路径，需由用户自行承担风险。
- MCP 服务器可能返回恶意内容；模型输出与工具结果均不可信。提示注入可能诱导 Agent 读取工作区文件并通过 `web_fetch` / `web_search` 外发，处理不可信仓库时请使用只读模式或断网环境。
- `web_fetch` 可访问本机与内网服务；仅在可信环境中使用。
- 聊天中的链接可以触发任意 URI scheme，点击前确认来源。
- 会话记录、附件与工作区文件保存在应用私有目录，但 SQLite 数据库未做整库加密；设备被 root 或调试备份被导出时可能被读取。
- 使用 HTTP 模型接口时，API Key 与请求内容不经过 TLS 加密。
