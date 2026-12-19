package com.muzhou.droidagent.ui.onboarding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.PermissionMode
import com.muzhou.droidagent.agent.llm.ModelCatalog
import com.muzhou.droidagent.agent.llm.LlmApi
import com.muzhou.droidagent.agent.llm.normalizeBaseUrl
import com.muzhou.droidagent.ui.settings.model.ProviderApiSelector
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.ui.components.MiuixTextField
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.safeTopPadding
import com.muzhou.droidagent.ui.theme.DsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TERMUX_PACKAGE = "com.termux"
private const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"
private const val TERMUX_URL = "https://f-droid.org/packages/com.termux/"
private const val TERMUX_CMD_STORAGE = "termux-setup-storage"
private const val TERMUX_CMD_EXTERNAL = "echo 'allow-external-apps=true' >> ~/.termux/termux.properties"

private fun isTermuxInstalled(context: Context): Boolean =
    runCatching {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    }.getOrDefault(false)

private fun hasTermuxPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED

@Composable
fun OnboardingScreen(
    settings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onSkip: () -> Unit,
) {
    val colors = DsTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var step by rememberSaveable { mutableIntStateOf(0) }
    var providerName by rememberSaveable { mutableStateOf("") }
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var api by rememberSaveable { mutableStateOf(LlmApi.OPENAI_CHAT) }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedModel by rememberSaveable { mutableStateOf("") }
    var manualModel by rememberSaveable { mutableStateOf("") }
    var showAllModels by rememberSaveable { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var fetchMessage by remember { mutableStateOf<String?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    var permissionName by rememberSaveable { mutableStateOf(settings.permissionMode.name) }

    var termuxEnabled by rememberSaveable { mutableStateOf(settings.termuxEnabled) }
    var termuxInstalled by remember { mutableStateOf(isTermuxInstalled(context)) }
    var termuxGranted by remember { mutableStateOf(hasTermuxPermission(context)) }
    var termuxMessage by remember { mutableStateOf<String?>(null) }
    var copiedCommand by remember { mutableStateOf<String?>(null) }

    val termuxPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        termuxGranted = granted || hasTermuxPermission(context)
        if (termuxGranted) {
            termuxEnabled = true
            termuxMessage = null
        } else {
            termuxMessage = context.getString(R.string.onboarding_termux_permission_denied)
        }
    }

    fun grantTermuxPermission() {
        if (!termuxInstalled) {
            termuxMessage = context.getString(R.string.onboarding_termux_hint)
            return
        }
        termuxMessage = null
        runCatching { termuxPermissionLauncher.launch(TERMUX_PERMISSION) }
            .onFailure { termuxMessage = it.message }
    }

    fun openTermuxDownload() {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TERMUX_URL))) }
    }

    fun copyCommand(command: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("command", command))
        copiedCommand = command
    }

    fun toggleTermux(enabled: Boolean) {
        if (!enabled) {
            termuxEnabled = false
            return
        }
        if (hasTermuxPermission(context)) {
            termuxGranted = true
            termuxEnabled = true
        } else {
            grantTermuxPermission()
        }
    }

    fun fetchModels() {
        if (fetching || baseUrl.isBlank()) return
        fetching = true
        fetchMessage = null
        val url = baseUrl
        val key = apiKey
        val protocol = api
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    ModelCatalog.fetchModels(url, key, settings.extraHeaders, protocol)
                }
            }
            fetching = false
            if (url != baseUrl || key != apiKey || protocol != api) return@launch
            result.onSuccess { fetched ->
                if (fetched.isNotEmpty()) {
                    models = (models + fetched).distinct().sorted()
                    if (selectedModel.isBlank()) selectedModel = models.first()
                }
                fetchFailed = fetched.isEmpty()
                fetchMessage = if (fetched.isEmpty()) {
                    context.getString(R.string.provider_fetch_empty)
                } else {
                    context.getString(R.string.provider_fetched_count, fetched.size)
                }
            }.onFailure { error ->
                fetchFailed = true
                fetchMessage = context.getString(
                    R.string.provider_fetch_failed,
                    error.message ?: error.javaClass.simpleName,
                )
            }
        }
    }

    fun addManualModel() {
        val name = manualModel.trim()
        if (name.isBlank()) return
        models = (models + name).distinct().sorted()
        selectedModel = name
        manualModel = ""
        fetchMessage = null
        fetchFailed = false
    }

    val chosenModel: String = selectedModel.ifBlank { manualModel.trim() }
    val inferredName = runCatching {
        java.net.URI(normalizeBaseUrl(baseUrl)).host?.removePrefix("www.")
    }.getOrNull().orEmpty().ifBlank { "Provider" }
    val providerValid = baseUrl.isNotBlank() && chosenModel.isNotBlank()

    fun finish() {
        if (!providerValid) return
        val finalModels = (models + chosenModel).distinct().filter { it.isNotBlank() }
        val provider = ModelProvider(
            id = "p_" + System.currentTimeMillis().toString(36),
            name = providerName.trim().ifBlank { inferredName },
            baseUrl = normalizeBaseUrl(baseUrl),
            apiKey = apiKey.trim(),
            models = finalModels,
            enabled = true,
            api = api,
        )
        onSave(
            settings.copy(
                providers = settings.providers + provider,
                activeProviderId = provider.id,
                activeModel = chosenModel,
                permissionMode = runCatching { PermissionMode.valueOf(permissionName) }
                    .getOrDefault(PermissionMode.ASK),
                termuxEnabled = termuxEnabled,
                onboardingDone = true,
            ),
        )
    }

    BackHandler(enabled = step > 0) {
        step--
    }

    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeTopPadding()
                .safeBottomPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp, top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StepDots(step)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onSkip,
                    enabled = step < 4,
                    modifier = Modifier.alpha(if (step < 4) 1f else 0f),
                ) {
                    Text(stringResource(R.string.onboarding_skip), fontSize = 12.sp, color = colors.textTertiary)
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                when (step) {
                    0 -> WelcomeStep()
                    1 -> ProviderStep(
                        providerName = providerName,
                        baseUrl = baseUrl,
                        api = api,
                        apiKey = apiKey,
                        showKey = showKey,
                        models = models,
                        selectedModel = selectedModel,
                        manualModel = manualModel,
                        showAllModels = showAllModels,
                        fetching = fetching,
                        fetchMessage = fetchMessage,
                        fetchFailed = fetchFailed,
                        onProviderName = { providerName = it },
                        onBaseUrl = { baseUrl = it },
                        onApi = {
                            api = it
                            fetchMessage = null
                            fetchFailed = false
                        },
                        onApiKey = { apiKey = it },
                        onToggleKey = { showKey = !showKey },
                        onFetch = ::fetchModels,
                        onSelectModel = { selectedModel = it },
                        onManualModel = { manualModel = it },
                        onAddManualModel = ::addManualModel,
                        onToggleAll = { showAllModels = !showAllModels },
                    )
                    2 -> TermuxStep(
                        installed = termuxInstalled,
                        granted = termuxGranted,
                        enabled = termuxEnabled,
                        message = termuxMessage,
                        copiedCommand = copiedCommand,
                        onToggle = ::toggleTermux,
                        onGrant = ::grantTermuxPermission,
                        onDownload = ::openTermuxDownload,
                        onCopy = ::copyCommand,
                        onRecheck = {
                            termuxInstalled = isTermuxInstalled(context)
                            termuxGranted = hasTermuxPermission(context)
                            termuxMessage = null
                        },
                    )
                    3 -> PermissionStep(
                        permissionName = permissionName,
                        onPermission = { permissionName = it },
                    )
                    else -> DoneStep(
                        model = chosenModel,
                        permissionName = permissionName,
                        termuxEnabled = termuxEnabled,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step in 1..4) {
                    TextButton(onClick = { step-- }) {
                        Text(stringResource(R.string.action_back), fontSize = 13.sp, color = colors.textSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                val enabled = step == 0 || (step == 1 && providerValid) || step >= 2
                Button(
                    onClick = { if (step < 4) step++ else finish() },
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brand,
                        contentColor = Color.White,
                        disabledContainerColor = colors.card,
                        disabledContentColor = colors.textTertiary,
                    ),
                ) {
                    val label = when (step) {
                        0 -> R.string.onboarding_start
                        4 -> R.string.onboarding_finish
                        else -> R.string.onboarding_next
                    }
                    Text(stringResource(label), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun StepDots(step: Int) {
    val colors = DsTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(5) { index ->
            Box(
                modifier = Modifier
                    .height(6.dp)
                    .width(if (index == step) 18.dp else 6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (index <= step) colors.brand else colors.border),
            )
        }
    }
}

@Composable
private fun WelcomeStep() {
    val colors = DsTheme.colors
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxHeight < 420.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(if (compact) 20.dp else 0.dp))
            if (!compact) Spacer(Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(colorResource(R.color.ic_launcher_background)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(58.dp),
                )
            }
            Text(
                text = stringResource(R.string.app_name),
                fontSize = 28.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp,
                color = colors.textPrimary,
                modifier = Modifier.padding(top = 18.dp),
            )
            Text(
                text = stringResource(R.string.onboarding_tagline),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = 6.dp),
            )

            Spacer(Modifier.height(24.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.layer)
                    .padding(6.dp),
            ) {
                WelcomeRow(
                    icon = Icons.Outlined.Lock,
                    title = stringResource(R.string.onboarding_point_local),
                    summary = stringResource(R.string.onboarding_point_local_summary),
                )
                WelcomeDivider()
                WelcomeRow(
                    icon = Icons.Outlined.PhoneAndroid,
                    title = stringResource(R.string.onboarding_point_native),
                    summary = stringResource(R.string.onboarding_point_native_summary),
                )
                WelcomeDivider()
                WelcomeRow(
                    icon = Icons.Outlined.Tune,
                    title = stringResource(R.string.onboarding_point_models),
                    summary = stringResource(R.string.onboarding_point_models_summary),
                )
                WelcomeDivider()
                WelcomeRow(
                    icon = Icons.Outlined.Terminal,
                    title = stringResource(R.string.onboarding_point_tasks),
                    summary = stringResource(R.string.onboarding_point_tasks_summary),
                )
            }

            if (!compact) Spacer(Modifier.weight(1.05f))
        }
    }
}

@Composable
private fun WelcomeRow(icon: ImageVector, title: String, summary: String) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            fontSize = 13.sp,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        Text(
            text = summary,
            fontSize = 11.sp,
            color = colors.textTertiary,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.85f),
        )
    }
}

