package com.muzhou.droidagent

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.AgentEvent
import com.muzhou.droidagent.agent.CommittedMessage
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.SubagentRunInfo
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.FunctionCall
import com.muzhou.droidagent.agent.llm.ToolCall
import com.muzhou.droidagent.agent.mcp.McpServerConfig
import com.muzhou.droidagent.data.AndroidSecretCipher
import com.muzhou.droidagent.data.SecretCipher
import com.muzhou.droidagent.data.SecretCrypto
import com.muzhou.droidagent.data.SecretCryptoException
import com.muzhou.droidagent.data.SessionStore
import com.muzhou.droidagent.data.SubagentProfile
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import com.muzhou.droidagent.ui.chat.RegenerationAttempt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private object FakeSecretCipher : SecretCipher {
    private const val PREFIX = "test:"

    override fun encryptOrNull(plain: String): String? =
        if (plain.isEmpty()) "" else PREFIX + java.util.Base64.getEncoder()
            .encodeToString(plain.toByteArray(Charsets.UTF_8))

    override fun decryptOrNull(stored: String): String? = when {
        stored.isEmpty() -> ""
        stored.startsWith(PREFIX) -> runCatching {
            String(java.util.Base64.getDecoder().decode(stored.removePrefix(PREFIX)), Charsets.UTF_8)
        }.getOrNull()
        else -> stored
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SessionStoreTest {
    private lateinit var context: Context
    private lateinit var store: SessionStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("droidagent.db")
        SecretCrypto.cipher = FakeSecretCipher
        store = SessionStore(context)
    }

    @After
    fun tearDown() {
        store.close()
        context.deleteDatabase("droidagent.db")
        SecretCrypto.cipher = AndroidSecretCipher
    }

    private fun SQLiteDatabase.restoreSessionsSchemaBeforeVersion9() {
        execSQL(
            """
            CREATE TABLE legacy_sessions (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                workspace_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        execSQL("INSERT INTO legacy_sessions SELECT id, title, workspace_id, created_at, updated_at FROM sessions")
        execSQL("DROP TABLE sessions")
        execSQL("ALTER TABLE legacy_sessions RENAME TO sessions")
        execSQL("CREATE INDEX idx_sessions_updated ON sessions(updated_at DESC)")
    }

    @Test
    fun defaultWorkspaceAndSessionLifecycle() {
        val workspace = store.ensureDefaultWorkspace()
        assertEquals("default", workspace.id)

        val session = store.createSession("测试会话", workspace.id)
        assertEquals(listOf(session.id), store.listSessions().map { it.id })

        store.updateSessionTitle(session.id, "新标题")
        assertEquals("新标题", store.getSession(session.id)?.title)

        store.deleteSession(session.id)
        assertTrue(store.listSessions().isEmpty())
    }

    @Test
    fun workspaceDeletionPreservesFilesAndRefusesWorkspacesWithSessions() {
        val workspace = WorkspaceFactory.createLocalWorkspace(context, "Delete test")
        store.saveWorkspace(workspace)
        val file = java.io.File(requireNotNull(workspace.path), "keep.txt").apply { writeText("keep") }
        val session = store.createSession("Keep session", workspace.id)

        assertFalse(store.deleteWorkspace("default"))
        assertFalse(store.deleteWorkspace(workspace.id))
        assertEquals(workspace.id, store.getSession(session.id)?.workspaceId)

        store.deleteSession(session.id)
        assertTrue(store.deleteWorkspace(workspace.id))
        assertFalse(store.listWorkspaces().any { it.id == workspace.id })
        assertEquals("keep", file.readText())
    }

    @Test
    fun subagentCardMetadataSurvivesStorage() {
        val workspace = store.ensureDefaultWorkspace()
        val session = store.createSession("Delegation test", workspace.id)
        val runInfo = SubagentRunInfo("General", "Provider / model", ReasoningEffort.NONE, AgentMode.PLAN, 24)
        store.appendMessage(session.id, ChatMessage.tool("call_1", "task", "done").copy(subagentRun = runInfo))

        assertEquals(runInfo, store.listMessages(session.id).single().message.subagentRun)
    }

    @Test
    fun failedRegenerationKeepsOriginalAnswerAndSavesNewToolRecords() = runBlocking {
        val session = store.createSession("Retry", store.ensureDefaultWorkspace().id)
        store.appendMessage(session.id, ChatMessage.user("Question"))
        store.appendMessage(session.id, ChatMessage.assistant("Original answer"))
        val attempt = RegenerationAttempt { store.appendMessage(session.id, it.message) }
        val call = ToolCall(id = "call_new", function = FunctionCall(name = "read_file", arguments = "{}"))
        attempt.onMessage(CommittedMessage("retry_tool", ChatMessage.assistant("", toolCalls = listOf(call))))
        attempt.onMessage(CommittedMessage("retry_result", ChatMessage.tool(call.id, "read_file", "Tool output")))
        attempt.onMessage(CommittedMessage("retry_partial", ChatMessage.assistant("Partial retry")))
        attempt.onEvent(AgentEvent.Error("Connection closed"))
        attempt.onEvent(AgentEvent.Finished)

        assertNull(attempt.completedReply())
        assertTrue(attempt.hasToolMessages)
        val messages = store.listMessages(session.id).map { it.message }
        assertEquals(listOf("Question", "Original answer", "", "Tool output"), messages.map { it.plainText() })
        assertEquals("call_new", messages[2].toolCalls?.single()?.id)
    }

    @Test
    fun successfulRegenerationReplacesOnlyTheOriginalTail() = runBlocking {
        val session = store.createSession("Retry", store.ensureDefaultWorkspace().id)
        val user = store.appendMessage(session.id, ChatMessage.user("Question"))
        val old = store.appendMessage(session.id, ChatMessage.assistant("Original answer"))
        val attempt = RegenerationAttempt { store.appendMessage(session.id, it.message) }
        val call = ToolCall(id = "call_new", function = FunctionCall(name = "read_file", arguments = "{}"))
        attempt.onMessage(CommittedMessage("retry_tool", ChatMessage.assistant("", toolCalls = listOf(call))))
        attempt.onMessage(CommittedMessage("retry_result", ChatMessage.tool(call.id, "read_file", "Tool output")))
        attempt.onMessage(CommittedMessage("retry_answer", ChatMessage.assistant("Replacement")))
        assertEquals("Original answer", store.listMessages(session.id)[1].message.plainText())
        attempt.onEvent(AgentEvent.Finished)

        store.replaceRegeneratedReply(session.id, user.seq, old.seq, checkNotNull(attempt.completedReply()))

        val messages = store.listMessages(session.id)
        assertEquals(listOf("Question", "", "Tool output", "Replacement"), messages.map { it.message.plainText() })
        assertEquals("db_retry_answer", messages.last().id)
    }

    @Test
    fun failedReplacementTransactionRestoresPriorAnswer() {
        val session = store.createSession("Retry", store.ensureDefaultWorkspace().id)
        val user = store.appendMessage(session.id, ChatMessage.user("Question"), id = "db_duplicate")
        val old = store.appendMessage(session.id, ChatMessage.assistant("Original answer"))
        val result = runCatching {
            store.replaceRegeneratedReply(
                session.id, user.seq, old.seq, CommittedMessage("duplicate", ChatMessage.assistant("New answer")),
            )
        }
        assertTrue(result.isFailure)
        assertEquals(listOf("Question", "Original answer"), store.listMessages(session.id).map { it.message.plainText() })
    }

    @Test
    fun stoppedRegenerationDoesNotPublishPartialReply() = runBlocking {
        val attempt = RegenerationAttempt { error("Text-only retries do not persist tool records") }
        attempt.onMessage(CommittedMessage("partial", ChatMessage.assistant("Still streaming")))
        attempt.onEvent(AgentEvent.Cancelled)
        assertNull(attempt.completedReply())
    }

    @Test
    fun messagesKeepOrderAndSearchFindsContent() {
        val workspace = store.ensureDefaultWorkspace()
        val session = store.createSession("Kotlin", workspace.id)

        store.appendMessage(session.id, ChatMessage.user("如何取消协程？"))
        store.appendMessage(session.id, ChatMessage.assistant("使用 job.cancel()"))

        val messages = store.listMessages(session.id)
        assertEquals(listOf("user", "assistant"), messages.map { it.message.role })
        assertEquals(listOf(1, 2), messages.map { it.seq })
        assertEquals(1, store.lastUserSeq(session.id))

        assertEquals(1, store.searchSessions("Kotlin").size)
        val hit = store.searchSessions("job.cancel").single()
        assertTrue("搜索片段应包含关键词：${hit.snippet}", hit.snippet?.contains("job.cancel") == true)
    }

    @Test
    fun mcpHeadersAreNotStoredAsPlaintext() {
        store.saveMcpServer(
            McpServerConfig(
                id = "mcp_test",
                name = "Test",
                url = "https://example.com/mcp",
                headers = mapOf("Authorization" to "Bearer test-secret"),
            ),
        )

        val raw = store.readableDatabase.query(
            "mcp_servers",
            arrayOf("raw"),
            null,
            null,
            null,
            null,
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else "" }

        assertFalse("MCP 请求头不应以明文落库", raw.contains("Bearer test-secret"))
        val servers = store.listMcpServers()
        assertEquals(1, servers.size)
        assertEquals("Bearer test-secret", servers.single().headers["Authorization"])
    }

    @Test(expected = SecretCryptoException::class)
    fun mcpHeaderEncryptionFailureAbortsSave() {
        SecretCrypto.cipher = object : SecretCipher {
            override fun encryptOrNull(plain: String): String? = null
            override fun decryptOrNull(stored: String): String? = stored
        }
        store.saveMcpServer(
            McpServerConfig(
                id = "mcp_test",
                name = "Test",
                url = "https://example.com/mcp",
                headers = mapOf("Authorization" to "Bearer test-secret"),
            ),
        )
    }

    @Test
    fun subagentProfilesPersistAndKeepNamesUnique() {
        val saved = store.saveSubagentProfile(
            SubagentProfile(
                id = "sub_review",
                name = " 代码审查 ",
                description = " 检查回归和安全问题 ",
                systemPrompt = " 只报告可以复现的问题。 ",
                providerId = "provider_b",
                model = "review-model",
            ),
        )
        assertEquals("代码审查", saved.name)
        assertEquals("检查回归和安全问题", saved.description)
        assertEquals("只报告可以复现的问题。", saved.systemPrompt)
        assertEquals(listOf(saved), store.listSubagentProfiles())

        var duplicateRejected = false
        try {
            store.saveSubagentProfile(saved.copy(id = "sub_other", name = "代码审查"))
        } catch (_: IllegalArgumentException) {
            duplicateRejected = true
        }
        assertTrue("同名子代理应被拒绝", duplicateRejected)

        val updated = store.saveSubagentProfile(saved.copy(model = "review-model-2"))
        assertEquals("review-model-2", store.listSubagentProfiles().single().model)
        assertTrue(store.deleteSubagentProfile(updated.id))
        assertTrue(store.listSubagentProfiles().isEmpty())
    }

    @Test
    fun reservedGeneralNameCannotBeSaved() {
        var rejected = false
        try {
            store.saveSubagentProfile(
                SubagentProfile(
                    id = "sub_general",
                    name = "General",
                    description = "Custom override",
                ),
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun upgradesVersion6AndPersistsIndependentSwitches() {
        store.writableDatabase.apply {
            execSQL("DROP TABLE subagent_profiles")
            execSQL(
                """CREATE TABLE subagent_profiles (
                    id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL,
                    system_prompt TEXT NOT NULL, provider_id TEXT NOT NULL, model TEXT NOT NULL,
                    reasoning_effort TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)""",
            )
            execSQL("INSERT INTO subagent_profiles VALUES ('old','Review','Checks code','Be concise','p','m','low',1,1)")
            restoreSessionsSchemaBeforeVersion9()
            version = 6
        }
        store.close()
        store = SessionStore(context)
        val first = SubagentProfile("old", "Review", "Checks code", "Be concise", "p", "m", ReasoningEffort.LOW)
        assertEquals(first, store.listSubagentProfiles().single())
        val second = store.saveSubagentProfile(SubagentProfile("second", "Summarize", "Summarizes text"))
        store.setSubagentEnabled(first.id, false)
        store.close()
        store = SessionStore(context)
        val disabled = first.copy(enabled = false)
        assertEquals(listOf(disabled, second), store.listSubagentProfiles())
        val edited = disabled.copy(description = "Checks Kotlin")
        store.saveSubagentProfile(edited)
        assertEquals(edited, store.listSubagentProfiles().first())
        store.setSubagentEnabled(first.id, true)
        assertEquals(listOf(edited.copy(enabled = true), second), store.listSubagentProfiles())
    }

    @Test
    fun upgradesVersion5ProfilesWithAutomaticEffortAndPersistsOverrides() {
        val original = SubagentProfile("old", "Review", "Checks code", "Be concise", "provider", "model")
        store.writableDatabase.apply {
            execSQL("DROP TABLE subagent_profiles")
            execSQL(
                """CREATE TABLE subagent_profiles (
                    id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL,
                    system_prompt TEXT NOT NULL, provider_id TEXT NOT NULL, model TEXT NOT NULL,
                    created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)""",
            )
            execSQL("INSERT INTO subagent_profiles VALUES ('old','Review','Checks code','Be concise','provider','model',1,1)")
            restoreSessionsSchemaBeforeVersion9()
            version = 5
        }
        store.close()
        store = SessionStore(context)
        assertEquals(original, store.listSubagentProfiles().single())
        for (effort in ReasoningEffort.entries + listOf(null)) {
            val edited = original.copy(reasoningEffort = effort)
            store.saveSubagentProfile(edited)
            assertEquals(edited, store.listSubagentProfiles().single())
        }
    }

    @Test
    fun upgradesVersion7ProfilesAndPersistsModeChoices() {
        val original = SubagentProfile("old", "Review", "Checks code", reasoningEffort = ReasoningEffort.LOW, enabled = false)
        store.writableDatabase.apply {
            execSQL("DROP TABLE subagent_profiles")
            execSQL(
                """CREATE TABLE subagent_profiles (
                    id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL,
                    system_prompt TEXT NOT NULL, provider_id TEXT NOT NULL, model TEXT NOT NULL,
                    reasoning_effort TEXT, enabled INTEGER NOT NULL,
                    created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)""",
            )
            execSQL("INSERT INTO subagent_profiles VALUES ('old','Review','Checks code','','','','low',0,1,1)")
            restoreSessionsSchemaBeforeVersion9()
            version = 7
        }
        store.close()
        store = SessionStore(context)
        assertEquals(original, store.listSubagentProfiles().single())
        for (mode in AgentMode.entries + listOf(null)) {
            val edited = original.copy(mode = mode)
            store.saveSubagentProfile(edited)
            store.close()
            store = SessionStore(context)
            assertEquals(edited, store.listSubagentProfiles().single())
        }
    }

    @Test
    fun upgradesVersion4WithoutChangingExistingData() {
        val workspace = store.ensureDefaultWorkspace()
        val session = store.createSession("Existing", workspace.id)
        store.appendMessage(session.id, ChatMessage.user("migration-marker"))
        val server = McpServerConfig(
            id = "old", name = "Old", url = "https://example.com/mcp",
            headers = mapOf("Authorization" to "test-value"),
        )
        store.saveMcpServer(server)
        store.writableDatabase.apply {
            execSQL("DROP TABLE subagent_profiles")
            restoreSessionsSchemaBeforeVersion9()
            version = 4
        }
        store.close()
        store = SessionStore(context)
        assertTrue(store.listSubagentProfiles().isEmpty())
        assertEquals(9, store.readableDatabase.version)
        assertEquals(workspace.id, store.ensureDefaultWorkspace().id)
        assertEquals(session.id, store.listSessions().single().id)
        assertEquals(1, store.listMessages(session.id).size)
        assertEquals(1, store.searchSessions("migration-marker").size)
        assertEquals(server.headers, store.listMcpServers().single().headers)
    }

    @Test
    fun upgradesVersion8AndPersistsUnreadCompletionsWithoutReorderingSessions() {
        val first = store.createSession("First", "default")
        val second = store.createSession("Second", "default")
        store.writableDatabase.apply {
            restoreSessionsSchemaBeforeVersion9()
            version = 8
        }
        store.close()
        store = SessionStore(context)

        assertTrue(store.listUnreadCompletedSessionIds().isEmpty())
        val sessions = store.listSessions()
        store.setUnreadCompletion(first.id, true)
        store.setUnreadCompletion(second.id, true)
        store.close()
        store = SessionStore(context)

        assertEquals(setOf(first.id, second.id), store.listUnreadCompletedSessionIds())
        store.setUnreadCompletion(first.id, false)
        assertEquals(sessions, store.listSessions())
        assertEquals(setOf(second.id), store.listUnreadCompletedSessionIds())
        store.deleteSession(second.id)
        assertTrue(store.listUnreadCompletedSessionIds().isEmpty())
    }

    @Test
    fun upgradesVersion3AndBackfillsSearchText() {
        store.close()
        context.deleteDatabase("droidagent.db")

        val legacy = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
            context.getDatabasePath("droidagent.db"),
            null,
        )
        legacy.execSQL(
            "CREATE TABLE sessions (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, " +
                "workspace_id TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
        )
        legacy.execSQL(
            "CREATE TABLE messages (id TEXT PRIMARY KEY NOT NULL, session_id TEXT NOT NULL, " +
                "seq INTEGER NOT NULL, role TEXT NOT NULL, raw TEXT NOT NULL, created_at INTEGER NOT NULL, " +
                "usage TEXT, elapsed_ms INTEGER NOT NULL DEFAULT 0, first_token_ms INTEGER NOT NULL DEFAULT 0)",
        )
        legacy.execSQL(
            "INSERT INTO sessions (id, title, workspace_id, created_at, updated_at) VALUES (?,?,?,?,?)",
            arrayOf("s1", "旧会话", "default", 1L, 1L),
        )
        val raw = com.muzhou.droidagent.agent.util.AgentJson.json.encodeToString(
            ChatMessage.serializer(),
            ChatMessage.user("旧消息关键词"),
        )
        legacy.execSQL(
            "INSERT INTO messages (id, session_id, seq, role, raw, created_at) VALUES (?,?,?,?,?,?)",
            arrayOf("m1", "s1", 1, "user", raw, 1L),
        )
        legacy.version = 3
        legacy.close()

        store = SessionStore(context)

        val hit = store.searchSessions("关键词").single()
        assertTrue("升级后应能搜索旧消息：${hit.snippet}", hit.snippet?.contains("关键词") == true)
        assertEquals(1, store.listMessages("s1").size)
        assertTrue("升级后应创建子代理配置表", store.listSubagentProfiles().isEmpty())
    }
}
