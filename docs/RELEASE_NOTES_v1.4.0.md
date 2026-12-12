# DroidAgent 1.4.0 发布说明 / Release Notes

- 版本 / Version：`1.4.0`（versionCode 7）
- 系统要求 / Requirement：Android 8.0（API 26）及以上
- 发布页 / Releases：<https://github.com/muzhou07/DroidAgent/releases>

---

## 中文

### 新增

- **首次启动引导**：欢迎页展示「本地优先、原生 Android、模型自由切换、执行真实任务」四个卖点；随后依次配置提供商与模型、Termux（可选）、默认工具权限，最后是完成页。可以随时跳过，已有可用配置的用户不会看到。
- **Termux 配置引导**：展示 Termux 安装状态与 `RUN_COMMAND` 权限状态，提供下载入口、授权按钮、可复制的 `termux-setup-storage` 与 `allow-external-apps=true` 命令，以及「启用 Termux Shell」开关。
- **完成页**：进入对话前汇总模型、工具权限与 Termux 状态。

### 改进

- **网页搜索准确度**：搜索词由模型从对话中提取关键词后自行构造；段落级长查询会被拒绝并要求重试。结果按关键词重合度去重排序，标题与摘要都有长度上限，减少长网页正文对上下文的污染。
- **设置页结构**：设置页按功能拆分为 `model / agent / tools / mcp / app / home` 子包，主文件只保留骨架与路由；界面行为不变。
- **Agent 内核**：`agent/` 改为纯 Kotlin/JVM 模块，SAF 工作区、内置 Shell、Termux 实现移到 `app/data`；VFS、历史清洗等可在普通 JVM 上直接测试。

### 修复

- 修复全新安装或清空数据后被误判为「已配置」、欢迎页不显示的问题；不再凭空生成 DeepSeek 提供商。
- 修复引导页最后一步进度点位置跳动：隐藏「稍后配置」时仍保留占位。
- 修复手动添加模型输入框与「添加」按钮不对齐。
- 修正文案中过度承诺的说法，例如去掉「任意兼容接口」「完整 Linux 环境」。

### 兼容性

- 数据库结构未变（`DB_VERSION = 3`），最低支持 Android 8.0（API 26）。
- 配置格式不变：已有提供商、模型、会话、工作区可直接沿用。
- 仅开发者可见变化：`agent` 单测任务由 `:agent:testDebugUnitTest` 改为 `:agent:test`。

### 产物与校验

| 产物 | 大小 | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 19,399,354 | `A6CB9FA0BEFA1B6AC394E5AEB04C270B45EFEF83EC8637DFF1CACA0AEB7A7E29` |
| `app-release.apk`（已签名） | 2,309,519 | `51E7D489F886764001B6C10B6373BE1A6A3FB30818F65C73BF0E2FC7AAF0C6F3` |

- 签名：APK Signature Scheme v2，别名 `droidagent`，RSA 4096
- 证书 SHA-256：`97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### 验证

- `:agent:test`（历史清洗、文件系统、工具策略、并行调用、MCP、Web 等 40 项）与 `:app:testDebugUnitTest` 通过，`lintDebug` 0 errors。
- `:app:assembleDebug`、`:app:assembleRelease` 构建成功，Release APK 通过 `apksigner verify`。
- 模拟器验证：完整走完 5 步引导、Termux 页状态与复制命令、设置各子页、终端执行 `pwd`、文件页打开默认工作区。
- 截图更新：`docs/screenshots/onboarding.png`、`onboarding-model.png`、`onboarding-termux.png`、`onboarding-permission.png`、`onboarding-done.png`。

---

## English

### Added

- **First-launch onboarding**: a welcome page with four selling points (local-first, native Android, model freedom, real task execution), followed by provider and model setup, optional Termux configuration, the default tool permission mode, and a completion summary. It can be skipped, and existing configured installs never see it.
- **Termux guide**: shows whether Termux is installed and whether `RUN_COMMAND` is granted, with a download link, a grant button, copyable `termux-setup-storage` / `allow-external-apps=true` commands, and a "Use Termux shell" switch.
- **Completion page**: summarizes the model, tool permission mode, and Termux status before entering the chat.

### Improved

- **Web search accuracy**: the model extracts keywords from the conversation and composes the query itself; paragraph-length queries are rejected and must be retried shorter. Results are deduplicated and ranked by keyword overlap, with capped titles and snippets so long pages no longer flood the context.
- **Settings structure**: settings pages are split into `model / agent / tools / mcp / app / home` sub-packages, leaving the main file as the scaffold and router. No UI behavior change.
- **Agent kernel**: `agent/` is now a pure Kotlin/JVM module; SAF workspaces, the built-in shell, and Termux moved to `app/data`. The VFS and history sanitizer can be tested on a plain JVM.

### Fixed

- Fixed fresh installs or cleared data being treated as configured, which hid the welcome page; no phantom DeepSeek provider is created anymore.
- Fixed the progress indicator shifting on the last onboarding step; the hidden skip button still reserves space.
- Fixed the manual model input and "Add" button alignment.
- Removed overclaiming copy such as "any compatible API" and "full Linux environment".

### Compatibility

- Database schema is unchanged (`DB_VERSION = 3`); Android 8.0 (API 26) remains the minimum.
- Configuration format is unchanged: existing providers, models, sessions, and workspaces keep working.
- Developer-only change: the agent unit-test task is now `:agent:test` instead of `:agent:testDebugUnitTest`.

### Artifacts

| Artifact | Size | SHA-256 |
| --- | --- | --- |
| `app-debug.apk` | 19,399,354 | `A6CB9FA0BEFA1B6AC394E5AEB04C270B45EFEF83EC8637DFF1CACA0AEB7A7E29` |
| `app-release.apk` (signed) | 2,309,519 | `51E7D489F886764001B6C10B6373BE1A6A3FB30818F65C73BF0E2FC7AAF0C6F3` |

- Signing: APK Signature Scheme v2, alias `droidagent`, RSA 4096
- Certificate SHA-256: `97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

### Verification

- `:agent:test` (40 tests covering history sanitizer, file system, tool policy, parallel calls, MCP, web) and `:app:testDebugUnitTest` pass; `lintDebug` reports 0 errors.
- `:app:assembleDebug` and `:app:assembleRelease` succeed; the release APK passes `apksigner verify`.
- Emulator checks: the full five-step onboarding, Termux status and command copying, every settings sub-page, a terminal `pwd`, and the files page on the default workspace.
- Screenshots added: `docs/screenshots/onboarding.png`, `onboarding-model.png`, `onboarding-termux.png`, `onboarding-permission.png`, `onboarding-done.png`.
