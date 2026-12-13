# DroidAgent 1.4.1 发布说明 / Release Notes

- 版本 / Version：`1.4.1`（versionCode 8）
- 系统要求 / Requirement：Android 8.0（API 26）及以上
- 发布页 / Releases：<https://github.com/muzhou07/DroidAgent/releases>

---

## 中文

### 修复

- **部分设备上会话搜索会直接报错**：旧实现使用 SQLite 的 `json_extract`，而部分 Android 系统自带的 SQLite 未启用 JSON1，会抛 `no such function: json_extract`。现在消息落库时写入纯文本 `search_text` 列，搜索改用 `instr`，不再依赖 JSON1。
- **Shell 输出缓冲区并发访问**：`LocalShellExecutor` 的 stdout/stderr 收集从 `StringBuilder` 改为线程安全的 `StringBuffer`；即使超时后 pump 线程仍存活，主线程读取输出也不会发生数据竞争。
- **聊天工具卡片的 job 工具名称**：`job_list`、`job_output`、`job_kill` 现在显示本地化名称、图标与任务 ID 副标题，不再显示英文原始工具名。
- **`delete_file` 图标**：补充专用的删除图标，不再落到默认的 Build 图标。

### 测试

- 新增 `AgentLoopTest`：覆盖无工具调用的正常收尾、工具调用回填、审批拒绝、无用户消息报错。
- 新增 `SessionStoreTest`（Robolectric）：覆盖默认工作区/会话生命周期、消息顺序与搜索、MCP 请求头不以明文落库。
- `agent` 内核新增 `LlmClient` 接口，测试可注入脚本化响应；`AgentLoop` 仍使用同一个真实循环。

### 兼容性

- 数据库版本从 `3` 升到 `4`：新增 `messages.search_text` 列，升级时自动回填历史消息的搜索文本；原有会话、消息、工作区、MCP 配置全部保留。
- 最低支持版本仍为 Android 8.0（API 26）。

### 产物与校验

| 产物 | 大小 | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 19,415,738 | `3CC81402023E40BACB0BD5BB63AEE54FF9D56693162252658ECB81E3AC3F7076` |
| `app-release.apk`（已签名） | 2,309,519 | `912F73618CABE05F7B0B295879C79883A4ABE2B4B9472E577477A1037C117120` |

- 签名：APK Signature Scheme v2，别名 `droidagent`，RSA 4096
- 证书 SHA-256：`97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### 验证

- `:agent:test`（44 项）、`:app:testDebugUnitTest` 通过；`:app:lintDebug` 0 errors。
- `:app:assembleDebug`、`:app:assembleRelease` 成功，Release APK 通过 `apksigner verify`。
- 新增测试直接覆盖本次修复的搜索与核心循环路径。

---

## English

### Fixed

- **Session search crashed on some devices**: the old query used SQLite `json_extract`, which is missing when the system SQLite is built without JSON1 (`no such function: json_extract`). Messages now store a plain-text `search_text` column and search uses `instr`, with no JSON1 dependency.
- **Shell output buffer race**: `LocalShellExecutor` now collects stdout/stderr in a thread-safe `StringBuffer`, so a pump thread that outlives the join timeout cannot race with the main thread reading the output.
- **Job tool cards in chat**: `job_list`, `job_output`, and `job_kill` now show localized names, icons, and job-id subtitles instead of raw English tool names.
- **`delete_file` icon**: uses the dedicated delete icon instead of the default Build icon.

### Tests

- Added `AgentLoopTest`: normal completion, tool-result round trip, denied approval, and missing user message.
- Added `SessionStoreTest` (Robolectric): default workspace/session lifecycle, message ordering and search, and MCP headers never stored as plaintext.
- Added a `LlmClient` interface in the agent kernel so tests can inject scripted responses while exercising the real loop.

### Compatibility

- Database version goes from `3` to `4`: adds `messages.search_text` and backfills historical messages during upgrade. Existing sessions, messages, workspaces, and MCP settings are preserved.
- Minimum supported version remains Android 8.0 (API 26).

### Artifacts

| Artifact | Size | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 19,415,738 | `3CC81402023E40BACB0BD5BB63AEE54FF9D56693162252658ECB81E3AC3F7076` |
| `app-release.apk` (signed) | 2,309,519 | `912F73618CABE05F7B0B295879C79883A4ABE2B4B9472E577477A1037C117120` |

- Signing: APK Signature Scheme v2, alias `droidagent`, RSA 4096
- Certificate SHA-256: `97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### Verification

- `:agent:test` (44 tests) and `:app:testDebugUnitTest` pass; `:app:lintDebug` reports 0 errors.
- `:app:assembleDebug` and `:app:assembleRelease` succeed; the release APK passes `apksigner verify`.
- The new tests cover the fixed search path and the core agent loop directly.
