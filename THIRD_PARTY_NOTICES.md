# DroidAgent 第三方许可

本项目以 MIT 许可开源，作者：muzhou07。以下第三方组件/参考项目各自遵循其原始许可：

## 参考与设计来源
| 项目 | 许可 | 用途 |
| --- | --- | --- |
| [deepseek-ai/chat-demo](https://github.com/deepseek-ai/chat-demo) | MIT | 界面视觉、交互、Markdown 展示参考 |
| [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness) | MIT | Agent 架构、工具/MCP/工作区设计参考 |
| [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) | Apache-2.0 | 菜单、输入框、滑块等界面风格参考 |
| [AAswordman/Operit](https://github.com/AAswordman/Operit) | LGPL-3.0 | 网页搜索/访问工具的交互与架构参考；未复制源代码 |
| [termux/termux-app](https://github.com/termux/termux-app) | GPL-3.0-only | 前台保活通知的生命周期、退出与唤醒锁交互参考 |

本项目未直接复制上述项目的源代码；界面、架构与网页工具为 Kotlin/Compose 独立实现。Operit 仅作为设计参考，其 LGPL-3.0 代码未并入本项目。

## 运行时依赖
| 组件 | 许可 |
| --- | --- |
| AndroidX / Jetpack Compose | Apache-2.0 |
| OkHttp / Okio | Apache-2.0 |
| kotlinx.coroutines / kotlinx.serialization | Apache-2.0 |
| Jsoup | MIT |
| AndroidX DocumentFile | Apache-2.0 |
| Material Icons | Apache-2.0 |

完整依赖许可见构建产物与 Gradle 依赖树。

作者：muzhou07 · 仓库：<https://github.com/muzhou07/DroidAgent>
