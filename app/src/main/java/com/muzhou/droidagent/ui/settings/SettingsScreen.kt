package com.muzhou.droidagent.ui.settings

import com.muzhou.droidagent.BuildConfig
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.mcp.McpServerConfig
import com.muzhou.droidagent.agent.mcp.McpToolProxy
import com.muzhou.droidagent.data.AppLocale
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.SubagentProfile
import com.muzhou.droidagent.data.activeModelName
import com.muzhou.droidagent.data.UpdateChecker
import com.muzhou.droidagent.data.UpdateInfo
import com.muzhou.droidagent.ui.theme.DsTheme
import android.content.pm.PackageManager
import android.app.Activity
import android.content.ContextWrapper
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.muzhou.droidagent.ui.components.MiuixWindowDialog
import com.muzhou.droidagent.ui.settings.agent.subagentValidationError
import java.util.UUID
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.muzhou.droidagent.ui.settings.components.SettingsTopBar
import com.muzhou.droidagent.ui.settings.components.themeLabelRes
import com.muzhou.droidagent.ui.settings.tools.ToolTopBar
import com.muzhou.droidagent.ui.settings.home.SettingsHome
import com.muzhou.droidagent.ui.settings.model.ModelSettingsPage
import com.muzhou.droidagent.ui.settings.agent.PermissionSettingsPage
import com.muzhou.droidagent.ui.settings.agent.SubagentDeleteDialog
import com.muzhou.droidagent.ui.settings.agent.SubagentEditorPage
import com.muzhou.droidagent.ui.settings.agent.SubagentSettingsPage
import com.muzhou.droidagent.ui.settings.tools.ToolSettingsPage
import com.muzhou.droidagent.ui.settings.mcp.McpSettingsPage
import com.muzhou.droidagent.ui.settings.mcp.McpEditDialog
import com.muzhou.droidagent.ui.settings.mcp.McpDeleteDialog
import com.muzhou.droidagent.ui.settings.app.AppearanceSettingsPage
import com.muzhou.droidagent.ui.settings.app.LanguageSettingsPage
import com.muzhou.droidagent.ui.settings.app.AboutSettingsPage
import com.muzhou.droidagent.ui.settings.app.LicenseDialog
import com.muzhou.droidagent.ui.settings.app.UpdateDialog

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    initialPage: String = "home",
    onBack: () -> Unit,
) {
    val colors = DsTheme.colors
    val startPage = remember(initialPage) { parseSettingsPage(initialPage) }
    val persistedState by viewModel.settingsState.collectAsStateWithLifecycle()
    val persisted = persistedState ?: AppSettings()
    val settingsLoaded = persistedState != null
    val saveError by viewModel.saveError.collectAsStateWithLifecycle()
    val secretsUnavailable by viewModel.secretsUnavailable.collectAsStateWithLifecycle()
    val servers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val subagentProfiles by viewModel.subagentProfiles.collectAsStateWithLifecycle()
    val mcpStates by viewModel.mcpStates.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(startPage) }
    var draft by remember { mutableStateOf(persisted) }
    var initialized by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<McpServerConfig?>(null) }
    var originalProfile by rememberSaveable { mutableStateOf<SubagentProfile?>(null) }
    var profileDraft by rememberSaveable { mutableStateOf<SubagentProfile?>(null) }
    var showExitPrompt by rememberSaveable { mutableStateOf(false) }
    var validateProfile by rememberSaveable { mutableStateOf(false) }
    var savingProfile by remember { mutableStateOf(false) }
    var subagentToDelete by remember { mutableStateOf<SubagentProfile?>(null) }
    var addServer by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var deleteTarget by remember { mutableStateOf<McpServerConfig?>(null) }
    var toolSearchOpen by rememberSaveable { mutableStateOf(false) }
    var toolQuery by rememberSaveable { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var language by remember { mutableStateOf(AppLocale.current(context)) }
    val termuxPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val next = draft.copy(termuxEnabled = true)
            draft = next
            viewModel.saveSettings(next, immediate = true)
        } else {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.termux_permission_required)) }
        }
    }

    LaunchedEffect(persisted, settingsLoaded) {
        if (settingsLoaded && !initialized) {
            draft = persisted
            language = AppLocale.current(context)
            initialized = true
        }
    }

    // 单一防抖：ViewModel 内部已有 300ms；这里不再叠加延迟，返回时也不会丢编辑。
    LaunchedEffect(draft, initialized, settingsLoaded) {
        if (settingsLoaded && initialized && draft != persisted) {
            viewModel.saveSettings(draft)
        }
    }

    LaunchedEffect(saveError) {
        if (saveError) {
            snackbar.showSnackbar(context.getString(R.string.settings_save_failed))
            viewModel.consumeSaveError()
        }
    }

    if (!settingsLoaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val profileError = profileDraft?.let { subagentValidationError(it, subagentProfiles, draft) }

    fun openEditor(profile: SubagentProfile?) {
        originalProfile = profile
        profileDraft = profile ?: SubagentProfile("sub_" + UUID.randomUUID(), "", "")
        validateProfile = false
        page = SettingsPage.SUBAGENT_EDITOR
    }

    fun closeEditor() {
        showExitPrompt = false
        page = SettingsPage.SUBAGENTS
    }

    fun saveProfile() {
        val profile = profileDraft ?: return
        if (savingProfile) return
        showExitPrompt = false
        validateProfile = true
        if (profileError != null) return
        savingProfile = true
        scope.launch {
            try {
                if (viewModel.saveSubagent(profile)) closeEditor()
            } finally {
                savingProfile = false
            }
        }
    }

    fun goBack() {
        if (page == SettingsPage.SUBAGENT_EDITOR) {
            if (savingProfile) return
            val profile = profileDraft
            if (profile != null && profile != (originalProfile ?: SubagentProfile(profile.id, "", ""))) {
                showExitPrompt = true
            } else {
                closeEditor()
            }
            return
        }
        // 返回前立即落盘，避免用户在 300ms 防抖窗口内离开导致修改丢失。
        viewModel.saveSettings(draft, immediate = true)
        when {
            page == SettingsPage.SUBAGENTS -> {
                if (startPage == SettingsPage.SUBAGENTS) onBack() else page = SettingsPage.PERMISSION
            }
            page == SettingsPage.HOME -> onBack()
            page == startPage && startPage != SettingsPage.HOME -> onBack()
            else -> page = SettingsPage.HOME
        }
    }
    BackHandler { goBack() }

    fun checkUpdate() {
        if (checkingUpdate) return
        checkingUpdate = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { UpdateChecker.latest(BuildConfig.VERSION_NAME) }
            }
            checkingUpdate = false
            if (result.isSuccess) {
                val info = result.getOrNull()
                if (info == null) {
                    snackbar.showSnackbar(context.getString(R.string.up_to_date))
                } else {
                    updateInfo = info
                }
            } else {
                snackbar.showSnackbar(
                    context.getString(
                        R.string.update_check_failed,
                        result.exceptionOrNull()?.message.orEmpty(),
                    ),
                )
            }
        }
    }

    val pageBackground = colors.page
    val topBarTitle = when (page) {
        SettingsPage.SUBAGENTS -> stringResource(R.string.nav_subagents)
        SettingsPage.SUBAGENT_EDITOR -> stringResource(
            if (originalProfile == null) R.string.subagent_new_title else R.string.subagent_edit_title,
        )
        else -> stringResource(page.titleRes)
    }
    val subagentSummary = stringResource(R.string.subagent_summary, subagentProfiles.size)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
            .imePadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (page == SettingsPage.TOOLS) {
                ToolTopBar(
                    title = stringResource(R.string.nav_tools),
                    searchOpen = toolSearchOpen,
                    query = toolQuery,
                    onQueryChange = { toolQuery = it },
                    onToggleSearch = {
                        toolSearchOpen = !toolSearchOpen
                        if (!toolSearchOpen) toolQuery = ""
                    },
                    onBack = { goBack() },
                )
            } else {
                SettingsTopBar(
                    title = topBarTitle,
                    onBack = { goBack() },
                    action = if (page == SettingsPage.SUBAGENT_EDITOR) {
                        {
                            TextButton(onClick = { saveProfile() }, enabled = !savingProfile) {
                                Text(stringResource(R.string.action_save), color = colors.brand)
                            }
                        }
                    } else null,
                )
            }
            if (secretsUnavailable) {
                Text(
                    text = stringResource(R.string.settings_secrets_unavailable),
                    color = colors.danger,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        if (targetState.ordinal > initialState.ordinal) {
                            (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } +
                                fadeIn(tween(180))) togetherWith
                                (slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 4 } +
                                    fadeOut(tween(140)))
                        } else {
                            (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it } +
                                fadeIn(tween(180))) togetherWith
                                (slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } +
                                    fadeOut(tween(140)))
                        }
                    },
                    label = "settingsPage",
                ) { current ->
                    when (current) {
                    SettingsPage.HOME -> SettingsHome(
                        model = draft.activeModelName(),
                        mcpSummary = stringResource(R.string.mcp_enabled_count, servers.count { it.enabled }),
                        toolsSummary = run {
                            val mcpNames = mcpStates
                                .filter { it.connected }
                                .flatMap { state ->
                                    state.tools.map { McpToolProxy.buildToolName(it.name) }
                                }
                            val names = ToolCatalog.all.map { it.name } + mcpNames
                            stringResource(
                                R.string.tools_available_count,
                                names.count { it !in draft.disabledTools },
                                names.size,
                            )
                        },
                        theme = stringResource(themeLabelRes(draft.theme)),
                        languageTag = language,
                        version = "v${BuildConfig.VERSION_NAME}",
                        onOpen = { page = it },
                    )
                    SettingsPage.MODEL -> ModelSettingsPage(
                        draft = draft,
                        onChange = { draft = it },
                        advanced = advanced,
                        onToggleAdvanced = { advanced = !advanced },
                    )
                    SettingsPage.PERMISSION -> PermissionSettingsPage(
                        draft = draft,
                        onChange = { draft = it },
                        onTermuxChange = { enabled ->
                            if (!enabled) {
                                draft = draft.copy(termuxEnabled = false)
                            } else {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    TERMUX_PERMISSION,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    draft = draft.copy(termuxEnabled = true)
                                } else {
                                    termuxPermission.launch(TERMUX_PERMISSION)
                                }
                            }
                        },
                        subagentSummary = subagentSummary,
                        onOpenSubagents = { page = SettingsPage.SUBAGENTS },
                    )
                    SettingsPage.SUBAGENTS -> SubagentSettingsPage(
                        profiles = subagentProfiles,
                        settings = draft,
                        onGeneralChange = { draft = draft.copy(generalSubagent = it) },
                        onAdd = { openEditor(null) },
                        onEdit = { openEditor(it) },
                        onDelete = { profile -> subagentToDelete = profile },
                        onToggle = viewModel::setSubagentEnabled,
                    )
                    SettingsPage.SUBAGENT_EDITOR -> profileDraft?.let { profile ->
                        SubagentEditorPage(
                            draft = profile,
                            settings = draft,
                            error = if (validateProfile) profileError else null,
                            onChange = { if (!savingProfile) profileDraft = it },
                        )
                    }
                    SettingsPage.TOOLS -> ToolSettingsPage(
                        disabledTools = draft.disabledTools,
                        mcpStates = mcpStates,
                        query = toolQuery,
                        searchOpen = toolSearchOpen,
                        showHint = !draft.toolHintDismissed,
                        onDismissHint = { draft = draft.copy(toolHintDismissed = true) },
                        onToggle = { name, enabled ->
                            draft = draft.copy(
                                disabledTools = if (enabled) draft.disabledTools - name
                                else draft.disabledTools + name,
                            )
                        },
                    )
                    SettingsPage.MCP -> McpSettingsPage(
                        servers = servers,
                        states = mcpStates,
                        onReconnect = { viewModel.reloadMcp() },
                        onToggle = { server, enabled -> viewModel.setMcpEnabled(server, enabled) },
                        onEdit = { editingServer = it },
                        onDelete = { deleteTarget = it },
                        onAdd = { addServer = true },
                    )
                    SettingsPage.APPEARANCE -> AppearanceSettingsPage(
                        theme = draft.theme,
                        onSelect = { mode ->
                            val next = draft.copy(theme = mode)
                            draft = next
                            viewModel.saveSettings(next, immediate = true)
                        },
                    )
                    SettingsPage.LANGUAGE -> LanguageSettingsPage(
                        language = language,
                        onSelect = { tag ->
                            AppLocale.save(context, tag)
                            language = tag
                            context.findActivity()?.recreate()
                        },
                    )
                    SettingsPage.ABOUT -> AboutSettingsPage(
                        onShowLicense = { showLicense = true },
                        onOpenUrl = { uriHandler.openUri(it) },
                        checkingUpdate = checkingUpdate,
                        onCheckUpdate = { checkUpdate() },
                    )
                }
            }
        }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp),
        )
    }

    if (addServer || editingServer != null) {
        McpEditDialog(
            existing = editingServer,
            onDismiss = {
                addServer = false
                editingServer = null
            },
            onSave = { server ->
                viewModel.saveMcp(server)
                addServer = false
                editingServer = null
            },
        )
    }

    deleteTarget?.let { server ->
        McpDeleteDialog(
            server = server,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.deleteMcp(server.id)
                deleteTarget = null
            },
        )
    }

    if (showExitPrompt) {
        MiuixWindowDialog(
            title = stringResource(R.string.subagent_unsaved_title),
            confirmText = stringResource(R.string.subagent_discard),
            confirmDanger = true,
            onConfirm = { closeEditor() },
            dismissText = stringResource(R.string.action_save),
            onDismissButton = { saveProfile() },
            onDismissRequest = { showExitPrompt = false },
        ) {
            Text(
                stringResource(R.string.subagent_unsaved_message),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.textSecondary,
            )
        }
    }

    subagentToDelete?.let { profile ->
        SubagentDeleteDialog(
            profile = profile,
            onDismiss = { subagentToDelete = null },
            onConfirm = {
                viewModel.deleteSubagent(profile.id)
                subagentToDelete = null
            },
        )
    }

    if (showLicense) {
        LicenseDialog(onDismiss = { showLicense = false })
    }

    updateInfo?.let { info ->
        UpdateDialog(
            info = info,
            onDismiss = { updateInfo = null },
            onDownload = {
                runCatching { uriHandler.openUri(info.pageUrl) }
                updateInfo = null
            },
        )
    }
}

internal enum class SettingsPage(@StringRes val titleRes: Int) {
    HOME(R.string.settings_title),
    MODEL(R.string.nav_model),
    PERMISSION(R.string.nav_agent),
    SUBAGENTS(R.string.nav_subagents),
    SUBAGENT_EDITOR(R.string.subagent_edit_title),
    TOOLS(R.string.nav_tools),
    MCP(R.string.nav_mcp),
    APPEARANCE(R.string.nav_appearance),
    LANGUAGE(R.string.nav_language),
    ABOUT(R.string.nav_about),
}

private fun parseSettingsPage(raw: String?): SettingsPage = when (raw?.lowercase()) {
    "model" -> SettingsPage.MODEL
    "permission" -> SettingsPage.PERMISSION
    "subagents" -> SettingsPage.SUBAGENTS
    "tools" -> SettingsPage.TOOLS
    "mcp" -> SettingsPage.MCP
    "appearance" -> SettingsPage.APPEARANCE
    "language" -> SettingsPage.LANGUAGE
    "about" -> SettingsPage.ABOUT
    else -> SettingsPage.HOME
}

private fun android.content.Context.findActivity(): Activity? {
    var ctx: android.content.Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}


private const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"
