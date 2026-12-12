package com.muzhou.droidagent.ui.settings

import com.muzhou.droidagent.BuildConfig
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.mcp.McpServerConfig
import com.muzhou.droidagent.agent.mcp.McpToolProxy
import com.muzhou.droidagent.data.AppLocale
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
    val persisted by viewModel.settings.collectAsStateWithLifecycle()
    val servers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val mcpStates by viewModel.mcpStates.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(startPage) }
    var draft by remember { mutableStateOf(persisted) }
    var initialized by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<McpServerConfig?>(null) }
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

    LaunchedEffect(persisted) {
        if (!initialized) {
            draft = persisted
            language = AppLocale.current(context)
            initialized = true
        }
    }

    LaunchedEffect(draft, initialized) {
        if (initialized && draft != persisted) {
            delay(300)
            viewModel.saveSettings(draft)
        }
    }

    fun goBack() {
        if (page == startPage && startPage != SettingsPage.HOME) {
            onBack()
        } else if (page == SettingsPage.HOME) {
            onBack()
        } else {
            page = SettingsPage.HOME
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
                    title = if (page == SettingsPage.HOME) stringResource(R.string.settings_title)
                    else stringResource(page.titleRes),
                    onBack = { goBack() },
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
                    )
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
    TOOLS(R.string.nav_tools),
    MCP(R.string.nav_mcp),
    APPEARANCE(R.string.nav_appearance),
    LANGUAGE(R.string.nav_language),
    ABOUT(R.string.nav_about),
}

private fun parseSettingsPage(raw: String?): SettingsPage = when (raw?.lowercase()) {
    "model" -> SettingsPage.MODEL
    "permission" -> SettingsPage.PERMISSION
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
