package com.muzhou.droidagent.ui.settings.model

import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.llm.ModelCatalog
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.ModelProvider
import com.muzhou.droidagent.data.activeModelName
import com.muzhou.droidagent.data.activeProvider
import com.muzhou.droidagent.data.normalizeActiveProvider
import com.muzhou.droidagent.ui.components.MiuixSlider
import com.muzhou.droidagent.ui.components.MiuixDeleteDialog
import com.muzhou.droidagent.ui.reasoningEffortLabel
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.theme.DsTheme
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalFocusManager
import com.muzhou.droidagent.ui.settings.components.AnimatedSettingsDetails
import com.muzhou.droidagent.ui.settings.components.SectionLabel
import com.muzhou.droidagent.ui.settings.components.SettingsField
import com.muzhou.droidagent.ui.settings.components.SettingsGroup
import com.muzhou.droidagent.ui.settings.components.headersToText
import com.muzhou.droidagent.ui.settings.components.textToHeaders

@Composable
internal fun ModelSettingsPage(
    draft: AppSettings,
    onChange: (AppSettings) -> Unit,
    advanced: Boolean,
    onToggleAdvanced: () -> Unit,
) {
    val colors = DsTheme.colors
    val focusManager = LocalFocusManager.current
    var showModelPicker by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<ModelProvider?>(null) }
    var creatingProvider by remember { mutableStateOf(false) }
    var providerToDelete by remember { mutableStateOf<ModelProvider?>(null) }
    // providerId -> (true = 连接成功, false = 连接失败, 缺失 = 检测中)
    var providerStatus by remember { mutableStateOf<Map<String, Boolean?>>(emptyMap()) }

    LaunchedEffect(draft.providers) {
        providerStatus = emptyMap()
        draft.providers.filter { it.enabled }.forEach { provider ->
            launch {
                val ok = runCatching {
                    withContext(Dispatchers.IO) {
                        ModelCatalog.fetchModels(provider.baseUrl, provider.apiKey, draft.extraHeaders, provider.api)
                    }
                }.isSuccess
                providerStatus = providerStatus + (provider.id to ok)
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .safeBottomPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
    ) {
        val activeProvider = draft.activeProvider()
        val activeModel = draft.activeModelName()
        val hasModel = activeModel.isNotBlank()

        SectionLabel(stringResource(R.string.section_current_model))
        SettingsGroup(padding = 6.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showModelPicker = true }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (hasModel) activeModel
                        else stringResource(R.string.model_unavailable),
                        fontSize = 13.sp,
                        color = if (hasModel) colors.textPrimary else colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            activeProvider != null -> activeProvider.name
                            draft.providers.isEmpty() -> stringResource(R.string.provider_empty)
                            else -> stringResource(R.string.provider_all_disabled)
                        },
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (!hasModel) {
            Text(
                text = stringResource(R.string.model_unavailable_hint),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = colors.warning,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
            )
        }

        SectionLabel(stringResource(R.string.section_providers))
        SettingsGroup(padding = 2.dp) {
            draft.providers.forEachIndexed { index, provider ->
                if (index > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .height(1.dp)
                            .background(colors.border),
                    )
                }
                ProviderRow(
                    provider = provider,
                    enabled = provider.enabled,
                    status = providerStatus[provider.id],
                    onToggle = { enabled ->
                        val providers = draft.providers.map {
                            if (it.id == provider.id) it.copy(enabled = enabled) else it
                        }
                        onChange(
                            draft.copy(providers = providers).normalizeActiveProvider(),
                        )
                    },
                    onEdit = { editingProvider = provider },
                    onDelete = { providerToDelete = provider },
                )
            }
            if (draft.providers.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .height(1.dp)
                        .background(colors.border),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { creatingProvider = true }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Add,
                    contentDescription = null,
                    tint = colors.brand,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.provider_add),
                    fontSize = 13.sp,
                    color = colors.brand,
                )
            }
        }

        ReasoningEffortSelector(draft.reasoningEffort) { effort ->
            if (effort != null) onChange(draft.copy(reasoningEffort = effort))
        }
        SectionLabel(stringResource(R.string.advanced))
        SettingsGroup(padding = 14.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (advanced) focusManager.clearFocus()
                        onToggleAdvanced()
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.advanced_settings),
                    fontSize = 13.sp,
                    color = DsTheme.colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = DsTheme.colors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedSettingsDetails(visible = advanced, label = "modelAdvanced") {
                Text(
                    "${stringResource(R.string.temperature)}: ${"%.2f".format(draft.temperature)}",
                    fontSize = 12.sp,
                    color = DsTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                MiuixSlider(
                    value = draft.temperature.toFloat(),
                    onValueChange = { onChange(draft.copy(temperature = it.toDouble())) },
                    valueRange = 0f..2f,
                    steps = 19,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                SettingsField(
                    label = stringResource(R.string.max_output_tokens),
                    value = draft.maxTokens.toString(),
                    onValueChange = { onChange(draft.copy(maxTokens = it.toIntOrNull() ?: 0)) },
                    keyboardType = KeyboardType.Number,
                )
                SettingsField(
                    label = stringResource(R.string.context_window_tokens),
                    value = draft.contextWindow.toString(),
                    onValueChange = { onChange(draft.copy(contextWindow = it.toIntOrNull() ?: 64000)) },
                    keyboardType = KeyboardType.Number,
                )
                SettingsField(
                    label = stringResource(R.string.max_tool_rounds),
                    value = draft.maxIterations.toString(),
                    onValueChange = { onChange(draft.copy(maxIterations = it.toIntOrNull() ?: 40)) },
                    keyboardType = KeyboardType.Number,
                )
                SettingsField(
                    label = stringResource(R.string.custom_headers),
                    value = headersToText(draft.extraHeaders),
                    onValueChange = { onChange(draft.copy(extraHeaders = textToHeaders(it))) },
                    minLines = 3,
                )
            }
        }
    }

    if (showModelPicker) {
        ModelPickerDialog(
            providers = draft.providers.filter { it.enabled && it.models.isNotEmpty() },
            activeProviderId = draft.activeProviderId,
            activeModel = draft.activeModelName(),
            onSelect = { providerId, model ->
                onChange(draft.copy(activeProviderId = providerId, activeModel = model))
            },
            onDismissRequest = { showModelPicker = false },
        )
    }

    val editing = editingProvider
    if (creatingProvider || editing != null) {
        ProviderEditorDialog(
            initial = editing,
            otherNames = draft.providers.filter { it.id != editing?.id }.map { it.name },
            extraHeaders = draft.extraHeaders,
            onSave = { provider ->
                val providers = if (draft.providers.any { it.id == provider.id }) {
                    draft.providers.map { if (it.id == provider.id) provider else it }
                } else {
                    draft.providers + provider
                }
                onChange(draft.copy(providers = providers).normalizeActiveProvider())
                editingProvider = null
                creatingProvider = false
            },
            onDismissRequest = {
                editingProvider = null
                creatingProvider = false
            },
        )
    }

    providerToDelete?.let { target ->
        MiuixDeleteDialog(
            title = stringResource(R.string.provider_delete),
            message = stringResource(R.string.provider_delete_confirm, target.name),
            onDismissRequest = { providerToDelete = null },
            onConfirm = {
                val providers = draft.providers.filterNot { it.id == target.id }
                onChange(draft.copy(providers = providers).normalizeActiveProvider())
                providerToDelete = null
            },
        )
    }
}

