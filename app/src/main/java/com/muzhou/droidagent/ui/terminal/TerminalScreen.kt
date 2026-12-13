package com.muzhou.droidagent.ui.terminal

import com.muzhou.droidagent.data.shell.ShellProvider
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.R
import com.muzhou.droidagent.ui.components.CircleBackButton
import com.muzhou.droidagent.ui.theme.DsTheme
import com.muzhou.droidagent.ui.workspaceDisplayName
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Delete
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.muzhou.droidagent.ui.safeBottomPadding
import com.muzhou.droidagent.ui.safeTopPadding

@Composable
private fun backendLabel(name: String?): String = when (name) {
    null -> stringResource(R.string.term_shell_unavailable)
    "Built-in Shell" -> stringResource(R.string.kernel_local_terminal)
    else -> name
}

@Composable
fun TerminalScreen(
    workspace: Workspace,
    termuxEnabled: Boolean,
    onBack: () -> Unit,
) {
    val colors = DsTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shell = remember(workspace.id, workspace.path, workspace.uri, termuxEnabled) {
        runCatching { ShellProvider(context, termuxEnabled).forWorkspace(workspace) }.getOrNull()
    }
    var output by rememberSaveable(workspace.id) {
        val backend = shell?.backendName
        val backendLabel = when (backend) {
            null -> context.getString(R.string.term_unavailable)
            "Built-in Shell" -> context.getString(R.string.kernel_local_terminal)
            else -> backend
        }
        mutableStateOf(
            context.getString(R.string.term_app_title) + "\n" +
                "${workspaceDisplayName(context, workspace)} · $backendLabel\n\n",
        )
    }
    var command by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    fun appendOutput(text: String) {
        // 限制保存到 Bundle 的终端输出大小，避免 rememberSaveable 触发 TransactionTooLarge。
        output = (output + text).takeLast(200_000)
    }

    LaunchedEffect(output) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    fun run() {
        val cmd = command.trim()
        if (cmd.isEmpty() || running) return
        val executor = shell
        appendOutput("$ $cmd\n")
        command = ""
        if (executor == null) {
            appendOutput(context.getString(R.string.term_unsupported) + "\n\n")
            return
        }
        running = true
        scope.launch {
            try {
                val result = executor.run(cmd, 300_000)
                appendOutput(
                    buildString {
                        append(result.combined())
                        append("\n")
                        append(
                            context.getString(
                                R.string.term_exit,
                                result.exitCode,
                                if (result.timedOut) context.getString(R.string.term_timeout) else "",
                                result.durationMs,
                            ),
                        )
                        append("\n\n")
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                appendOutput(context.getString(R.string.term_run_failed, e.message.orEmpty()) + "\n\n")
            } finally {
                running = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeTopPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircleBackButton(onClick = onBack)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.term_title),
                    fontSize = 15.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "${workspaceDisplayName(context, workspace)} · ${backendLabel(shell?.backendName)}",
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    color = colors.textTertiary,
                )
            }
            IconButton(onClick = { output = "" }) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.term_clear), tint = colors.textSecondary)
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.codeBackground)
                .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
        ) {
            SelectionContainer {
                Text(
                    text = output,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    lineHeight = 18.sp,
                    color = colors.textPrimary,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(10.dp),
                )
            }
            if (running) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(14.dp),
                    strokeWidth = 2.dp,
                    color = colors.brand,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeBottomPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.card)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.brand)
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = command,
                onValueChange = { command = it },
                modifier = Modifier.weight(1f),
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 13.sp,
                    color = colors.textPrimary,
                ),
                cursorBrush = SolidColor(colors.brand),
                maxLines = 3,
                decorationBox = { inner ->
                    Box {
                        if (command.isEmpty()) {
                            Text(
                                stringResource(R.string.term_placeholder),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 13.sp,
                                color = colors.textTertiary,
                            )
                        }
                        inner()
                    }
                },
            )
            IconButton(
                onClick = { run() },
                enabled = command.isNotBlank() && !running,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.term_run),
                    tint = if (command.isNotBlank() && !running) colors.brand else colors.textTertiary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}
