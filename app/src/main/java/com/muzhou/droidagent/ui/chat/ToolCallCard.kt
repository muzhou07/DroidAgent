package com.muzhou.droidagent.ui.chat

import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.theme.DsTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val PRETTY_JSON = Json { prettyPrint = true }

@Composable
fun ToolCallCard(call: UiToolCall) {
    val colors = DsTheme.colors
    val isSubagent = call.name == "task"
    var expanded by rememberSaveable(call.id) {
        mutableStateOf(!isSubagent && call.status == ToolStatus.ERROR)
    }
    val subagentRun = call.subagentRun
    val subtitle = if (subagentRun != null && !expanded) {
        listOfNotNull(
            subagentRun.mode.label,
            subagentRun.reasoningEffort?.label,
            subagentRun.modelLabel.substringAfterLast(" / "),
        ).joinToString(" · ")
    } else {
        toolSubtitle(call)
    }
    val icon = toolIcon(call.name)
    val borderColor = when (call.status) {
        ToolStatus.ERROR -> colors.danger.copy(alpha = 0.45f)
        ToolStatus.RUNNING -> colors.brand.copy(alpha = 0.35f)
        else -> colors.border
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.layer)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                text = displayName(call.name),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.width(6.dp))
            ToolStatusView(call.status)
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) stringResource(R.string.chat_collapse)
                else stringResource(R.string.chat_expand),
                tint = colors.textTertiary,
                modifier = Modifier
                    .padding(start = 3.dp)
                    .size(16.dp),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (subagentRun != null) {
                    Column {
                        Text(
                            text = stringResource(R.string.chat_subagent_model, subagentRun.modelLabel),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = colors.textSecondary,
                        )
                        val details = listOfNotNull(
                            subagentRun.reasoningEffort?.let {
                                stringResource(R.string.chat_subagent_effort, it.label)
                            },
                            stringResource(R.string.chat_subagent_mode, subagentRun.mode.label),
                            subagentRun.totalTokens.takeIf { it > 0 }?.let {
                                pluralStringResource(R.plurals.chat_subagent_tokens, it, it)
                            },
                        )
                        Text(
                            text = details.joinToString(" · "),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = colors.textSecondary,
                        )
                    }
                } else if (isSubagent && !call.summary.isNullOrBlank()) {
                    Text(
                        text = call.summary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = if (call.status == ToolStatus.ERROR) colors.danger else colors.textSecondary,
                    )
                }
                val prettyArgs = remember(call.arguments) { prettyJson(call.arguments) }
                if (prettyArgs.isNotBlank()) {
                    Label(stringResource(R.string.chat_tool_arguments))
                    CodeBox(prettyArgs, colors.textSecondary)
                }
                if (call.output.isNotBlank()) {
                    Label(
                        if (call.status == ToolStatus.ERROR) stringResource(R.string.chat_tool_error_output)
                        else stringResource(R.string.chat_tool_output),
                    )
                    CodeBox(
                        call.output.take(30_000),
                        if (call.status == ToolStatus.ERROR) colors.danger else colors.textPrimary,
                    )
                } else if (call.status == ToolStatus.RUNNING) {
                    Text(stringResource(R.string.chat_tool_running), fontSize = 12.sp, color = colors.textTertiary)
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = DsTheme.colors.textTertiary,
    )
}

@Composable
private fun CodeBox(text: String, color: Color) {
    val colors = DsTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.codeBackground)
            .padding(10.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        SelectionContainer {
            Text(
                text = text,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = 18.sp,
                color = color,
            )
        }
    }
}

@Composable
private fun ToolStatusView(status: ToolStatus) {
    val colors = DsTheme.colors
    when (status) {
        ToolStatus.RUNNING -> CircularProgressIndicator(
            modifier = Modifier.size(15.dp),
            strokeWidth = 2.dp,
            color = colors.brand,
        )
        ToolStatus.DONE -> Icon(
            Icons.Filled.CheckCircle,
            contentDescription = stringResource(R.string.chat_tool_done),
            tint = colors.success,
            modifier = Modifier.size(16.dp),
        )
        ToolStatus.ERROR -> Icon(
            Icons.Filled.ErrorOutline,
            contentDescription = stringResource(R.string.chat_tool_failed),
            tint = colors.danger,
            modifier = Modifier.size(16.dp),
        )
        ToolStatus.WAITING -> Icon(
            Icons.Outlined.Code,
            contentDescription = stringResource(R.string.chat_tool_waiting),
            tint = colors.textTertiary,
            modifier = Modifier.size(15.dp),
        )
    }
}