@Composable
private fun ProviderRow(
    provider: ModelProvider,
    enabled: Boolean,
    status: Boolean?,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DsTheme.colors
    val statusColor = when {
        !enabled -> colors.textTertiary
        status == true -> colors.success
        status == false -> colors.danger
        else -> colors.textTertiary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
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
            Text(
                provider.name,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.provider_row_summary,
                    provider.models.size,
                    provider.baseUrl,
                ),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = colors.textTertiary,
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
            checked = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(end = 4.dp),
        )
    }
}

@Composable
internal fun ReasoningEffortSelector(
    current: ReasoningEffort?,
    allowAuto: Boolean = false,
    onSelect: (ReasoningEffort?) -> Unit,
) {
    SectionLabel(stringResource(R.string.reasoning_effort))
    SettingsGroup(padding = 14.dp) {
        ReasoningEffortControl(current, allowAuto, onSelect)
    }
}

@Composable
internal fun ReasoningEffortControl(
    current: ReasoningEffort?,
    allowAuto: Boolean,
    onSelect: (ReasoningEffort?) -> Unit,
) {
    val colors = DsTheme.colors
    val options = if (allowAuto) listOf(null) + ReasoningEffort.entries else ReasoningEffort.entries
    val selectedBackground = if (colors.dark) Color.White.copy(alpha = 0.14f) else colors.layer
    val selectedIndex = options.indexOf(current).coerceAtLeast(0)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "reasoningEffort",
    )
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(colors.card)
            .padding(3.dp),
    ) {
        val segmentWidth = maxWidth / options.size
        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationX = segmentWidth.toPx() * animatedIndex
                }
                .width(segmentWidth)
                .height(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(selectedBackground),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { effort ->
                val selected = current == effort
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .selectable(selected = selected, onClick = { onSelect(effort) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (effort == null) stringResource(R.string.subagent_effort_auto) else reasoningEffortLabel(effort),
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        color = if (selected) colors.textPrimary else colors.textSecondary,
                    )
                }
            }
        }
    }
}
