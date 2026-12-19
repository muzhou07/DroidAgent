# DroidAgent 1.5.1 发布说明 / Release Notes

`1.5.1`（versionCode 12） · Android 8.0+（API 26）

## 本地构建 / Local build

- `app-release.apk` 为 2,478,699 字节，SHA-256 为 `DDFB6A8FAF0DD86CE1D50B04748F0A3B571B317000996A92A999E3B4873C6B12`。
- APK 签名 v2 验证通过，证书 SHA-256 为 `97A45AD36777DFBA542D6A36E79D56849D76CC7229277734D11A86D6F7BDA6F2`，与 v1.5.0 发布记录一致。
- 1.5.1 Release 构建和 release lint 通过。上一轮代码验证中 142 项单测、Debug 构建和 lint 通过，Debug lint 为 0 errors、34 warnings。版本号调整后未重跑单测。

## 中文

### 后台对话

- 支持多个对话同时运行。切换会话后任务继续，侧栏显示运行标志。
- 后台对话完成时显示蓝点，重启应用后保留，打开对应对话后消失。
- 新增前台服务通知，提供退出和屏幕唤醒控制。
- 停止当前对话时，中断当前轮次的模型请求、工具、子代理及本轮启动的后台 Shell 任务。

### 模型与子代理

- 提供商支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages 和 Gemini API，并可在设置中选择。
- 子代理取消 10 分钟总时限。主对话等待子代理期间暂停无响应计时，单次请求与普通工具仍有超时。
- 系统提示词要求多步骤任务及时更新任务清单。实际调用依模型遵循情况而定。

### 可靠性与界面

- 修复会话切换串线、停止未取消请求、MCP 刷新后审批一致性、后台任务归属和审批有效期问题。
- 重新生成失败保留旧回答，入口只显示在最新一轮。快捷设置修改时保留其他配置。
- 失败工具卡默认收起，思考块和工具卡使用统一间距，文件名称与大小的文字间距缩小。

### 兼容性

- 数据库升级到 v9，新增后台完成未读标记，旧会话默认未标记。
- 前台服务使用通知、前台服务及唤醒锁相关权限。后台运行受设备系统策略影响。

## English

### Background conversations

- Run multiple chats concurrently. Background runs continue after switching and show a spinner in the drawer.
- Completed background chats display a blue dot that survives restarts and clears when the chat is opened.
- An ongoing foreground-service notification provides exit and wake-lock controls.
- Stopping a chat cancels its current model request, tools, subagents, and shell jobs started during that turn.

### Models and subagents

- Providers support OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, and Gemini API.
- Subagent runs have no overall 10-minute limit. The parent chat pauses its inactivity timer while waiting. Individual requests and ordinary tools retain their timeouts.
- System instructions ask the model to keep multi-step task lists current. Actual tool use depends on model compliance.

### Reliability and interface

- Fixed conversation switching, request cancellation, MCP approval consistency after refresh, background job ownership, and approval lifetime issues.
- Failed regeneration preserves the previous answer, and regeneration is offered only on the latest turn. Quick settings preserve unrelated configuration.
- Failed tool cards start collapsed, reasoning and tool cards share spacing, and file name and size spacing is reduced.

### Compatibility

- SQLite upgrades to v9 and adds an unread completion flag. Existing sessions default to unread completion cleared.
- The foreground service uses notification, foreground-service, and wake-lock permissions. Background execution remains subject to device policies.
