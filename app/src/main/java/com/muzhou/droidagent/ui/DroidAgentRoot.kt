package com.muzhou.droidagent.ui

import com.muzhou.droidagent.data.AppContainer
import com.muzhou.droidagent.data.ThemeMode
import com.muzhou.droidagent.data.shouldShowOnboarding
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.onboarding.OnboardingScreen
import com.muzhou.droidagent.ui.chat.ChatScreen
import com.muzhou.droidagent.ui.chat.ChatViewModel
import com.muzhou.droidagent.ui.drawer.SessionDrawer
import com.muzhou.droidagent.ui.drawer.SessionSearchOverlay
import com.muzhou.droidagent.ui.files.FileEditorScreen
import com.muzhou.droidagent.ui.files.FilesScreen
import com.muzhou.droidagent.ui.settings.SettingsScreen
import com.muzhou.droidagent.ui.settings.SettingsViewModel
import com.muzhou.droidagent.ui.terminal.TerminalScreen
import com.muzhou.droidagent.ui.theme.DroidAgentTheme
import com.muzhou.droidagent.ui.theme.DsTheme
import com.muzhou.droidagent.ui.workspace.WorkspaceSheet
import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.launch

private const val SEARCH_EXPAND_MS = 300
private const val SEARCH_PAGE_FADE_IN_MS = 140
private const val SEARCH_PAGE_FADE_OUT_MS = 110
private const val SEARCH_COLLAPSE_MS = 240

