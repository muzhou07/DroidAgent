package com.muzhou.droidagent.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.ReasoningEffort

/** 思考强度在 UI 中的本地化名称；agent 模块只保留 API 值。 */
@Composable
fun reasoningEffortLabel(effort: ReasoningEffort): String = stringResource(
    when (effort) {
        ReasoningEffort.NONE -> R.string.reasoning_none
        ReasoningEffort.LOW -> R.string.reasoning_low
        ReasoningEffort.HIGH -> R.string.reasoning_high
        ReasoningEffort.MAX -> R.string.reasoning_max
    },
)
