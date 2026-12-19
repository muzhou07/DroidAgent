package com.muzhou.droidagent.ui.settings.model

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.llm.ModelCatalog
import com.muzhou.droidagent.agent.llm.LlmApi
import com.muzhou.droidagent.agent.llm.normalizeBaseUrl
import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.ui.components.MiuixTextField
import com.muzhou.droidagent.ui.components.MiuixDropdownMenu
import com.muzhou.droidagent.ui.components.MiuixMenuItem
import com.muzhou.droidagent.ui.components.MiuixMenuPlacement
import com.muzhou.droidagent.ui.components.MiuixWindowDialog
import com.muzhou.droidagent.ui.theme.DsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 选择当前使用的提供商与模型，窗口式弹窗，与 MIT 弹窗一致。 */
@Composable
fun ModelPickerDialog(
    providers: List<ModelProvider>,
    activeProviderId: String,
    activeModel: String,
    onSelect: (providerId: String, model: String) -> Unit,
    onDismissRequest: () -> Unit,
    allowInherit: Boolean = false,
    inheritSelected: Boolean = false,
    onSelectInherit: (() -> Unit)? = null,
    chooseSelected: Boolean = false,
    onSelectChoose: (() -> Unit)? = null,
) {
    val colors = DsTheme.colors
    var selectedProviderId by remember { mutableStateOf(activeProviderId) }
    var selectedModel by remember { mutableStateOf(activeModel) }
    var selectedInherit by remember { mutableStateOf(allowInherit && inheritSelected) }
    var selectedChoose by remember { mutableStateOf(chooseSelected) }
    MiuixWindowDialog(
        title = stringResource(R.string.model_picker_title),
        confirmText = stringResource(R.string.action_done),
        onConfirm = {
            if (selectedChoose) {
                onSelectChoose?.invoke()
            } else if (selectedInherit) {
                onSelectInherit?.invoke()
            } else if (selectedProviderId.isNotBlank() && selectedModel.isNotBlank()) {
                onSelect(selectedProviderId, selectedModel)
            }
            onDismissRequest()
        },
        dismissText = null,
        onDismissRequest = onDismissRequest,
    ) {
        if (allowInherit && onSelectInherit != null) {
            ModelModeRow(stringResource(R.string.subagent_model_follow_main), selectedInherit) {
                selectedInherit = true
                selectedChoose = false
            }
        }
        if (onSelectChoose != null) {
            ModelModeRow(stringResource(R.string.subagent_model_choose), selectedChoose) {
                selectedInherit = false
                selectedChoose = true
            }
        }
        if (providers.isEmpty()) {
            Text(
                stringResource(R.string.model_unavailable),
                fontSize = 12.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        providers.forEach { provider ->
            Text(
                text = provider.name,
                fontSize = 11.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
            )
            if (provider.models.isEmpty()) {
                Text(
                    stringResource(R.string.provider_no_models),
                    fontSize = 12.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            provider.models.forEach { model ->
                val selected = !selectedInherit && !selectedChoose && provider.id == selectedProviderId && model == selectedModel
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selectedInherit = false
                            selectedChoose = false
                            selectedProviderId = provider.id
                            selectedModel = model
                        }
                        .padding(horizontal = 2.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = model,
                        fontSize = 13.5.sp,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
        }
    }
}

@Composable
private fun ModelModeRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.5.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
        if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.brand, modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
internal fun ProviderApiSelector(api: LlmApi, onSelect: (LlmApi) -> Unit) {
    val colors = DsTheme.colors
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = true }.padding(horizontal = 8.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.provider_api_type), fontSize = 13.sp, color = colors.textPrimary)
            Spacer(Modifier.weight(1f))
            Text(api.label, fontSize = 12.sp, color = colors.textSecondary, maxLines = 1)
            Spacer(Modifier.width(5.dp))
            Icon(Icons.Outlined.ExpandMore, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(15.dp))
        }
        MiuixDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            placement = MiuixMenuPlacement.BELOW_END,
        ) {
            LlmApi.entries.forEach { option ->
                MiuixMenuItem(
                    text = option.label,
                    selected = api == option,
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** 新建或编辑一个提供商，窗口式弹窗，与 MIT 弹窗一致。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderEditorDialog(
    initial: ModelProvider?,
    otherNames: List<String> = emptyList(),
    extraHeaders: Map<String, String> = emptyMap(),
    onSave: (ModelProvider) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val colors = DsTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var api by remember { mutableStateOf(initial?.api ?: LlmApi.OPENAI_CHAT) }
    var apiKey by remember { mutableStateOf(initial?.apiKey.orEmpty()) }
    var models by remember { mutableStateOf(initial?.models.orEmpty()) }
    var newModel by remember { mutableStateOf("") }
    var modelQuery by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var fetchMessage by remember { mutableStateOf<String?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    val nameTaken = otherNames.any { it.equals(name.trim(), ignoreCase = true) }

    fun startFetch() {
        if (fetching) return
        fetching = true
        fetchMessage = null
        val url = baseUrl
        val key = apiKey
        val protocol = api
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    ModelCatalog.fetchModels(url, key, extraHeaders, protocol)
                }
            }
            fetching = false
            if (url != baseUrl || key != apiKey || protocol != api) return@launch
            result.onSuccess { fetched ->
                if (fetched.isNotEmpty()) {
                    models = (models + fetched).distinct().sorted()
                }
                fetchFailed = fetched.isEmpty()
                fetchMessage = if (fetched.isEmpty()) {
                    context.getString(R.string.provider_fetch_empty)
                } else {
                    context.getString(R.string.provider_fetched_count, fetched.size)
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                fetchFailed = true
                fetchMessage = context.getString(
                    R.string.provider_fetch_failed,
                    error.message ?: error.javaClass.simpleName,
                )
            }
        }
    }

    // 打开弹窗时自动拉取一次模型列表，避免手动点击。
    LaunchedEffect(Unit) {
        if (baseUrl.isNotBlank()) startFetch()
    }

    MiuixWindowDialog(
        title = stringResource(if (initial == null) R.string.provider_add else R.string.provider_edit),
        confirmText = stringResource(R.string.action_save),
        onConfirm = {
            onSave(
                ModelProvider(
                    id = initial?.id ?: ("p_" + System.currentTimeMillis().toString(36)),
                    name = name.trim(),
                    baseUrl = normalizeBaseUrl(baseUrl),
                    apiKey = apiKey.trim(),
                    models = models,
                    enabled = initial?.enabled ?: true,
                    api = api,
                ),
            )
            onDismissRequest()
        },
        dismissText = stringResource(R.string.action_cancel),
        onDismissRequest = onDismissRequest,
        confirmEnabled = name.isNotBlank() && !nameTaken && baseUrl.isNotBlank(),
    ) {
        MiuixTextField(
            value = name,
            onValueChange = { name = it },
            label = stringResource(R.string.provider_name),
            placeholder = stringResource(R.string.provider_name_hint),
        )
        if (nameTaken) {
            Text(
                stringResource(R.string.provider_name_taken),
                fontSize = 11.sp,
                color = colors.danger,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
        ProviderApiSelector(api) {
            api = it
            fetchMessage = null
            fetchFailed = false
        }
        MiuixTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = stringResource(R.string.base_url),
            placeholder = api.defaultBaseUrl,
        )
        MiuixTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = stringResource(R.string.api_key),
            placeholder = "sk-…",
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailing = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(
                            if (showKey) R.string.hide_key else R.string.show_key,
                        ),
                        tint = colors.textTertiary,
                    )
                }
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.provider_models),
                fontSize = 11.sp,
                color = colors.textTertiary,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.layer)
                    .clickable(enabled = !fetching) { startFetch() },
                contentAlignment = Alignment.Center,
            ) {
                if (fetching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.5.dp,
                        color = colors.brand,
                    )
                } else {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.provider_refresh_models),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        fetchMessage?.let { message ->
            Text(
                text = message,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = if (fetchFailed) colors.danger else colors.textTertiary,
                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
            )
        }

        if (fetchMessage == null) {
            Text(
                stringResource(R.string.provider_model_total, models.size),
                fontSize = 11.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
            )
        }

        if (models.size > 10) {
            MiuixTextField(
                value = modelQuery,
                onValueChange = { modelQuery = it },
                label = stringResource(R.string.provider_search_models),
                placeholder = stringResource(R.string.provider_search_models),
            )
        }

        val visibleModels = if (modelQuery.isBlank()) {
            models
        } else {
            models.filter { it.contains(modelQuery.trim(), ignoreCase = true) }
        }
        if (models.isEmpty()) {
            Text(
                stringResource(R.string.provider_no_models),
                fontSize = 12.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
            )
        } else if (visibleModels.isEmpty()) {
            Text(
                stringResource(R.string.provider_no_match),
                fontSize = 12.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                visibleModels.forEach { model ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.dp, colors.border, CircleShape)
                            .padding(start = 12.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = model,
                            fontSize = 12.5.sp,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(colors.layer)
                                .clickable { models = models - model },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.provider_remove_model),
                                tint = colors.textTertiary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MiuixTextField(
                value = newModel,
                onValueChange = { newModel = it },
                label = stringResource(R.string.provider_model_name),
                placeholder = "deepseek-flash",
                modifier = Modifier.weight(1f),
            )
            val canAdd = newModel.isNotBlank() && newModel.trim() !in models
            Button(
                onClick = {
                    val value = newModel.trim()
                    models = (models + value).distinct()
                    newModel = ""
                },
                enabled = canAdd,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brand,
                    contentColor = Color.White,
                    disabledContainerColor = colors.card,
                    disabledContentColor = colors.textTertiary,
                ),
                contentPadding = PaddingValues(horizontal = 20.dp),
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .height(44.dp),
            ) {
                Text(stringResource(R.string.provider_add_model), fontSize = 13.sp)
            }
        }
    }
}
