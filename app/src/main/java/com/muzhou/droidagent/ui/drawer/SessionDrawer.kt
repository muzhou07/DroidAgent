package com.muzhou.droidagent.ui.drawer

import com.muzhou.droidagent.ui.workspace.WorkspaceDeleteDialog

import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.data.Session
import com.muzhou.droidagent.data.isDefaultSessionTitle
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.chat.ChatUiState
import com.muzhou.droidagent.ui.components.CircleBackButton
import com.muzhou.droidagent.ui.components.MiuixDropdownMenu
import com.muzhou.droidagent.ui.components.MiuixTextField
import com.muzhou.droidagent.ui.components.MiuixDeleteDialog
import com.muzhou.droidagent.ui.components.MiuixWindowDialog
import com.muzhou.droidagent.ui.components.MiuixMenuItem
import com.muzhou.droidagent.ui.components.MiuixMenuPlacement
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.safeTopPadding
import com.muzhou.droidagent.ui.theme.DsTheme
import com.muzhou.droidagent.ui.workspaceDisplayName
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class WorkspaceGroup(
    val workspace: Workspace,
    val sessions: List<Session>,
)

@Composable
fun SessionDrawer(
    state: ChatUiState,
    panelProgress: () -> Float,
    onClose: () -> Unit,
    onNewSession: () -> Unit,
    onNewSessionInWorkspace: (String) -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    onManageWorkspaces: () -> Unit,
    onOpenSearch: () -> Unit,
    onExitSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    val colors = DsTheme.colors
    val minWidthPx = with(LocalDensity.current) { 304.dp.roundToPx() }
    var renameTarget by remember { mutableStateOf<Session?>(null) }
    var deleteTarget by remember { mutableStateOf<Session?>(null) }
    var workspaceToDelete by remember { mutableStateOf<Workspace?>(null) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(state.workspace?.id) {
        state.workspace?.id?.let { expanded.putIfAbsent(it, true) }
    }

    val groups = remember(state.sessions, state.workspaces, state.workspace?.id) {
        state.workspaces
            .sortedWith(
                compareByDescending<Workspace> { it.id == state.workspace?.id }
                    .thenBy { it.createdAt },
            )
            .map { workspace ->
                WorkspaceGroup(
                    workspace,
                    state.sessions
                        .filter { it.workspaceId == workspace.id }
                        .sortedByDescending { it.updatedAt },
                )
            }
    }

    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxHeight()
            // 搜索时侧栏宽度 304dp → 全屏；在测量阶段读取进度，避免整页重组。
            .layout { measurable, constraints ->
                val progress = panelProgress().coerceIn(0f, 1f)
                val maxWidth = constraints.maxWidth.coerceAtLeast(minWidthPx)
                val width = (minWidthPx + (maxWidth - minWidthPx) * progress).roundToInt()
                val placeable = measurable.measure(
                    constraints.copy(minWidth = width, maxWidth = width),
                )
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            },
        drawerContainerColor = colors.sidebar,
        drawerContentColor = colors.textPrimary,
        drawerShape = RoundedCornerShape(0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .safeTopPadding()
                .safeBottomPadding(),
        ) {
            SearchBar(
                progress = panelProgress,
                onOpenSearch = onOpenSearch,
                onExitSearch = onExitSearch,
            )
            OutlinedButton(
                onClick = {
                    onNewSession()
                    onClose()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .padding(horizontal = 12.dp),
                shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colors.background,
                    contentColor = colors.textPrimary,
                ),
                border = BorderStroke(1.dp, colors.borderStrong),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.drawer_new_session), fontSize = 13.sp)
            }
            Spacer(Modifier.size(10.dp))
            WorkspaceSectionHeader(
                onManageWorkspaces = {
                    onManageWorkspaces()
                    onClose()
                },
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 8.dp,
                    end = 8.dp,
                    top = 2.dp,
                    bottom = 8.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                if (groups.isEmpty()) {
                    item("empty") {
                        Text(
                            text = stringResource(R.string.drawer_no_sessions),
                            fontSize = 11.sp,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                groups.forEach { group ->
                    item(key = "ws_${group.workspace.id}") {
                        Column {
                            WorkspaceRow(
                                workspace = group.workspace,
                                active = group.workspace.id == state.workspace?.id,
                                expanded = expanded[group.workspace.id] ?: true,
                                onDelete = if (group.workspace.id == "default") null else ({
                                    workspaceToDelete = group.workspace
                                }),
                                onNewSession = {
                                    onNewSessionInWorkspace(group.workspace.id)
                                    onClose()
                                },
                                onToggle = {
                                    expanded[group.workspace.id] = !(expanded[group.workspace.id] ?: true)
                                },
                            )
                            Spacer(Modifier.height(7.dp))
                        }
                    }
                    if (expanded[group.workspace.id] ?: true) {
                        if (group.sessions.isEmpty()) {
                            item(key = "empty_${group.workspace.id}") {
                                Text(
                                    text = stringResource(R.string.drawer_no_sessions),
                                    fontSize = 11.sp,
                                    color = colors.textTertiary,
                                    modifier = Modifier.padding(start = 44.dp, top = 4.dp, bottom = 6.dp),
                                )
                            }
                        } else {
                            items(group.sessions, key = { "s_${it.id}" }) { session ->
                                Box(Modifier.animateItem()) {
                                    SessionRow(
                                        session = session,
                                        selected = session.id == state.session?.id,
                                        running = session.id in state.runningSessionIds,
                                        unreadCompletion = session.id in state.unreadCompletedSessionIds,
                                        onClick = {
                                            onSelectSession(session.id)
                                            onClose()
                                        },
                                        onRename = { renameTarget = session },
                                        onDelete = { deleteTarget = session },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.divider),
            )
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                DrawerAction(
                    icon = if (colors.dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                    label = if (colors.dark) stringResource(R.string.drawer_light_mode)
                    else stringResource(R.string.drawer_dark_mode),
                    onClick = onToggleTheme,
                )
                DrawerAction(
                    icon = Icons.Outlined.Settings,
                    label = stringResource(R.string.drawer_settings),
                    onClick = {
                        onOpenSettings()
                        onClose()
                    },
                )
            }
        }
    }

    renameTarget?.let { target ->
        var value by remember(target.id) { mutableStateOf(target.title) }
        MiuixWindowDialog(
            title = stringResource(R.string.drawer_rename_title),
            confirmText = stringResource(R.string.action_save),
            confirmEnabled = value.isNotBlank(),
            onConfirm = {
                onRenameSession(target.id, value)
                renameTarget = null
            },
            dismissText = stringResource(R.string.action_cancel),
            onDismissRequest = { renameTarget = null },
        ) {
            MiuixTextField(
                value = value,
                onValueChange = { value = it },
                label = stringResource(R.string.drawer_session_name),
            )
        }
    }

    deleteTarget?.let { target ->
        MiuixDeleteDialog(
            title = stringResource(R.string.drawer_delete_title),
            message = stringResource(R.string.drawer_delete_message, target.title),
            onDismissRequest = { deleteTarget = null },
            onConfirm = {
                onDeleteSession(target.id)
                deleteTarget = null
            },
        )
    }

    workspaceToDelete?.let { workspace ->
        WorkspaceDeleteDialog(
            workspace = workspace,
            onDismissRequest = { workspaceToDelete = null },
            onConfirm = {
                workspaceToDelete = null
                onDeleteWorkspace(workspace.id)
                onClose()
            },
        )
    }
}

@Composable
private fun WorkspaceSectionHeader(
    onManageWorkspaces: () -> Unit,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.drawer_workspaces),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textTertiary,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onManageWorkspaces, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Outlined.CreateNewFolder,
                contentDescription = stringResource(R.string.drawer_manage_workspaces),
                tint = colors.textSecondary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun SearchBar(
    progress: () -> Float,
    onOpenSearch: () -> Unit,
    onExitSearch: () -> Unit,
) {
    val colors = DsTheme.colors
    val p = progress().coerceIn(0f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(44.dp * p)
                .height(40.dp)
                .clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            if (p > 0.01f) {
                CircleBackButton(
                    onClick = onExitSearch,
                    modifier = Modifier.graphicsLayer { alpha = p },
                )
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(CircleShape)
                .background(colors.search)
                .clickable(onClick = onOpenSearch)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerSearchHint()
        }
    }
}

/** 侧栏搜索框的占位提示。 */
@Composable
private fun DrawerSearchHint() {
    val colors = DsTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Outlined.Search,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            stringResource(R.string.drawer_search_hint),
            fontSize = 13.sp,
            lineHeight = 14.sp,
            color = colors.textTertiary,
            maxLines = 1,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

@Composable
private fun WorkspaceRow(
    workspace: Workspace,
    active: Boolean,
    expanded: Boolean,
    onDelete: (() -> Unit)?,
    onNewSession: () -> Unit,
    onToggle: () -> Unit,
) {
    val colors = DsTheme.colors
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (active) Modifier.shadow(5.dp, shape, clip = false) else Modifier)
            .clip(shape)
            .background(if (active) colors.layer else Color.Transparent)
            .clickable(onClick = onToggle)
            .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Folder,
            contentDescription = null,
            tint = if (active) colors.brand else colors.textTertiary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = workspaceDisplayName(workspace),
            fontSize = 12.5.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = if (active) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.ws_delete),
                    tint = colors.textTertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        IconButton(onClick = onNewSession, modifier = Modifier.size(24.dp)) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = stringResource(R.string.drawer_new_in_workspace),
                tint = colors.textTertiary,
                modifier = Modifier.size(14.dp),
            )
        }
        Icon(
            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = if (expanded) stringResource(R.string.chat_collapse)
            else stringResource(R.string.chat_expand),
            tint = colors.textTertiary,
            modifier = Modifier
                .padding(start = 2.dp)
                .size(15.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    session: Session,
    selected: Boolean,
    running: Boolean,
    unreadCompletion: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DsTheme.colors
    var menu by remember { mutableStateOf(false) }
    val defaultTitle = stringResource(R.string.vm_new_chat)
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 22.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) colors.card else Color.Transparent)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { menu = true },
                    onLongClickLabel = stringResource(R.string.drawer_session_actions),
                )
                .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (running || unreadCompletion) {
                val description = stringResource(
                    if (running) R.string.drawer_session_running else R.string.drawer_session_unread_completion,
                )
                Box(
                    modifier = Modifier.size(11.dp).semantics { contentDescription = description },
                    contentAlignment = Alignment.Center,
                ) {
                    if (running) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            color = colors.brand,
                            strokeWidth = 1.5.dp,
                        )
                    } else {
                        Box(Modifier.size(7.dp).background(colors.brand, CircleShape))
                    }
                }
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = if (isDefaultSessionTitle(session.title, defaultTitle)) defaultTitle
                else session.title,
                fontSize = 12.5.sp,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = relativeTime(session.updatedAt),
                fontSize = 9.5.sp,
                color = colors.textTertiary,
            )
            if (selected) {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(24.dp)) {
                    Icon(
                        Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.drawer_session_actions),
                        tint = colors.textTertiary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
        MiuixDropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            placement = MiuixMenuPlacement.BELOW_START,
            gap = 4.dp,
        ) {
            MiuixMenuItem(
                text = stringResource(R.string.drawer_rename),
                icon = Icons.Outlined.Edit,
                onClick = {
                    menu = false
                    onRename()
                },
            )
            MiuixMenuItem(
                text = stringResource(R.string.action_delete),
                icon = Icons.Outlined.Delete,
                danger = true,
                onClick = {
                    menu = false
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun DrawerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(11.dp))
        Text(label, fontSize = 13.5.sp, color = colors.textPrimary)
    }
}

@Composable
private fun relativeTime(timestamp: Long): String {
    if (timestamp <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    if (diff in 0..60_000) return stringResource(R.string.drawer_just_now)
    if (diff in 0..3_600_000) return stringResource(R.string.drawer_minutes_ago, (diff / 60_000).toInt())
    val current = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
    if (current.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        current.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    ) {
        return time
    }
    val yesterday = current.clone() as Calendar
    yesterday.add(Calendar.DAY_OF_YEAR, -1)
    if (yesterday.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    ) {
        return stringResource(R.string.drawer_yesterday)
    }
    return SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(timestamp))
}
