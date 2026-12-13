package com.muzhou.droidagent.ui

import androidx.compose.runtime.Composable
import com.muzhou.droidagent.agent.ReasoningEffort

/**
 * 思考强度始终使用英文标签（None / Low / High / Max），
 * 不随界面语言切换，避免中英文混排时长度和含义不一致。
 */
@Composable
fun reasoningEffortLabel(effort: ReasoningEffort): String = effort.label