private fun prettyJson(raw: String): String {
    if (raw.isBlank()) return ""
    return runCatching {
        val element = AgentJson.json.parseToJsonElement(raw)
        PRETTY_JSON.encodeToString(JsonElement.serializer(), element)
    }.getOrDefault(raw.take(4000))
}

@Composable
private fun displayName(name: String): String = when {
    name.startsWith("mcp_") -> "MCP · " + name.removePrefix("mcp_")
    else -> when (name) {
        "read_file" -> stringResource(R.string.tool_read_file)
        "write_file" -> stringResource(R.string.tool_write_file)
        "edit_file" -> stringResource(R.string.tool_edit_file)
        "list_dir" -> stringResource(R.string.tool_list_dir)
        "glob" -> stringResource(R.string.tool_glob)
        "grep" -> stringResource(R.string.tool_grep)
        "delete_file" -> stringResource(R.string.tool_delete_file)
        "run_shell" -> stringResource(R.string.tool_run_shell)
        "web_search" -> stringResource(R.string.tool_web_search)
        "web_fetch" -> stringResource(R.string.tool_web_fetch)
        "todo_write" -> stringResource(R.string.tool_todo_write)
        "task" -> stringResource(R.string.tool_task)
        "job_list" -> stringResource(R.string.tool_job_list)
        "job_output" -> stringResource(R.string.tool_job_output)
        "job_kill" -> stringResource(R.string.tool_job_kill)
        else -> name
    }
}

private fun toolIcon(name: String): ImageVector = when {
    name.startsWith("mcp_") -> Icons.Outlined.Build
    else -> when (name) {
        "run_shell" -> Icons.Outlined.Terminal
        "read_file" -> Icons.Outlined.Description
        "write_file", "edit_file" -> Icons.Outlined.Edit
        "list_dir", "glob" -> Icons.Outlined.FolderOpen
        "grep" -> Icons.Outlined.Search
        "web_search", "web_fetch" -> Icons.Outlined.Language
        "todo_write" -> Icons.Outlined.Checklist
        "task" -> Icons.Outlined.AccountTree
        "delete_file" -> Icons.Outlined.Delete
        "job_list" -> Icons.Outlined.List
        "job_output" -> Icons.Outlined.Description
        "job_kill" -> Icons.Outlined.Cancel
        else -> Icons.Outlined.Build
    }
}

@Composable
private fun toolSubtitle(call: UiToolCall): String {
    val args = runCatching { AgentJson.parseObjectOrNull(call.arguments) }.getOrNull() ?: return ""
    fun value(key: String): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    return when (call.name) {
        "run_shell" -> value("command")?.replace(Regex("\\s+"), " ")?.take(120).orEmpty()
        "read_file", "write_file", "edit_file", "delete_file", "list_dir" -> value("path")
            ?.let { if (it == ".") stringResource(R.string.chat_workspace_root) else it }
            .orEmpty()
        "glob" -> value("pattern")?.let { "pattern: $it" }.orEmpty()
        "grep" -> value("pattern")?.let { "pattern: $it" }.orEmpty()
        "web_fetch" -> value("url").orEmpty()
        "web_search" -> value("query").orEmpty()
        "task" -> {
            val agent = value("subagent") ?: if (call.subagentRun != null) {
                stringResource(R.string.subagent_general)
            } else {
                null
            }
            listOfNotNull(agent, value("description")).joinToString(" · ")
        }
        "job_output", "job_kill" -> value("id")?.let { "job: $it" }.orEmpty()
        else -> (args["path"] as? JsonPrimitive)?.contentOrNull
            ?: (args["command"] as? JsonPrimitive)?.contentOrNull
            ?: ""
    }
}