@Composable
fun DroidAgentRoot(container: AppContainer) {
    val chatViewModel: ChatViewModel = viewModel(factory = ChatViewModel.factory(container))
    val settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(container))
    val state by chatViewModel.state.collectAsStateWithLifecycle()
    val onboardingDone by container.settings.onboardingDone.collectAsStateWithLifecycle()
    val context = LocalContext.current

    DroidAgentTheme(mode = state.settings.theme) {
        if (onboardingDone == null) {
            Box(Modifier.fillMaxSize().background(DsTheme.colors.background))
            return@DroidAgentTheme
        }
        if (onboardingDone == false && shouldShowOnboarding(state.settings, done = false)) {
            OnboardingScreen(
                settings = state.settings,
                onSave = { settingsViewModel.saveSettings(it, immediate = true) },
                onSkip = {
                    settingsViewModel.saveSettings(
                        state.settings.copy(onboardingDone = true),
                        immediate = true,
                    )
                },
            )
            return@DroidAgentTheme
        }

        val navController = rememberNavController()
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        var showWorkspaceSheet by remember { mutableStateOf(false) }
        var searching by remember { mutableStateOf(false) }
        var searchOverlayMounted by remember { mutableStateOf(false) }
        var closeDrawerAfterSearch by remember { mutableStateOf(false) }
        val panelProgress = remember { Animatable(0f) }
        val searchOverlayAlpha = remember { Animatable(0f) }
        val backStackEntry by navController.currentBackStackEntryAsState()
        val route = backStackEntry?.destination?.route

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = route == "chat" && !searching,
            drawerContent = {
                SessionDrawer(
                    state = state,
                    panelProgress = { panelProgress.value },
                    onClose = {
                        if (searching) {
                            searching = false
                            searchOverlayMounted = false
                            chatViewModel.searchSessions("")
                            scope.launch {
                                panelProgress.snapTo(0f)
                                searchOverlayAlpha.snapTo(0f)
                            }
                        }
                        scope.launch { drawerState.close() }
                    },
                    onNewSession = { chatViewModel.newSession() },
                    onNewSessionInWorkspace = { chatViewModel.newSession(it) },
                    onSelectSession = { chatViewModel.selectSession(it) },
                    onRenameSession = { id, title -> chatViewModel.renameSession(id, title) },
                    onDeleteSession = { chatViewModel.deleteSession(it) },
                    onDeleteWorkspace = { chatViewModel.deleteWorkspace(it) },
                    onManageWorkspaces = { showWorkspaceSheet = true },
                    onOpenSearch = {
                        if (!searching) {
                            chatViewModel.searchSessions("")
                            searching = true
                        }
                    },
                    onExitSearch = { searching = false },
                    onOpenSettings = { navController.navigate("settings") },
                    onToggleTheme = {
                        val next = when (state.settings.theme) {
                            ThemeMode.LIGHT -> ThemeMode.DARK
                            ThemeMode.DARK -> ThemeMode.LIGHT
                            ThemeMode.SYSTEM -> if (isSystemDark(context)) ThemeMode.LIGHT else ThemeMode.DARK
                        }
                        settingsViewModel.saveSettings(state.settings.copy(theme = next))
                    },
                )
            },
        ) {
            NavHost(
                navController = navController,
                startDestination = "chat",
                modifier = Modifier.fillMaxSize(),
                enterTransition = {
                    slideIntoContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.Left,
                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                    ) + fadeIn(tween(180))
                },
                exitTransition = {
                    slideOutOfContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.Left,
                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                    ) + fadeOut(tween(160))
                },
                popEnterTransition = {
                    slideIntoContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.Right,
                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                    ) + fadeIn(tween(180))
                },
                popExitTransition = {
                    slideOutOfContainer(
                        towards = AnimatedContentTransitionScope.SlideDirection.Right,
                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                    ) + fadeOut(tween(160))
                },
            ) {
                composable("chat") {
                    ChatScreen(
                        state = state,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onNewSession = { chatViewModel.newSession() },
                        onOpenFiles = { navController.navigate("files") },
                        onOpenTerminal = { navController.navigate("terminal") },
                        onSend = { text, attachments ->
                            state.session?.id?.let { chatViewModel.send(it, text, attachments) } ?: false
                        },
                        onStop = { state.session?.id?.let(chatViewModel::stop) },
                        onApprove = chatViewModel::resolveApproval,
                        onRegenerate = chatViewModel::regenerate,
                        onReasoningEffortChange = { chatViewModel.setReasoningEffort(it) },
                        onAgentModeChange = { chatViewModel.setAgentMode(it) },
                        onModelChange = { providerId, model ->
                            settingsViewModel.saveSettings(
                                state.settings.copy(activeProviderId = providerId, activeModel = model),
                            )
                        },
                    )
                }
                composable(
                    route = "settings?page={page}",
                    arguments = listOf(
                        navArgument("page") {
                            type = NavType.StringType
                            defaultValue = "home"
                        },
                    ),
                ) { entry ->
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        initialPage = entry.arguments?.getString("page") ?: "home",
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("files") {
                    val workspace = state.workspace
                    if (workspace == null) {
                        LoadingPane(stringResource(R.string.loading_workspace))
                    } else {
                        FilesScreen(
                            workspace = workspace,
                            onBack = { navController.popBackStack() },
                            onOpenFile = { path ->
                                navController.navigate("editor?path=${Uri.encode(path)}")
                            },
                        )
                    }
                }
                composable(
                    route = "editor?path={path}",
                    arguments = listOf(navArgument("path") { type = NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    val workspace = state.workspace
                    val path = Uri.decode(entry.arguments?.getString("path").orEmpty())
                    if (workspace == null || path.isBlank()) {
                        LoadingPane(stringResource(R.string.open_file_failed), showSpinner = false)
                    } else {
                        FileEditorScreen(
                            workspace = workspace,
                            path = path,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
                composable("terminal") {
                    val workspace = state.workspace
                    if (workspace == null) {
                        LoadingPane(stringResource(R.string.loading_workspace))
                    } else {
                        TerminalScreen(
                            workspace = workspace,
                            termuxEnabled = state.settings.termuxEnabled,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }

        // 打开：侧栏向右展开铺满，随后搜索页淡入；关闭：搜索页先淡出，再收回侧栏。
        LaunchedEffect(searching) {
            if (searching) {
                closeDrawerAfterSearch = false
                searchOverlayMounted = true
                searchOverlayAlpha.snapTo(0f)
                panelProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(SEARCH_EXPAND_MS, easing = FastOutSlowInEasing),
                )
                searchOverlayAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(SEARCH_PAGE_FADE_IN_MS, easing = FastOutSlowInEasing),
                )
            } else if (searchOverlayMounted) {
                searchOverlayAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(SEARCH_PAGE_FADE_OUT_MS, easing = FastOutSlowInEasing),
                )
                panelProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(SEARCH_COLLAPSE_MS, easing = FastOutSlowInEasing),
                )
                searchOverlayMounted = false
                chatViewModel.searchSessions("")
                if (closeDrawerAfterSearch) {
                    closeDrawerAfterSearch = false
                    drawerState.close()
                }
            }
        }

        if (searchOverlayMounted) {
            if (searchOverlayAlpha.value > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = searchOverlayAlpha.value },
            ) {
                SessionSearchOverlay(
                    state = state,
                    onQueryChange = { chatViewModel.searchSessions(it) },
                    onSelectSession = { sessionId ->
                        chatViewModel.selectSession(sessionId)
                        closeDrawerAfterSearch = true
                        searching = false
                    },
                    onDismiss = { searching = false },
                )
            }
            }
        }

        if (showWorkspaceSheet) {
            WorkspaceSheet(
                state = state,
                onDismiss = { showWorkspaceSheet = false },
                onCreateLocal = { chatViewModel.createLocalWorkspace(it) },
                onCreateExternal = { chatViewModel.createExternalWorkspace(it) },
                onAddSaf = { chatViewModel.addSafWorkspace(it) },
                onDelete = { chatViewModel.deleteWorkspace(it) },
            )
        }
    }
}

@Composable
private fun LoadingPane(text: String, showSpinner: Boolean = true) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showSpinner) {
                CircularProgressIndicator()
                androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
            }
            Text(text)
        }
    }
}

private fun isSystemDark(context: android.content.Context): Boolean {
    val mode = context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK
    return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES
}
