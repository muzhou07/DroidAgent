# DroidAgent 1.4.2 发布说明 / Release Notes

- 版本 / Version：`1.4.2`（versionCode 9）
- 系统要求 / Requirement：Android 8.0（API 26）及以上
- 发布页 / Releases：<https://github.com/muzhou07/DroidAgent/releases>

---

## 中文

### 安全修复

- **禁止 HTTPS 自动降级 HTTP**：TLS 握手失败、连接重置或超时后不再把 API Key、请求头和对话历史重发到明文 HTTP；需要明文服务时请显式填写 `http://` 地址。
- **密钥保存失败即中止**：提供商、Tavily Key、自定义请求头与 MCP 请求头任一加密失败时，整体保存失败并提示，不再写入半更新状态或空字符串。
- **密文解密失败保护**：解密失败时不再把提供商覆盖为空列表或默认值；设置页与聊天页会提示，旧密文保留。
- **密钥初始化并发修复**：Keystore 密钥创建加锁，避免冷启动并发生成导致密钥被覆盖。
- **符号链接删除修复**：删除工作区内 symlink 时只删除链接本身，不再误删目标；系统文件 Provider 也不再暴露 symlink。
- **Shell 取消与清理**：本地 Shell 取消会终止进程树并关闭 stdin；Termux 临时日志放入 `finally` 清理，日志读取限制大小。
- **Termux 后台任务**：pid/日志/返回码改放到工作区共享目录，`job_kill` 通过 Termux 自己执行 kill，避免跨 UID 失败。

### 改进

- **弹窗统一为 Miuix 风格**：会话重命名/删除、新建文件、工作区创建、MCP 删除等全部改用 `MiuixWindowDialog`，输入框统一使用 `MiuixTextField`。
- **危险操作确认**：`MiuixWindowDialog` 新增 `confirmDanger` 参数；删除会话、删除文件、删除 MCP 服务器等确认按钮使用危险色。
- 会话重命名字段标签改为「会话名称」，不再与弹窗标题重复。
- **设置页保存竞态修复**：等待 DataStore 首次读取完成后再初始化草稿；合并双重防抖，返回时立即落盘。
- **聊天体验**：多附件改为流式换行布局；非紧凑宽度恢复新建会话按钮；修复流式输出自动滚动判定。
- **国际化**：修复 MCP 分组乱码，补齐思考强度、tok/s、终端标题等文案。

### 兼容性

- 数据库版本仍为 `4`，无模式变更；1.4.1 的数据与配置直接沿用。
- 底部 Sheet（审批、用量、工作区）按现有约定仍使用 Material 3，本次未改动。

### 产物与校验

| 产物 | 大小 | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 20,022,624 | `DE295C29BED476CE82D35686F8D592D3AB796B35B7718797512A9123304449A1` |
| `app-release.apk`（已签名） | 2,290,515 | `CB2A5A7574DFD2325ABADE824F87B32479B22AC98B05F1D06BDE279B37C0DC7A` |

- 签名：APK Signature Scheme v2，别名 `droidagent`，RSA 4096
- 证书 SHA-256：`97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### 验证

- `:agent:test`（48 项）、`:app:testDebugUnitTest`（26 项）、`:app:lintDebug`、`:app:assembleDebug`、`:app:assembleRelease` 全部通过。
- 新增安全回归：symlink 删除只删链接、流中断不提交残缺 toolCalls、MCP 加密失败中止保存、Glob `**/` 语义、百分比格式化。
- 模拟器验证：会话重命名、会话删除确认、新建文件弹窗均以 Miuix 弹窗正常显示与操作。

---

## English

### Security fixes

- **No automatic HTTPS-to-HTTP downgrade**: a TLS failure, connection reset, or timeout no longer re-sends the API key, headers, or conversation over plaintext HTTP. Use an explicit `http://` URL when a plaintext local service is intended.
- **Fail-closed secret writes**: provider keys, Tavily key, custom headers, and MCP headers now abort the whole save when encryption fails; no partial update or empty-string secret is written.
- **Decryption failure protection**: a failed decryption no longer overwrites providers with an empty/default value; both Settings and Chat show a warning while the old ciphertext is preserved.
- **Keystore initialization race fixed**: key creation is serialized so concurrent cold-start access cannot replace the key.
- **Symlink deletion fixed**: deleting a workspace symlink removes the link itself, not its target; the system DocumentsProvider no longer exposes symlinks.
- **Shell cancellation and cleanup**: cancelling the built-in shell now kills the process tree and closes stdin; Termux temp logs are cleaned in `finally` and read with a size cap.
- **Termux background jobs**: pid/log/exit-code files move to the shared workspace directory, and `job_kill` runs `kill` through Termux to avoid cross-UID failures.

### Improved

- **Unified Miuix dialogs**: session rename/delete, new file, workspace creation, and MCP deletion now use `MiuixWindowDialog`; inputs use `MiuixTextField`.
- **Danger confirmations**: added `confirmDanger` to `MiuixWindowDialog`; destructive confirm buttons (delete session/file/MCP server) use the danger color.
- The rename field label is now "Session name" instead of repeating the dialog title.
- **Settings save race fixed**: the draft waits for the first DataStore read, double debounce is removed, and edits are flushed when leaving the page.
- **Chat UX**: attachments wrap with a flow layout; the new-session button returns on non-compact widths; streaming auto-scroll uses a bottom-state snapshot.
- **Localization**: fixed the MCP section mojibake and localized reasoning effort, tok/s, and terminal title.

### Compatibility

- Database version remains `4`, no schema change; data and settings from 1.4.1 carry over.
- Bottom sheets (approval, usage, workspace) remain Material 3 by the existing convention; unchanged in this release.

### Artifacts

| Artifact | Size | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 20,022,624 | `DE295C29BED476CE82D35686F8D592D3AB796B35B7718797512A9123304449A1` |
| `app-release.apk` (signed) | 2,290,515 | `CB2A5A7574DFD2325ABADE824F87B32479B22AC98B05F1D06BDE279B37C0DC7A` |

- Signing: APK Signature Scheme v2, alias `droidagent`, RSA 4096
- Certificate SHA-256: `97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### Verification

- `:agent:test` (48 tests), `:app:testDebugUnitTest` (26 tests), `:app:lintDebug`, `:app:assembleDebug`, and `:app:assembleRelease` all pass.
- New security regressions: symlink deletion removes only the link, interrupted streams never commit partial tool calls, MCP encryption failure aborts the save, `**/` glob semantics, and compact percent formatting.
- Emulator checks: session rename, session delete confirmation, and the new-file dialog render and operate as Miuix dialogs.
