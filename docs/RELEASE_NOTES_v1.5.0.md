# DroidAgent 1.5.0 发布说明 / Release Notes

- `1.5.0` (versionCode 11) · Android 8.0+ (API 26)
- [GitHub Releases](https://github.com/muzhou07/DroidAgent/releases)

删除确认弹窗统一显示对象类型、具体名称和删除后果，确认按钮统一使用红色。[截图](https://github.com/muzhou07/DroidAgent/blob/v1.5.0/docs/screenshots/delete-file.png)

侧栏的工作区加号左侧提供删除入口。确认弹窗显示工作区名称，移除工作区后保留其中的文件。[侧栏入口](https://github.com/muzhou07/DroidAgent/blob/v1.5.0/docs/screenshots/delete-workspace-drawer.png) · [确认弹窗](https://github.com/muzhou07/DroidAgent/blob/v1.5.0/docs/screenshots/delete-workspace.png)

子代理卡片默认单行显示，展开可查看本次调用的完整模型名称、思考强度和 Plan / Action 模式。重新打开会话后仍可查看。[折叠](https://github.com/muzhou07/DroidAgent/blob/v1.5.0/docs/screenshots/subagent-card.png) · [展开](https://github.com/muzhou07/DroidAgent/blob/v1.5.0/docs/screenshots/subagent-card-expanded.png)

修复短回复结束时可能在聊天界面重复显示的问题。

Deletion dialogs use a type-specific title, name the item and explain what will be deleted, and show a red confirmation button.

The workspace deletion dialog names the workspace and confirms that its files will be kept. Subagent cards are one line by default. Expand a card to see the full model name, reasoning effort and Plan / Action mode for that run, including after reopening the conversation.

Short streamed replies now appear once in the chat view when the response completes.

## 自定义子代理

「设置 → Agent 设置 → 子代理」中的「自定义子代理」默认开启。关闭后，从下一次请求起仅使用内置通用子代理，管理入口随开关收起。重新开启后，管理入口滑出，已有配置保留。

「并发执行」下的最大并发数与「管理自定义子代理」使用相同的展开和收起动画。关闭并发执行会保留已设定的上限。

模型高级设置和工具管理提示条也沿用相同动画。子代理编辑页改用简短示例，选择独立模型时在模型下方提示数据发送范围。

通用子代理的模型与思考强度即时保存。模型可跟随主模型、让主模型按任务选择或指定已启用的模型。主代理优先调用匹配的专用子代理，无匹配项时使用通用子代理。

从列表顶部新增专用子代理，最多 20 个。每项可独立启用或停用，停用后保留配置，下一次请求不再委派给它。填写唯一名称和作用简介后点右上角「保存」，退出时可保存或放弃更改。可以补充系统提示词，或从「模型与 API」中选择已启用的模型。主对话继续使用原模型。

- 每个子代理可单独设置思考强度。自动模式下，主代理按任务决定思考强度，未指定时沿用调用方当前强度。也可选 None、Low、High 或 Max，具体支持情况取决于模型。
- 通用和专用子代理都可设为 Action、Plan 或主代理决定。未指定时沿用调用方模式。调用方处于 Plan 时，子代理也使用 Plan。
- 主代理根据名称和简介选择子代理。未指定时使用内置 `general`，默认跟随调用方模型。显式指定的模型不可用时不会自动换用主模型。
- 自定义提示词仅在对应子代理中生效。委派指令作为首条用户消息。工作区、工具开关和审批规则沿用主会话。
- 任务卡片显示子代理、实际模型和 token 用量。子代理的中间消息不会保存为独立会话，所有模型共用上下文窗口设置。
- 选择其他提供商会将任务内容、读取的文件内容和工具结果发送给该提供商。主提供商的自定义请求头不会转发。请勿在提示词中填写密钥。

### 升级

从 1.4.3 直接覆盖安装同签名版本即可。SQLite v4 → v8 新增 `subagent_profiles` 表及索引。已有子代理保留设置，新增的模式字段默认为「主代理决定」。升级保留会话、消息、工作区和 MCP 配置。模型绑定只保存提供商 ID 和模型名。无需新增系统权限。

## Custom subagents

Under **Settings → Agent → Subagents**, **Custom subagents** is on by default. Turn it off to use only the built-in general subagent on subsequent requests. The **Manage profiles** row slides into view when enabled and retracts when disabled. Saved profiles are retained. The parallel execution limit uses the same transition and keeps its value when collapsed.

Advanced model settings and the tool hint use the same transition. The subagent editor uses short examples and shows a data sharing notice beside the selected model.

The main agent uses a matching specialist first. Otherwise the general subagent can follow the caller, use a fixed model or let the main model choose per task. General settings save immediately. For specialists, enter a unique name and purpose, then tap **Save** or choose whether to keep changes on exit. Add specialists at the top of the list. Each switch takes effect on the next request and keeps the saved profile. Up to 20 profiles can have their own instructions and an enabled model from Models & API.

- Each profile can select Auto, None, Low, High or Max. With Auto, the main agent chooses effort per task. If omitted, the caller’s effort carries over. Fixed settings take priority. Supported levels vary by model.
- General and specialized subagents support Action, Plan, or per-task selection by the main agent. A caller in Plan mode delegates in Plan mode.
- The caller selects a delegate by name and purpose. An untargeted task uses the built-in `general` agent. Models default to the caller’s model. An unavailable explicit binding never silently switches models.
- Instructions apply only to the selected agent. The delegated task is its first user message. Workspace, tool switches and approvals carry over.
- Task cards show the agent, model and token usage. Intermediate messages are not separate sessions. The context window setting is shared.
- A different provider receives delegated content, including file contents and tool results. The main provider’s custom headers stay with it. Keep secrets out of profile fields.

### Upgrade

Install over 1.4.3 with the same signing certificate. SQLite v8 adds a profile table and index to v4 databases. Existing profiles retain their settings and default to caller-selected mode. All paths preserve sessions, messages, workspaces and MCP settings. Bindings store provider IDs and model names without copying keys. No new Android permissions are required.

## 构建产物 / Artifacts

| APK | Bytes | SHA-256 |
| --- | ---: | --- |
| `app-debug.apk` (local verification) | 20,157,072 | `B2ECB355B2B2861C8D239E915F41C0A171D74C4FA5A5021B080612F55C500C08` |
| `app-release.apk` (signed) | 2,423,947 | `B512A8D4AA57CA871221326C74FE4A04D3D19C708729A2E12212935BAA283FBB` |

APK Signature Scheme v2 · RSA 4096 · Certificate SHA-256 (unchanged from 1.4.3)

`97:A4:5A:D3:67:77:DF:BA:54:2D:6A:36:E7:9D:56:84:9D:76:CC:72:29:27:77:34:D1:1A:86:D6:F7:BD:A6:F2`

## 验证 / Verification

- 61 Agent and 46 App tests passed, including workspace deletion preserving files, subagent mode selection and migration, metadata persistence, model binding and request header isolation.
- Debug and Release builds passed. `apksigner verify` passed for Release. Debug lint reported 0 errors and 40 warnings.
- Android 15 emulator verified the v7 to v8 upgrade, the sidebar deletion shortcut, and the Action, Plan and caller-selected settings. Live model requests verified both fixed Plan and per-task Plan selection from an Action caller. A short reply after a subagent call displayed once and stayed intact after reopening the conversation.
- Android 15 emulator, Debug upgrade from 1.4.3 through the v5 and v6 previews to v7. Verified per-profile switching and persistence. Existing profiles opened with Auto selected. All five effort settings persisted. The custom subagent switch stayed off across a cold start and re-enabling it preserved the saved profile. SQLite integrity and record counts checked. Verified reserved-name rejection, draft discard, both save paths, editing, confirmed deletion and all three general model modes. The general agent’s model mode and effort survived a cold restart.
- 此前已在 Debug 版实测跨提供商委派，子代理按独立提示词返回测试词，主模型正确转交。本次模型选择、委派和思考强度通过本地测试验证。Before the effort selector was added, a live cross-provider task verified custom instructions, the returned result and the model and token usage shown in the task card.
