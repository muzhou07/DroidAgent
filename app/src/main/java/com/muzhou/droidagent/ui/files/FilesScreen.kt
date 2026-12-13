package com.muzhou.droidagent.ui.files

import com.muzhou.droidagent.agent.workspace.FsEntry
import com.muzhou.droidagent.agent.workspace.VfsException
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import com.muzhou.droidagent.agent.util.formatBytes
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.components.CircleBackButton
import com.muzhou.droidagent.ui.components.CircleNavButton
import com.muzhou.droidagent.ui.components.MiuixTextField
import com.muzhou.droidagent.ui.components.MiuixWindowDialog
import com.muzhou.droidagent.ui.theme.DsTheme
import com.muzhou.droidagent.ui.workspaceDisplayName
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.muzhou.droidagent.ui.safeBottomInset
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.safeTopPadding

@Composable
fun FilesScreen(
    workspace: Workspace,
    onBack: () -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val colors = DsTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vfs = remember(workspace.id, workspace.uri, workspace.path) {
        runCatching { WorkspaceFactory.create(context, workspace) }.getOrNull()
    }
    var path by remember(workspace.id) { mutableStateOf(".") }
    var entries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<FsEntry?>(null) }
    var unsupportedFile by remember { mutableStateOf<FsEntry?>(null) }
    var newFileName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vfs, path, refresh) {
        loading = true
        error = null
        try {
            entries = vfs?.list(path) ?: emptyList()
        } catch (e: Exception) {
            entries = emptyList()
            error = e.message
        } finally {
            loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeTopPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircleNavButton(
                    icon = if (path == ".") Icons.AutoMirrored.Outlined.ArrowBack
                    else Icons.Outlined.ArrowUpward,
                    contentDescription = if (path == ".") stringResource(R.string.files_back)
                    else stringResource(R.string.files_up),
                    onClick = {
                        if (path == ".") onBack()
                        else path = path.substringBeforeLast('/', ".")
                    },
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = workspaceDisplayName(workspace),
                    fontSize = 15.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = if (path == ".") "/" else "/$path",
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { newFileName = "" }) {
                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.files_new), tint = colors.textSecondary)
            }
            IconButton(onClick = { refresh++ }) {
                Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.files_refresh), tint = colors.textSecondary)
            }
        }
        if (error != null) {
            Text(
                text = error.orEmpty(),
                fontSize = 12.sp,
                color = colors.danger,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.brand)
            }
        } else if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.files_empty), fontSize = 13.sp, color = colors.textTertiary)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 6.dp,
                    bottom = 6.dp + safeBottomInset(),
                ),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(entries, key = { it.relPath }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(colors.layer)
                            .clickable {
                                when {
                                    entry.isDirectory -> path = entry.relPath
                                    isEditableTextFile(entry.name, entry.size) -> onOpenFile(entry.relPath)
                                    else -> unsupportedFile = entry
                                }
                            }
                            .padding(start = 10.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                            contentDescription = null,
                            tint = if (entry.isDirectory) colors.warning else colors.textSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                fontSize = 13.sp,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!entry.isDirectory) {
                                Text(
                                    formatBytes(entry.size),
                                    fontSize = 9.5.sp,
                                    color = colors.textTertiary,
                                )
                            }
                        }
                        IconButton(onClick = { deleteTarget = entry }, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = colors.textTertiary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        MiuixWindowDialog(
            title = stringResource(R.string.files_delete_title, target.name),
            confirmText = stringResource(R.string.action_delete),
            confirmDanger = true,
            onConfirm = {
                scope.launch {
                    try {
                        vfs?.delete(target.relPath, recursive = true)
                        error = null
                    } catch (e: Exception) {
                        error = e.message
                    }
                    deleteTarget = null
                    refresh++
                }
            },
            dismissText = stringResource(R.string.action_cancel),
            onDismissRequest = { deleteTarget = null },
        ) {
            Text(
                stringResource(
                    if (target.isDirectory) R.string.files_delete_dir_msg
                    else R.string.files_delete_file_msg,
                ),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.textSecondary,
            )
        }
    }

    newFileName?.let { current ->
        var name by remember { mutableStateOf(current) }
        MiuixWindowDialog(
            title = stringResource(R.string.files_new),
            confirmText = stringResource(R.string.files_create),
            confirmEnabled = name.isNotBlank(),
            onConfirm = {
                val fileName = name.trim()
                if (fileName.isNotEmpty()) {
                    val rel = if (path == ".") fileName else "$path/$fileName"
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { vfs?.writeText(rel, "") }
                            error = null
                        } catch (e: Exception) {
                            error = e.message
                        }
                        newFileName = null
                        refresh++
                    }
                }
            },
            dismissText = stringResource(R.string.action_cancel),
            onDismissRequest = { newFileName = null },
        ) {
            MiuixTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.files_file_name),
                placeholder = stringResource(R.string.files_name_placeholder),
            )
        }
    }

    unsupportedFile?.let { file ->
        MiuixWindowDialog(
            title = stringResource(R.string.files_unsupported_title),
            confirmText = stringResource(R.string.action_done),
            onConfirm = { unsupportedFile = null },
            onDismissRequest = { unsupportedFile = null },
        ) {
            Text(
                stringResource(R.string.files_unsupported_message, file.name),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
fun FileEditorScreen(
    workspace: Workspace,
    path: String,
    onBack: () -> Unit,
) {
    val colors = DsTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vfs = remember(workspace.id, workspace.uri, workspace.path) {
        runCatching { WorkspaceFactory.create(context, workspace) }.getOrNull()
    }
    var content by remember(path) { mutableStateOf("") }
    var original by remember(path) { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedAt by remember { mutableStateOf<Long?>(null) }
    var saving by remember { mutableStateOf(false) }
    val dirty = content != original
    val lineCount = remember(content) { content.lines().size }
    val contentSize = remember(content) { content.toByteArray().size.toLong() }

    LaunchedEffect(vfs, path) {
        loading = true
        val fileName = path.substringAfterLast('/')
        try {
            if (!isEditableTextName(fileName)) {
                error = context.getString(R.string.files_unsupported_message, fileName)
            } else {
                val text = vfs?.readText(path, MAX_EDITABLE_FILE_BYTES.toInt()) ?: ""
                content = text
                original = text
            }
        } catch (e: VfsException) {
            error = if (e.message?.contains("too large", ignoreCase = true) == true) {
                context.getString(R.string.files_unsupported_message, fileName)
            } else {
                e.message
            }
        } catch (e: Exception) {
            error = e.message
        } finally {
            loading = false
        }
    }

    fun save() {
        if (saving) return
        saving = true
        scope.launch {
            try {
                vfs?.writeText(path, content)
                original = content
                savedAt = System.currentTimeMillis()
                error = null
            } catch (e: Exception) {
                error = e.message
            } finally {
                saving = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeTopPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircleBackButton(onClick = onBack)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = path.substringAfterLast('/'),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
                Text(
                    text = path.substringBeforeLast('/', "").let {
                        if (it.isEmpty()) stringResource(R.string.chat_workspace_root) else "/$it"
                    } + if (dirty) stringResource(R.string.files_unsaved)
                    else if (savedAt != null) stringResource(R.string.files_saved) else "",
                    fontSize = 10.sp,
                    color = if (dirty) colors.warning else colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { save() }, enabled = dirty && !saving) {
                Text(
                    if (saving) stringResource(R.string.files_saving)
                    else stringResource(R.string.files_save),
                    color = if (dirty) colors.brand else colors.textTertiary,
                )
            }
        }
        if (error != null) {
            Text(
                text = error.orEmpty(),
                color = colors.danger,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.brand)
            }
        } else {
            androidx.compose.foundation.text.BasicTextField(
                value = content,
                onValueChange = { content = it },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 13.sp,
                    color = colors.textPrimary,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.brand),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeBottomPadding()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(
                    stringResource(
                        R.string.files_lines,
                        lineCount,
                        formatBytes(contentSize),
                    ),
                    fontSize = 10.sp,
                    color = colors.textTertiary,
                )
            }
        }
    }
}
