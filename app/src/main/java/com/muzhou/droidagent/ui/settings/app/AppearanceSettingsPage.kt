package com.muzhou.droidagent.ui.settings.app

import com.muzhou.droidagent.R
import com.muzhou.droidagent.data.ThemeMode
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.theme.DsTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muzhou.droidagent.ui.settings.components.SectionLabel
import com.muzhou.droidagent.ui.settings.components.SettingsGroup

@Composable
internal fun AppearanceSettingsPage(
    theme: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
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
        SectionLabel(stringResource(R.string.theme))
        SettingsGroup {
            ThemeMode.entries.forEach { mode ->
                val (icon, labelRes) = when (mode) {
                    ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto to R.string.theme_system
                    ThemeMode.LIGHT -> Icons.Outlined.LightMode to R.string.theme_light
                    ThemeMode.DARK -> Icons.Outlined.DarkMode to R.string.theme_dark
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(mode) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(
                        stringResource(labelRes),
                        fontSize = 14.sp,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    if (theme == mode) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = null,
                            tint = colors.brand,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

