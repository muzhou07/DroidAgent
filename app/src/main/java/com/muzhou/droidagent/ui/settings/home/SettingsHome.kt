package com.muzhou.droidagent.ui.settings.home

import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.safeBottomPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.muzhou.droidagent.ui.settings.SettingsPage
import com.muzhou.droidagent.ui.settings.components.SectionLabel
import com.muzhou.droidagent.ui.settings.components.SettingsGroup
import com.muzhou.droidagent.ui.settings.components.SettingsNavRow
import com.muzhou.droidagent.ui.settings.components.languageLabelRes

@Composable
internal fun SettingsHome(
    model: String,
    mcpSummary: String,
    toolsSummary: String,
    theme: String,
    languageTag: String,
    version: String,
    onOpen: (SettingsPage) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .safeBottomPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
    ) {
        SectionLabel(stringResource(R.string.section_model))
        SettingsGroup {
            SettingsNavRow(
                Icons.Outlined.Tune,
                stringResource(R.string.nav_model),
                model.ifBlank { stringResource(R.string.not_configured) },
            ) {
                onOpen(SettingsPage.MODEL)
            }
        }
        SectionLabel(stringResource(R.string.section_agent))
        SettingsGroup {
            SettingsNavRow(Icons.Outlined.Lock, stringResource(R.string.nav_agent), "") {
                onOpen(SettingsPage.PERMISSION)
            }
            SettingsNavRow(Icons.Outlined.Build, stringResource(R.string.nav_tools), toolsSummary) {
                onOpen(SettingsPage.TOOLS)
            }
            SettingsNavRow(Icons.Outlined.Extension, stringResource(R.string.nav_mcp), mcpSummary) {
                onOpen(SettingsPage.MCP)
            }
        }
        SectionLabel(stringResource(R.string.section_app))
        SettingsGroup {
            SettingsNavRow(Icons.Outlined.Palette, stringResource(R.string.nav_appearance), theme) {
                onOpen(SettingsPage.APPEARANCE)
            }
            SettingsNavRow(
                Icons.Outlined.Language,
                stringResource(R.string.nav_language),
                stringResource(languageLabelRes(languageTag)),
            ) {
                onOpen(SettingsPage.LANGUAGE)
            }
        }
        SectionLabel(stringResource(R.string.section_about))
        SettingsGroup {
            SettingsNavRow(Icons.Outlined.Info, stringResource(R.string.nav_about), version) {
                onOpen(SettingsPage.ABOUT)
            }
        }
    }
}
