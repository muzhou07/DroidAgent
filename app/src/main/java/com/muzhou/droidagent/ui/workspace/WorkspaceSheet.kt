package com.muzhou.droidagent.ui.workspace

import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.chat.ChatUiState
import com.muzhou.droidagent.ui.components.MiuixDeleteDialog
import com.muzhou.droidagent.ui.components.MiuixTextField
import com.muzhou.droidagent.ui.components.MiuixWindowDialog
import com.muzhou.droidagent.ui.theme.DsTheme
import com.muzhou.droidagent.ui.workspaceDisplayName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muzhou.droidagent.ui.safeBottomPadding

private enum class CreateKind { LOCAL, EXTERNAL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceSheet(
    state: ChatUiState,
    onDismiss: () -> Unit,
    onCreateLocal: (String) -> Unit,
    onCreateExternal: (String) -> Unit,
    onAddSaf: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val colors = DsTheme.colors
    val context = LocalContext.current
    var createKind by remember { mutableStateOf<CreateKind?>(null) }
    var workspaceToDelete by remember { mutableStateOf<Workspace?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showDeleteError by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val safPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            onAddSaf(uri.toString())
            onDismiss()
        }
    }
    val legacyWritePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) createKind = CreateKind.EXTERNAL
        else notice = context.getString(R.string.ws_permission_needed)
    }

    fun requestExternal() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                createKind = CreateKind.EXTERNAL
            } else {
                notice = context.getString(R.string.ws_all_files)
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                }
            }
        } else {
            legacyWritePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.background,
        contentColor = colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderStrong) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .safeBottomPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(stringResource(R.string.ws_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(R.string.ws_hint),
                fontSize = 11.sp,
                color = colors.textTertiary,
            )
            Spacer(Modifier.size(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 330.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.workspaces.forEach { workspace ->
                    WorkspaceRow(
                        workspace = workspace,
                        selected = workspace.id == state.workspace?.id,
                        onDelete = if (workspace.id == "default") null else ({ workspaceToDelete = workspace }),
                    )
                }
            }
            Spacer(Modifier.size(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AddWorkspaceButton(
                    icon = Icons.Outlined.PhoneAndroid,
                    label = stringResource(R.string.ws_local),
                    modifier = Modifier.weight(1f),
                ) { createKind = CreateKind.LOCAL }
                AddWorkspaceButton(
                    icon = Icons.Outlined.SdCard,
                    label = stringResource(R.string.ws_external),
                    modifier = Modifier.weight(1f),
                    onClick = { requestExternal() },
                )
                AddWorkspaceButton(
                    icon = Icons.Outlined.FolderOpen,
                    label = stringResource(R.string.ws_saf),
                    modifier = Modifier.weight(1f),
                ) { safPicker.launch(null) }
            }
            (notice ?: state.error.takeIf { showDeleteError })?.let {
                Spacer(Modifier.size(10.dp))
                Text(it, fontSize = 11.sp, color = colors.warning)
            }
        }
    }

    workspaceToDelete?.let { workspace ->
        WorkspaceDeleteDialog(
            workspace = workspace,
            onDismissRequest = { workspaceToDelete = null },
            onConfirm = {
                workspaceToDelete = null
                notice = null
                showDeleteError = true
                onDelete(workspace.id)
            },
        )
    }

    createKind?.let { kind ->
        var name by remember(kind) {
            mutableStateOf(
                if (kind == CreateKind.LOCAL) context.getString(R.string.ws_new_local)
                else context.getString(R.string.ws_new_external),
            )
        }
        MiuixWindowDialog(
            title = if (kind == CreateKind.LOCAL) {
                stringResource(R.string.ws_new_local_title)
            } else {
                stringResource(R.string.ws_new_external_title)
            },
            confirmText = stringResource(R.string.ws_create),
            confirmEnabled = name.isNotBlank(),
            onConfirm = {
                if (kind == CreateKind.LOCAL) onCreateLocal(name) else onCreateExternal(name)
                createKind = null
                onDismiss()
            },
            dismissText = stringResource(R.string.action_cancel),
            onDismissRequest = { createKind = null },
        ) {
            MiuixTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.ws_name),
            )
        }
    }
}

@Composable
internal fun WorkspaceDeleteDialog(
    workspace: Workspace,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    MiuixDeleteDialog(
        title = stringResource(R.string.ws_delete),
        message = stringResource(R.string.ws_delete_message, workspaceDisplayName(workspace)),
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
    )
}

@Composable
private fun WorkspaceRow(
    workspace: Workspace,
    selected: Boolean,
    onDelete: (() -> Unit)?,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(if (selected) colors.brandSoft else colors.layer)
            .border(1.dp, if (selected) colors.brand.copy(alpha = 0.4f) else colors.border, RoundedCornerShape(11.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when (workspace.kind) {
                WorkspaceKind.LOCAL -> Icons.Outlined.PhoneAndroid
                WorkspaceKind.EXTERNAL -> Icons.Outlined.SdCard
                WorkspaceKind.SAF -> Icons.Outlined.Folder
            },
            contentDescription = null,
            tint = if (selected) colors.brand else colors.textSecondary,
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = workspaceDisplayName(workspace),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when (workspace.kind) {
                    WorkspaceKind.LOCAL -> stringResource(R.string.ws_local_label, workspace.path.orEmpty())
                    WorkspaceKind.EXTERNAL -> stringResource(R.string.ws_external_label, workspace.path.orEmpty())
                    WorkspaceKind.SAF -> "SAF · ${workspace.uri.orEmpty()}"
                },
                fontSize = 10.sp,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = stringResource(R.string.ws_current),
                tint = colors.brand,
                modifier = Modifier.size(17.dp),
            )
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.ws_delete),
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun AddWorkspaceButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = DsTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .border(1.dp, colors.border, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = colors.brand, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(4.dp))
        Text(label, fontSize = 11.sp, color = colors.textSecondary)
    }
}
