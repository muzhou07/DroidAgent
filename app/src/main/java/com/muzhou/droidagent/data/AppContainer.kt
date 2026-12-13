package com.muzhou.droidagent.data

import com.muzhou.droidagent.agent.llm.OpenAiClient
import com.muzhou.droidagent.agent.mcp.McpManager
import com.muzhou.droidagent.agent.web.WebTools
import com.muzhou.droidagent.data.web.WebViewBrowser
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val context: Context get() = appContext
    val localizedContext: Context get() = AppLocale.wrap(appContext)
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val db = SessionStore(appContext)
    val settings = SettingsRepository(appContext, appScope)
    val client = OpenAiClient()
    val web = WebTools(browser = WebViewBrowser(appContext))
    val mcp = McpManager()
    val jobs = com.muzhou.droidagent.agent.shell.ShellJobManager(
        appContext.cacheDir,
        appScope,
    ) { pid ->
        runCatching { android.os.Process.sendSignal(pid.toInt(), 9) }
    }
    val runner = AgentRunner(appContext, mcp, web, client, jobs)

    init {
        appScope.launch {
            db.ensureDefaultWorkspace()
            runCatching { settings.migrateSecrets() }
            runCatching { db.migrateMcpSecrets() }
            runCatching { mcp.reload(db.listMcpServers()) }
        }
    }

    fun refreshMcp() {
        appScope.launch {
            runCatching { mcp.reload(db.listMcpServers()) }
        }
    }
}
