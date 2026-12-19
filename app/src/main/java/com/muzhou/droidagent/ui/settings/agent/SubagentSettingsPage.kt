package com.muzhou.droidagent.ui.settings.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.BuiltInSubagents
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.GeneralSubagentSettings
import com.muzhou.droidagent.data.resolveModelBinding
import com.muzhou.droidagent.data.SubagentBinding
import com.muzhou.droidagent.data.SubagentBindingStatus
import com.muzhou.droidagent.data.SubagentLimits
import com.muzhou.droidagent.data.SubagentProfile
import com.muzhou.droidagent.data.resolveSubagentBinding
import com.muzhou.droidagent.ui.components.MiuixDeleteDialog
import com.muzhou.droidagent.ui.components.MiuixDropdownMenu
import com.muzhou.droidagent.ui.components.MiuixMenuItem
import com.muzhou.droidagent.ui.components.MiuixMenuPlacement
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.settings.components.AnimatedSettingsDetails
import com.muzhou.droidagent.ui.settings.components.SectionLabel
import com.muzhou.droidagent.ui.settings.components.SettingsField
import com.muzhou.droidagent.ui.settings.components.SettingsGroup
import com.muzhou.droidagent.ui.settings.model.ReasoningEffortControl
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.ui.settings.model.ModelPickerDialog
import com.muzhou.droidagent.ui.theme.DsTheme

@Composable
internal fun SubagentSettingsPage(
    profiles: List<SubagentProfile>,
    settings: AppSettings,
    onGeneralChange: (GeneralSubagentSettings) -> Unit,
    onAdd: () -> Unit,
    onEdit: (SubagentProfile) -> Unit,
    onDelete: (SubagentProfile) -> Unit,
    onToggle: (String, Boolean) -> Unit,
) {
    val colors = DsTheme.colors
    val canAdd = profiles.size < SubagentLimits.MAX_PROFILES
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .safeBottomPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
    ) {
        val general = settings.generalSubagent
        SubagentRunSettings(
            settings = settings,
            providerId = general.providerId,
            model = general.model,
            choose = general.chooseModel,
            onSelect = { provider, model, choose ->
                onGeneralChange(general.copy(providerId = provider, model = model, chooseModel = choose))
            },
            general = true,
            effort = general.effort,
            onEffortChange = { onGeneralChange(general.copy(effort = it)) },
            mode = general.mode,
            onModeChange = { onGeneralChange(general.copy(mode = it)) },
        )

        SectionLabel(stringResource(R.string.subagent_specialists))
        Text(
            stringResource(R.string.subagent_routing),
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
        )
        SettingsGroup(padding = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .border(1.dp, colors.border, RoundedCornerShape(9.dp))
                    .clickable(enabled = canAdd, onClick = onAdd)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Add,
                    contentDescription = null,
                    tint = if (canAdd) colors.brand else colors.textTertiary,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.subagent_add),
                    fontSize = 12.5.sp,
                    color = if (canAdd) colors.brand else colors.textTertiary,
                )
            }
            if (!canAdd) {
                Text(
                    stringResource(R.string.subagent_limit_reached, SubagentLimits.MAX_PROFILES),
                    fontSize = 11.sp,
                    color = colors.warning,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
            if (profiles.isEmpty()) {
                Text(
                    stringResource(R.string.subagent_empty),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                )
            }
            profiles.forEach { profile ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .height(1.dp)
                        .background(colors.border),
                )
                SubagentRow(
                    profile = profile,
                    binding = settings.resolveSubagentBinding(profile),
                    onEdit = { onEdit(profile) },
                    onDelete = { onDelete(profile) },
                    onToggle = { onToggle(profile.id, it) },
                )
            }
        }
    }
}

@Composable
private fun SubagentRow(
    profile: SubagentProfile,
    binding: SubagentBinding,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(start = 10.dp, end = 2.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                profile.name,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (profile.enabled) colors.textPrimary else colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                profile.description,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = colors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subagentModelLabel(binding),
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                color = if (binding.usable) colors.textTertiary else colors.warning,
                maxLines = 1,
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
            checked = profile.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(end = 4.dp).semantics { contentDescription = profile.name },
        )
    }
}

@Composable
internal fun subagentValidationError(
    draft: SubagentProfile,
    existingProfiles: List<SubagentProfile>,
    settings: AppSettings,
): String? {
    val name = draft.name.trim()
    return when {
        name.isEmpty() -> stringResource(R.string.subagent_name_required)
        name.equals(BuiltInSubagents.general.name, ignoreCase = true) -> stringResource(R.string.subagent_name_reserved)
        existingProfiles.any { it.id != draft.id && it.name.equals(name, ignoreCase = true) } ->
            stringResource(R.string.subagent_name_duplicate)
        draft.description.isBlank() -> stringResource(R.string.subagent_description_required)
        !settings.resolveSubagentBinding(draft).usable -> stringResource(R.string.subagent_model_unavailable)
        else -> null
    }
}

