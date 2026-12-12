package com.muzhou.droidagent.ui.settings.mcp

import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.mcp.McpServerConfig
import com.muzhou.droidagent.agent.mcp.McpServerState
import com.muzhou.droidagent.ui.components.MiuixWindowDialog
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.theme.DsTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muzhou.droidagent.ui.settings.components.SectionLabel
import com.muzhou.droidagent.ui.settings.components.SettingsField
import com.muzhou.droidagent.ui.settings.components.SettingsGroup
import com.muzhou.droidagent.ui.settings.components.headersToText
import com.muzhou.droidagent.ui.settings.components.textToHeaders

@Composable
internal fun McpSettingsPage(
    servers: List<McpServerConfig>,
    states: List<McpServerState>,
    onReconnect: () -> Unit,
    onToggle: (McpServerConfig, Boolean) -> Unit,
    onEdit: (McpServerConfig) -> Unit,
    onDelete: (McpServerConfig) -> Unit,
    onAdd: () -> Unit,
) {
    val colors = DsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .safeBottomPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
    ) {
        SectionLabel(stringResource(R.string.section_servers))
        SettingsGroup(padding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.mcp_enabled_streamable, servers.count { it.enabled }),
                    fontSize = 11.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onReconnect, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.reconnect), fontSize = 11.sp)
                }
            }
            if (servers.isEmpty()) {
                Text(
                    stringResource(R.string.no_mcp_servers),
                    fontSize = 11.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            servers.forEach { server ->
                Spacer(Modifier.height(6.dp))
                McpServerRow(
                    server = server,
                    state = states.firstOrNull { it.config.id == server.id },
                    onToggle = { onToggle(server, it) },
                    onEdit = { onEdit(server) },
                    onDelete = { onDelete(server) },
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .border(1.dp, colors.border, RoundedCornerShape(9.dp))
                    .clickable(onClick = onAdd)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.brand, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_mcp_server), fontSize = 12.sp, color = colors.brand)
            }
        }
    }
}


@Composable
private fun McpServerRow(
    server: McpServerConfig,
    state: McpServerState?,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DsTheme.colors
    val statusColor = when {
        !server.enabled -> colors.textTertiary
        state?.connected == true -> colors.success
        state?.error != null -> colors.danger
        else -> colors.warning
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.card)
            .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(statusColor),
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(server.name, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1)
            Text(
                text = when {
                    !server.enabled -> stringResource(R.string.mcp_status_disabled)
                    state?.connected == true -> stringResource(
                        R.string.mcp_status_connected,
                        state.tools.size,
                        server.url,
                    )
                    state?.error != null -> stringResource(R.string.mcp_status_error, state.error.orEmpty())
                    else -> stringResource(R.string.mcp_status_connecting, server.url)
                },
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = if (state?.error != null && server.enabled) colors.danger else colors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
            Icon(
                Icons.Outlined.Edit,
                contentDescription = stringResource(R.string.action_edit),
                tint = colors.textTertiary,
                modifier = Modifier.size(15.dp),
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
            Icon(
                Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.action_delete),
                tint = colors.textTertiary,
                modifier = Modifier.size(15.dp),
            )
        }
        Switch(
            checked = server.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(end = 4.dp),
        )
    }
}

@Composable
internal fun McpEditDialog(
    existing: McpServerConfig?,
    onDismiss: () -> Unit,
    onSave: (McpServerConfig) -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.url ?: "") }
    var headers by remember { mutableStateOf(existing?.headers?.let(::headersToText).orEmpty()) }
    val enabled = existing?.enabled ?: true
    var error by remember { mutableStateOf<String?>(null) }
    val colors = DsTheme.colors
    val nameUrlEmpty = stringResource(R.string.mcp_name_url_empty)
    val urlScheme = stringResource(R.string.mcp_url_scheme)

    fun save() {
        val trimmedUrl = url.trim()
        if (name.isBlank() || trimmedUrl.isBlank()) {
            error = nameUrlEmpty
            return
        }
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            error = urlScheme
            return
        }
        onSave(
            McpServerConfig(
                id = existing?.id ?: "mcp_" + java.util.UUID.randomUUID().toString().take(8),
                name = name.trim(),
                url = trimmedUrl,
                headers = textToHeaders(headers),
                enabled = enabled,
                transport = "http",
            ),
        )
    }

    MiuixWindowDialog(
        title = stringResource(if (existing == null) R.string.add_mcp_title else R.string.edit_mcp_title),
        onDismissRequest = onDismiss,
        dismissText = stringResource(R.string.action_cancel),
        confirmText = stringResource(R.string.action_save),
        onConfirm = { save() },
    ) {
        SettingsField(stringResource(R.string.name_label), name, { name = it }, placeholder = "GitHub MCP")
        SettingsField(
            stringResource(R.string.server_url),
            url,
            { url = it },
            placeholder = "https://example.com/mcp",
            keyboardType = KeyboardType.Uri,
        )
        SettingsField(
            stringResource(R.string.headers_label),
            headers,
            { headers = it },
            placeholder = "Authorization: Bearer …",
            minLines = 3,
        )
        error?.let {
            Spacer(Modifier.size(6.dp))
            Text(it, fontSize = 11.sp, color = colors.danger)
        }
    }
}



@Composable
internal fun McpDeleteDialog(
    server: McpServerConfig,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = DsTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_mcp_title)) },
        text = { Text(stringResource(R.string.delete_mcp_message, server.name)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_delete), color = colors.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
