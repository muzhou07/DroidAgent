package com.muzhou.droidagent.ui.settings.app

import com.muzhou.droidagent.BuildConfig
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.theme.DsTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.muzhou.droidagent.ui.settings.components.SectionLabel
import com.muzhou.droidagent.ui.settings.components.SettingsGroup
import com.muzhou.droidagent.ui.settings.components.SettingsNavRow

@Composable
internal fun AboutSettingsPage(
    onShowLicense: () -> Unit,
    onOpenUrl: (String) -> Unit,
    checkingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
) {
    val colors = DsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .safeBottomPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
    ) {
        SectionLabel(stringResource(R.string.section_app))
        SettingsGroup {
            SettingsNavRow(
                Icons.Outlined.Info,
                stringResource(R.string.version),
                if (checkingUpdate) stringResource(R.string.checking) else "v${BuildConfig.VERSION_NAME}",
            ) {
                onCheckUpdate()
            }
            SettingsNavRow(Icons.Outlined.Description, stringResource(R.string.licenses), "MIT") { onShowLicense() }
        }
        SectionLabel(stringResource(R.string.section_project))
        SettingsGroup {
            SettingsNavRow(Icons.Outlined.Link, stringResource(R.string.github_repo), "muzhou07/DroidAgent") {
                onOpenUrl("https://github.com/muzhou07/DroidAgent")
            }
            SettingsNavRow(Icons.Outlined.Link, stringResource(R.string.author), "muzhou07") {
                onOpenUrl("https://github.com/muzhou07")
            }
        }
        SectionLabel(stringResource(R.string.section_references))
        SettingsGroup {
            SettingsNavRow(Icons.Outlined.Link, "DeepSeek chat-demo", stringResource(R.string.ref_ui)) {
                onOpenUrl("https://github.com/deepseek-ai/chat-demo")
            }
            SettingsNavRow(Icons.Outlined.Link, "DeepSeek Harness", stringResource(R.string.ref_arch)) {
                onOpenUrl("https://github.com/deepseek-ai/deepseek-harness")
            }
            SettingsNavRow(Icons.Outlined.Link, "Miuix", stringResource(R.string.ref_style)) {
                onOpenUrl("https://github.com/compose-miuix-ui/miuix")
            }
            SettingsNavRow(Icons.Outlined.Link, "Operit", stringResource(R.string.ref_web)) {
                onOpenUrl("https://github.com/AAswordman/Operit")
            }
        }
    }
}