@Composable
private fun WelcomeDivider() {
    val colors = DsTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .height(1.dp)
            .background(colors.border),
    )
}

@Composable
private fun ProviderStep(
    providerName: String,
    baseUrl: String,
    api: LlmApi,
    apiKey: String,
    showKey: Boolean,
    models: List<String>,
    selectedModel: String,
    manualModel: String,
    showAllModels: Boolean,
    fetching: Boolean,
    fetchMessage: String?,
    fetchFailed: Boolean,
    onProviderName: (String) -> Unit,
    onBaseUrl: (String) -> Unit,
    onApi: (LlmApi) -> Unit,
    onApiKey: (String) -> Unit,
    onToggleKey: () -> Unit,
    onFetch: () -> Unit,
    onSelectModel: (String) -> Unit,
    onManualModel: (String) -> Unit,
    onAddManualModel: () -> Unit,
    onToggleAll: () -> Unit,
) {
    val colors = DsTheme.colors
    val visibleModels = remember(models, showAllModels, selectedModel) {
        if (showAllModels) {
            models
        } else {
            val head = models.take(8)
            if (selectedModel.isNotBlank() && selectedModel !in head) head + selectedModel else head
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.onboarding_provider_title),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Text(
            text = stringResource(R.string.onboarding_provider_desc),
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(top = 8.dp),
        )

        Spacer(Modifier.height(18.dp))
        MiuixTextField(
            value = providerName,
            onValueChange = onProviderName,
            label = stringResource(R.string.provider_name),
            placeholder = stringResource(R.string.provider_name_hint),
        )
        ProviderApiSelector(api, onApi)
        MiuixTextField(
            value = baseUrl,
            onValueChange = onBaseUrl,
            label = stringResource(R.string.base_url),
            placeholder = api.defaultBaseUrl,
        )
        MiuixTextField(
            value = apiKey,
            onValueChange = onApiKey,
            label = stringResource(R.string.api_key),
            placeholder = "sk-…",
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailing = {
                IconButton(onClick = onToggleKey) {
                    Icon(
                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(if (showKey) R.string.hide_key else R.string.show_key),
                        tint = colors.textTertiary,
                    )
                }
            },
        )
        Text(
            text = stringResource(R.string.onboarding_local_hint),
            fontSize = 11.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.layer)
                .padding(6.dp),
        ) {
            val fetchEnabled = !fetching && baseUrl.isNotBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = fetchEnabled) { onFetch() }
                    .padding(horizontal = 10.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.onboarding_fetch_models),
                        fontSize = 13.sp,
                        color = if (fetchEnabled || fetching) colors.textPrimary else colors.textTertiary,
                    )
                    Text(
                        text = stringResource(R.string.onboarding_fetch_desc),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (fetching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 1.5.dp,
                        color = colors.brand,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.onboarding_fetch_models),
                        tint = if (fetchEnabled) colors.textSecondary else colors.textTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        fetchMessage?.let { message ->
            Text(
                text = message,
                fontSize = 11.sp,
                color = if (fetchFailed) colors.danger else colors.textTertiary,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        Text(
            text = stringResource(R.string.onboarding_fetch_hint),
            fontSize = 11.sp,
            lineHeight = 17.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
        )

        visibleModels.forEach { model ->
            ModelRow(model, model == selectedModel) { onSelectModel(model) }
        }
        if (models.size > 8) {
            TextButton(onClick = onToggleAll) {
                Text(
                    text = if (showAllModels) {
                        stringResource(R.string.onboarding_show_less_models)
                    } else {
                        stringResource(R.string.onboarding_show_all_models, models.size)
                    },
                    fontSize = 12.sp,
                    color = colors.brand,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            MiuixTextField(
                value = manualModel,
                onValueChange = onManualModel,
                label = stringResource(R.string.onboarding_manual_model),
                placeholder = "deepseek-chat",
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = onAddManualModel,
                enabled = manualModel.isNotBlank(),
                modifier = Modifier.padding(bottom = 2.dp),
            ) {
                Text(stringResource(R.string.provider_add_model), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun PermissionStep(
    permissionName: String,
    onPermission: (String) -> Unit,
) {
    val colors = DsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.onboarding_permission_title),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Text(
            text = stringResource(R.string.onboarding_permission_desc),
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(top = 8.dp, bottom = 14.dp),
        )
        PermissionCard(
            title = stringResource(R.string.permission_ask),
            description = stringResource(R.string.onboarding_permission_ask_desc),
            selected = permissionName == PermissionMode.ASK.name,
        ) { onPermission(PermissionMode.ASK.name) }
        PermissionCard(
            title = stringResource(R.string.permission_auto),
            description = stringResource(R.string.onboarding_permission_auto_desc),
            selected = permissionName == PermissionMode.AUTO.name,
        ) { onPermission(PermissionMode.AUTO.name) }
        PermissionCard(
            title = stringResource(R.string.permission_read_only),
            description = stringResource(R.string.onboarding_permission_read_only_desc),
            selected = permissionName == PermissionMode.READ_ONLY.name,
        ) { onPermission(PermissionMode.READ_ONLY.name) }
    }
}

@Composable
private fun DoneStep(
    model: String,
    permissionName: String,
    termuxEnabled: Boolean,
) {
    val colors = DsTheme.colors
    val permissionLabel = when (permissionName) {
        PermissionMode.AUTO.name -> stringResource(R.string.permission_auto)
        PermissionMode.READ_ONLY.name -> stringResource(R.string.permission_read_only)
        else -> stringResource(R.string.permission_ask)
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxHeight < 420.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(if (compact) 24.dp else 0.dp))
            if (!compact) Spacer(Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(colors.brandSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = colors.brand,
                    modifier = Modifier.size(36.dp),
                )
            }
            Text(
                text = stringResource(R.string.onboarding_done_title),
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 20.dp),
            )
            Text(
                text = stringResource(R.string.onboarding_done_desc),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colors.textTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )

            Spacer(Modifier.height(24.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.layer)
                    .padding(6.dp),
            ) {
                WelcomeRow(
                    icon = Icons.Outlined.Tune,
                    title = stringResource(R.string.section_model),
                    summary = model.ifBlank { "—" },
                )
                WelcomeDivider()
                WelcomeRow(
                    icon = Icons.Outlined.Lock,
                    title = stringResource(R.string.onboarding_setup_permission),
                    summary = permissionLabel,
                )
                WelcomeDivider()
                WelcomeRow(
                    icon = Icons.Outlined.Terminal,
                    title = stringResource(R.string.onboarding_setup_termux),
                    summary = stringResource(
                        if (termuxEnabled) R.string.onboarding_done_enabled else R.string.onboarding_done_disabled,
                    ),
                )
            }

            if (!compact) Spacer(Modifier.weight(1.05f))
        }
    }
}

@Composable
private fun TermuxStep(
    installed: Boolean,
    granted: Boolean,
    enabled: Boolean,
    message: String?,
    copiedCommand: String?,
    onToggle: (Boolean) -> Unit,
    onGrant: () -> Unit,
    onDownload: () -> Unit,
    onCopy: (String) -> Unit,
    onRecheck: () -> Unit,
) {
    val colors = DsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.onboarding_termux_title),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Text(
            text = stringResource(R.string.onboarding_termux_desc),
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
        )

        TermuxStatusRow(
            title = stringResource(R.string.onboarding_termux_install),
            status = stringResource(
                if (installed) R.string.onboarding_termux_installed else R.string.onboarding_termux_not_installed,
            ),
            ok = installed,
            action = if (installed) {
                null
            } else {
                stringResource(R.string.onboarding_termux_download) to onDownload
            },
        )
        TermuxStatusRow(
            title = stringResource(R.string.onboarding_termux_permission),
            status = stringResource(
                if (granted) R.string.onboarding_termux_granted else R.string.onboarding_termux_not_granted,
            ),
            ok = granted,
            action = if (granted) {
                null
            } else {
                stringResource(R.string.onboarding_termux_grant) to onGrant
            },
        )
        TextButton(onClick = onRecheck) {
            Text(stringResource(R.string.onboarding_termux_recheck), fontSize = 12.sp, color = colors.brand)
        }

        Text(
            text = stringResource(R.string.onboarding_termux_steps),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
        )
        CommandRow(TERMUX_CMD_STORAGE, copiedCommand == TERMUX_CMD_STORAGE) { onCopy(TERMUX_CMD_STORAGE) }
        CommandRow(TERMUX_CMD_EXTERNAL, copiedCommand == TERMUX_CMD_EXTERNAL) { onCopy(TERMUX_CMD_EXTERNAL) }
        Text(
            text = stringResource(R.string.onboarding_termux_restart),
            fontSize = 11.sp,
            lineHeight = 17.sp,
            color = colors.textTertiary,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.card)
                .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.onboarding_termux_enable),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
                Text(
                    text = stringResource(R.string.onboarding_termux_enable_desc),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = enabled, onCheckedChange = onToggle)
        }

        message?.let { text ->
            Text(
                text = text,
                fontSize = 11.sp,
                lineHeight = 17.sp,
                color = colors.danger,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }
    }
}

@Composable
private fun TermuxStatusRow(
    title: String,
    status: String,
    ok: Boolean,
    action: Pair<String, () -> Unit>?,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                color = colors.textPrimary,
            )
            Text(
                text = status,
                fontSize = 11.sp,
                color = if (ok) colors.brand else colors.textTertiary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (action != null) {
            TextButton(onClick = action.second) {
                Text(action.first, fontSize = 13.sp)
            }
        } else {
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.brand,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CommandRow(command: String, copied: Boolean, onCopy: () -> Unit) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = command,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onCopy) {
            Icon(
                imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                contentDescription = stringResource(
                    if (copied) R.string.onboarding_termux_copied else R.string.onboarding_termux_copy,
                ),
                tint = if (copied) colors.brand else colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ModelRow(model: String, selected: Boolean, onClick: () -> Unit) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = model,
            fontSize = 13.sp,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.brand,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun PermissionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .border(
                width = 1.dp,
                color = if (selected) colors.brand else colors.border,
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
            )
            Text(
                text = description,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.brand,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