@Composable
internal fun SubagentEditorPage(
    draft: SubagentProfile,
    settings: AppSettings,
    error: String?,
    onChange: (SubagentProfile) -> Unit,
) {
    val colors = DsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .safeBottomPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 20.dp),
    ) {
        SectionLabel(stringResource(R.string.subagent_section_basic))
        SettingsGroup(padding = 14.dp) {
            SettingsField(
                label = stringResource(R.string.subagent_name),
                value = draft.name,
                onValueChange = {
                    onChange(draft.copy(name = it.take(SubagentLimits.MAX_NAME_LENGTH)))
                },
            )
            SettingsField(
                label = stringResource(R.string.subagent_description),
                value = draft.description,
                onValueChange = {
                    onChange(draft.copy(description = it.take(SubagentLimits.MAX_DESCRIPTION_LENGTH)))
                },
                placeholder = stringResource(R.string.subagent_description_placeholder),
                minLines = 2,
            )
            SettingsField(
                label = stringResource(R.string.subagent_system_prompt),
                value = draft.systemPrompt,
                onValueChange = { onChange(draft.copy(systemPrompt = it.take(SubagentLimits.MAX_PROMPT_LENGTH))) },
                minLines = 3,
            )
        }

        if (error != null) {
            Text(error, fontSize = 12.sp, color = colors.danger, modifier = Modifier.padding(4.dp))
        }

        SubagentRunSettings(
            settings = settings,
            providerId = draft.providerId,
            model = draft.model,
            onSelect = { provider, model, _ -> onChange(draft.copy(providerId = provider, model = model)) },
            effort = draft.reasoningEffort,
            onEffortChange = { onChange(draft.copy(reasoningEffort = it)) },
            mode = draft.mode,
            onModeChange = { onChange(draft.copy(mode = it)) },
        )
    }
}

@Composable
private fun ColumnScope.SubagentRunSettings(
    settings: AppSettings,
    providerId: String,
    model: String,
    effort: ReasoningEffort?,
    onEffortChange: (ReasoningEffort?) -> Unit,
    mode: AgentMode?,
    onModeChange: (AgentMode?) -> Unit,
    general: Boolean = false,
    choose: Boolean = false,
    onSelect: (String, String, Boolean) -> Unit,
) {
    val colors = DsTheme.colors
    val binding = settings.resolveModelBinding(providerId, model)
    var showModelPicker by remember { mutableStateOf(false) }
    var showModePicker by remember { mutableStateOf(false) }
    if (general) SectionLabel(stringResource(R.string.subagent_general))
    else Spacer(Modifier.height(16.dp))
    SettingsGroup(padding = 6.dp) {
        SubagentSettingRow(
            title = stringResource(R.string.subagent_section_model),
            value = if (choose) stringResource(R.string.subagent_model_choose) else subagentModelLabel(binding),
            valueColor = if (binding.usable) colors.textSecondary else colors.warning,
            onClick = { showModelPicker = true },
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
            Text(
                stringResource(R.string.reasoning_effort),
                fontSize = 13.sp,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
            )
            ReasoningEffortControl(effort, allowAuto = true, onSelect = onEffortChange)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(colors.border))
        Box {
            SubagentSettingRow(
                title = stringResource(R.string.subagent_mode),
                value = subagentModeLabel(mode),
                valueColor = colors.textSecondary,
                onClick = { showModePicker = true },
            )
            MiuixDropdownMenu(
                expanded = showModePicker,
                onDismissRequest = { showModePicker = false },
                placement = MiuixMenuPlacement.BELOW_END,
            ) {
                listOf(null, AgentMode.ACTION, AgentMode.PLAN).forEach { option ->
                    MiuixMenuItem(
                        text = subagentModeLabel(option),
                        selected = mode == option,
                        onClick = {
                            onModeChange(option)
                            showModePicker = false
                        },
                    )
                }
            }
        }
    }

    AnimatedSettingsDetails(visible = choose || binding.status == SubagentBindingStatus.AVAILABLE, label = "subagentProviderNotice") {
        Text(
            stringResource(R.string.subagent_model_data_notice),
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = colors.warning,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }

    if (showModelPicker) {
        ModelPickerDialog(
            providers = settings.providers.filter { it.enabled && it.models.isNotEmpty() },
            activeProviderId = providerId,
            activeModel = model,
            allowInherit = true,
            inheritSelected = !choose && providerId.isBlank() && model.isBlank(),
            onSelectInherit = { onSelect("", "", false) },
            chooseSelected = choose,
            onSelectChoose = if (general) ({ onSelect("", "", true) }) else null,
            onSelect = { provider, selected -> onSelect(provider, selected, false) },
            onDismissRequest = { showModelPicker = false },
        )
    }
}

@Composable
private fun SubagentSettingRow(
    title: String,
    value: String,
    valueColor: Color,
    onClick: () -> Unit,
) {
    val colors = DsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 13.sp, color = colors.textPrimary)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            textAlign = TextAlign.End,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun subagentModeLabel(mode: AgentMode?): String =
    mode?.label ?: stringResource(R.string.subagent_mode_auto)

@Composable
private fun subagentModelLabel(binding: SubagentBinding): String = when (binding.status) {
    SubagentBindingStatus.INHERIT -> stringResource(R.string.subagent_model_follow_main)
    SubagentBindingStatus.AVAILABLE -> "${binding.provider?.name.orEmpty()} / ${binding.model}"
    SubagentBindingStatus.INCOMPLETE,
    SubagentBindingStatus.PROVIDER_MISSING,
    SubagentBindingStatus.PROVIDER_DISABLED,
    SubagentBindingStatus.MODEL_MISSING,
    -> stringResource(R.string.subagent_model_unavailable)
}

@Composable
internal fun SubagentDeleteDialog(
    profile: SubagentProfile,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MiuixDeleteDialog(
        title = stringResource(R.string.subagent_delete_title),
        message = stringResource(R.string.subagent_delete_message, profile.name),
        onDismissRequest = onDismiss,
        onConfirm = onConfirm,
    )
}
