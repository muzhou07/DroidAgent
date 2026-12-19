package com.muzhou.droidagent.data

import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.CommittedMessage

import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.Usage
import com.muzhou.droidagent.agent.mcp.McpServerConfig
import com.muzhou.droidagent.agent.util.AgentJson
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.UUID

data class Session(
    val id: String,
    val title: String,
    val workspaceId: String,
    val createdAt: Long,
    val updatedAt: Long,
)

data class SessionSearchHit(
    val sessionId: String,
    val title: String,
    val snippet: String? = null,
)

data class StoredMessage(
    val id: String,
    val sessionId: String,
    val seq: Int,
    val message: ChatMessage,
    val createdAt: Long,
    val usage: Usage? = null,
    val elapsedMs: Long = 0L,
    val firstTokenMs: Long = 0L,
)

class SessionStore(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    private val lock = Any()
    private val appContext = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE sessions (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                workspace_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                unread_completion INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY NOT NULL,
                session_id TEXT NOT NULL,
                seq INTEGER NOT NULL,
                role TEXT NOT NULL,
                raw TEXT NOT NULL,
                search_text TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                usage TEXT,
                elapsed_ms INTEGER NOT NULL DEFAULT 0,
                first_token_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_messages_session ON messages(session_id, seq)")
        db.execSQL("CREATE INDEX idx_sessions_updated ON sessions(updated_at DESC)")
        db.execSQL(
            """
            CREATE TABLE workspaces (
                id TEXT PRIMARY KEY NOT NULL,
                raw TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE mcp_servers (
                id TEXT PRIMARY KEY NOT NULL,
                raw TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        createSubagentProfilesTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE messages ADD COLUMN usage TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN elapsed_ms INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE messages ADD COLUMN first_token_ms INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_updated ON sessions(updated_at DESC)")
        }
        if (oldVersion < 4) {
            // 旧版本用 json_extract 搜索，但 Android 自带 SQLite 并不保证启用 JSON1。
            // 改为落库时写入纯文本 search_text，避免低版本设备查询直接抛异常。
            db.execSQL("ALTER TABLE messages ADD COLUMN search_text TEXT NOT NULL DEFAULT ''")
            backfillSearchText(db)
        }
        if (oldVersion < 5) {
            createSubagentProfilesTable(db)
        } else {
            if (oldVersion < 6) {
                db.execSQL("ALTER TABLE subagent_profiles ADD COLUMN reasoning_effort TEXT")
            }
            if (oldVersion < 7) {
                db.execSQL("ALTER TABLE subagent_profiles ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
            }
            if (oldVersion < 8) {
                db.execSQL("ALTER TABLE subagent_profiles ADD COLUMN agent_mode TEXT")
            }
        }
        if (oldVersion < 9) {
            db.execSQL("ALTER TABLE sessions ADD COLUMN unread_completion INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun createSubagentProfilesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS subagent_profiles (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                description TEXT NOT NULL,
                system_prompt TEXT NOT NULL DEFAULT '',
                provider_id TEXT NOT NULL DEFAULT '',
                model TEXT NOT NULL DEFAULT '',
                reasoning_effort TEXT,
                enabled INTEGER NOT NULL DEFAULT 1,
                agent_mode TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_subagents_created ON subagent_profiles(created_at ASC)")
    }

    private fun backfillSearchText(db: SQLiteDatabase) {
        val updates = ArrayList<Pair<String, String>>()
        db.rawQuery("SELECT id, raw FROM messages", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val message = runCatching {
                    AgentJson.json.decodeFromString(ChatMessage.serializer(), cursor.getString(1))
                }.getOrNull() ?: continue
                updates.add(id to searchText(message))
            }
        }
        updates.forEach { (id, text) ->
            db.execSQL("UPDATE messages SET search_text = ? WHERE id = ?", arrayOf(text, id))
        }
    }

    private fun searchText(message: ChatMessage): String =
        listOf(message.plainText(), message.reasoningContent.orEmpty())
            .filter { it.isNotBlank() }
            .joinToString("\n")

    fun ensureDefaultWorkspace(): Workspace = synchronized(lock) {
        val existing = findWorkspaceLocked("default")
        if (existing != null) return existing
        val fallback = WorkspaceFactory.defaultWorkspace(appContext)
        writableDatabase.insertWithOnConflict(
            "workspaces",
            null,
            ContentValues().apply {
                put("id", fallback.id)
                put("raw", AgentJson.json.encodeToString(Workspace.serializer(), fallback))
                put("created_at", fallback.createdAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        fallback
    }

    fun listSessions(): List<Session> = synchronized(lock) {
        val result = ArrayList<Session>()
        readableDatabase.query(
            "sessions",
            arrayOf("id", "title", "workspace_id", "created_at", "updated_at"),
            null,
            null,
            null,
            null,
            "updated_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    Session(
                        id = cursor.getString(0),
                        title = cursor.getString(1),
                        workspaceId = cursor.getString(2),
                        createdAt = cursor.getLong(3),
                        updatedAt = cursor.getLong(4),
                    ),
                )
            }
        }
        result
    }

    fun listUnreadCompletedSessionIds(): Set<String> = synchronized(lock) {
        readableDatabase.rawQuery("SELECT id FROM sessions WHERE unread_completion = 1", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
    }

    fun setUnreadCompletion(sessionId: String, unread: Boolean) = synchronized(lock) {
        writableDatabase.execSQL(
            "UPDATE sessions SET unread_completion = ? WHERE id = ?",
            arrayOf(if (unread) 1 else 0, sessionId),
        )
    }

    fun deleteEmptyDrafts(defaultTitles: Collection<String>) = synchronized(lock) {
        if (defaultTitles.isEmpty()) return@synchronized
        writableDatabase.execSQL(
            "DELETE FROM sessions WHERE title IN (" +
                defaultTitles.joinToString(",") { "?" } +
                ") AND NOT EXISTS (" +
                "SELECT 1 FROM messages WHERE messages.session_id = sessions.id)",
            defaultTitles.toTypedArray(),
        )
        Unit
    }

    fun searchSessions(query: String): List<SessionSearchHit> = synchronized(lock) {
        if (query.isBlank()) return emptyList()
        val hits = ArrayList<SessionSearchHit>()
        readableDatabase.rawQuery(
            "SELECT s.id, s.title, m.raw FROM sessions s " +
                "LEFT JOIN messages m ON m.id = (" +
                "SELECT m2.id FROM messages m2 WHERE m2.session_id = s.id AND " +
                "instr(lower(m2.search_text), lower(?)) > 0 " +
                "ORDER BY m2.seq DESC LIMIT 1) " +
                "WHERE instr(lower(s.title), lower(?)) > 0 OR m.raw IS NOT NULL " +
                "ORDER BY s.updated_at DESC",
            arrayOf(query, query),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val raw = if (cursor.isNull(2)) null else cursor.getString(2)
                hits.add(
                    SessionSearchHit(
                        sessionId = cursor.getString(0),
                        title = cursor.getString(1),
                        snippet = raw?.let { snippetFromRaw(it, query) },
                    ),
                )
            }
        }
        hits
    }

    private fun snippetFromRaw(raw: String, query: String): String? {
        val message = runCatching {
            AgentJson.json.decodeFromString(ChatMessage.serializer(), raw)
        }.getOrNull() ?: return null
        val content = message.plainText()
        val reasoning = message.reasoningContent.orEmpty()
        val source = when {
            content.contains(query, ignoreCase = true) -> content
            reasoning.contains(query, ignoreCase = true) -> reasoning
            content.isNotBlank() -> content
            else -> reasoning
        }
        if (source.isBlank()) return null
        val flat = source.replace(Regex("\\s+"), " ").trim()
        val index = flat.indexOf(query, ignoreCase = true)
        val start = if (index <= 60) 0 else index - 60
        val end = if (index < 0) minOf(flat.length, 160)
        else minOf(flat.length, index + query.length + 100)
        var snippet = flat.substring(start, end)
        if (start > 0) snippet = "…$snippet"
        if (end < flat.length) snippet = "$snippet…"
        return snippet
    }

    fun getSession(id: String): Session? = synchronized(lock) {
        readableDatabase.query(
            "sessions",
            arrayOf("id", "title", "workspace_id", "created_at", "updated_at"),
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            Session(
                id = cursor.getString(0),
                title = cursor.getString(1),
                workspaceId = cursor.getString(2),
                createdAt = cursor.getLong(3),
                updatedAt = cursor.getLong(4),
            )
        }
    }

    fun createSession(title: String, workspaceId: String): Session = synchronized(lock) {
        val now = System.currentTimeMillis()
        val session = Session(
            id = "ses_" + UUID.randomUUID().toString().take(10),
            title = title,
            workspaceId = workspaceId,
            createdAt = now,
            updatedAt = now,
        )
        writableDatabase.insertOrThrow(
            "sessions",
            null,
            ContentValues().apply {
                put("id", session.id)
                put("title", session.title)
                put("workspace_id", session.workspaceId)
                put("created_at", session.createdAt)
                put("updated_at", session.updatedAt)
            },
        )
        session
    }

    fun updateSessionTitle(sessionId: String, title: String) = synchronized(lock) {
        writableDatabase.update(
            "sessions",
            ContentValues().apply {
                put("title", title)
                put("updated_at", System.currentTimeMillis())
            },
            "id = ?",
            arrayOf(sessionId),
        )
        Unit
    }

    fun updateSessionWorkspace(sessionId: String, workspaceId: String) = synchronized(lock) {
        writableDatabase.update(
            "sessions",
            ContentValues().apply {
                put("workspace_id", workspaceId)
                put("updated_at", System.currentTimeMillis())
            },
            "id = ?",
            arrayOf(sessionId),
        )
        Unit
    }

    fun touchSession(sessionId: String) = synchronized(lock) {
        writableDatabase.update(
            "sessions",
            ContentValues().apply { put("updated_at", System.currentTimeMillis()) },
            "id = ?",
            arrayOf(sessionId),
        )
        Unit
    }

    fun deleteSession(sessionId: String) = synchronized(lock) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("messages", "session_id = ?", arrayOf(sessionId))
            db.delete("sessions", "id = ?", arrayOf(sessionId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listMessages(sessionId: String): List<StoredMessage> = synchronized(lock) {
        val result = ArrayList<StoredMessage>()
        readableDatabase.query(
            "messages",
            arrayOf("id", "seq", "raw", "created_at", "usage", "elapsed_ms", "first_token_ms"),
            "session_id = ?",
            arrayOf(sessionId),
            null,
            null,
            "seq ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val raw = cursor.getString(2)
                val message = runCatching {
                    AgentJson.json.decodeFromString(ChatMessage.serializer(), raw)
                }.getOrNull() ?: continue
                val usage = cursor.getString(4)?.let { usageRaw ->
                    runCatching {
                        AgentJson.json.decodeFromString(Usage.serializer(), usageRaw)
                    }.getOrNull()
                }
                result.add(
                    StoredMessage(
                        id = cursor.getString(0),
                        sessionId = sessionId,
                        seq = cursor.getInt(1),
                        message = message,
                        createdAt = cursor.getLong(3),
                        usage = usage,
                        elapsedMs = cursor.getLong(5),
                        firstTokenMs = cursor.getLong(6),
                    ),
                )
            }
        }
        result
    }

    fun appendMessage(
        sessionId: String,
        message: ChatMessage,
        id: String = "msg_" + UUID.randomUUID().toString().take(10),
        createdAt: Long = System.currentTimeMillis(),
        usage: Usage? = null,
        elapsedMs: Long = 0L,
        firstTokenMs: Long = 0L,
    ): StoredMessage = synchronized(lock) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stored = insertMessage(db, sessionId, message, id, createdAt, usage, elapsedMs, firstTokenMs)
            db.setTransactionSuccessful()
            stored
        } finally {
            db.endTransaction()
        }
    }

    /** Replacing the old answer and writing the new one succeed or roll back together. */
    internal fun replaceRegeneratedReply(
        sessionId: String,
        userSeq: Int,
        originalTailSeq: Int,
        reply: CommittedMessage,
    ) = synchronized(lock) {
        require(reply.message.role == "assistant" && reply.message.toolCalls.isNullOrEmpty())
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(
                "messages",
                "session_id = ? AND seq > ? AND seq <= ?",
                arrayOf(sessionId, userSeq.toString(), originalTailSeq.toString()),
            )
            insertMessage(
                db, sessionId, reply.message, "db_${reply.id}", System.currentTimeMillis(),
                reply.usage, reply.elapsedMs, reply.firstTokenMs,
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertMessage(
        db: SQLiteDatabase,
        sessionId: String,
        message: ChatMessage,
        id: String,
        createdAt: Long,
        usage: Usage?,
        elapsedMs: Long,
        firstTokenMs: Long,
    ): StoredMessage {
        val seq = db.rawQuery(
            "SELECT COALESCE(MAX(seq), 0) + 1 FROM messages WHERE session_id = ?",
            arrayOf(sessionId),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 1
        }
        db.insertOrThrow(
            "messages",
            null,
            ContentValues().apply {
                put("id", id)
                put("session_id", sessionId)
                put("seq", seq)
                put("role", message.role)
                put("raw", AgentJson.json.encodeToString(ChatMessage.serializer(), message))
                put("search_text", searchText(message))
                put("created_at", createdAt)
                put(
                    "usage",
                    usage?.let { AgentJson.json.encodeToString(Usage.serializer(), it) },
                )
                put("elapsed_ms", elapsedMs)
                put("first_token_ms", firstTokenMs)
            },
        )
        db.update(
            "sessions",
            ContentValues().apply { put("updated_at", System.currentTimeMillis()) },
            "id = ?",
            arrayOf(sessionId),
        )
        return StoredMessage(id, sessionId, seq, message, createdAt, usage, elapsedMs, firstTokenMs)
    }

    fun appendNote(
        sessionId: String,
        text: String,
        error: Boolean = true,
    ): StoredMessage = appendMessage(
        sessionId = sessionId,
        message = ChatMessage.note(text.take(8_000), error),
    )

    fun renameDraftSessions(oldTitles: Collection<String>, newTitle: String) = synchronized(lock) {
        if (oldTitles.isEmpty()) return
        val placeholders = oldTitles.joinToString(",") { "?" }
        val args = ArrayList<Any>(oldTitles.size + 1)
        args.add(newTitle)
        args.addAll(oldTitles)
        writableDatabase.execSQL(
            "UPDATE sessions SET title = ? WHERE title IN ($placeholders) " +
                "AND NOT EXISTS (SELECT 1 FROM messages WHERE messages.session_id = sessions.id)",
            args.toTypedArray(),
        )
    }

    fun renameDefaultWorkspace(name: String) {
        synchronized(lock) {
            val raw = readableDatabase.query(
                "workspaces",
                arrayOf("raw"),
                "id = ?",
                arrayOf("default"),
                null,
                null,
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: return@synchronized
            val workspace = runCatching {
                AgentJson.json.decodeFromString(Workspace.serializer(), raw)
            }.getOrNull() ?: return@synchronized
            if (workspace.name == name) return@synchronized
            writableDatabase.update(
                "workspaces",
                ContentValues().apply {
                    put("raw", AgentJson.json.encodeToString(Workspace.serializer(), workspace.copy(name = name)))
                },
                "id = ?",
                arrayOf("default"),
            )
        }
    }

    fun lastUserSeq(sessionId: String): Int? = synchronized(lock) {
        readableDatabase.rawQuery(
            "SELECT MAX(seq) FROM messages WHERE session_id = ? AND role = 'user'",
            arrayOf(sessionId),
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getInt(0) else null
        }
    }

    fun deleteMessagesFromSeq(sessionId: String, seq: Int) = synchronized(lock) {
        writableDatabase.delete("messages", "session_id = ? AND seq >= ?", arrayOf(sessionId, seq.toString()))
        Unit
    }

    fun messageCount(sessionId: String): Int = synchronized(lock) {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM messages WHERE session_id = ?",
            arrayOf(sessionId),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }

    fun listWorkspaces(): List<Workspace> = synchronized(lock) {
        val result = ArrayList<Workspace>()
        readableDatabase.query("workspaces", arrayOf("raw"), null, null, null, null, "created_at ASC").use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    AgentJson.json.decodeFromString(Workspace.serializer(), cursor.getString(0))
                }.getOrNull()?.let { result.add(withLocalPath(it)) }
            }
        }
        result
    }

    fun findWorkspace(id: String): Workspace? = synchronized(lock) { findWorkspaceLocked(id) }

    private fun findWorkspaceLocked(id: String): Workspace? {
        readableDatabase.query(
            "workspaces",
            arrayOf("raw"),
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return runCatching {
                AgentJson.json.decodeFromString(Workspace.serializer(), cursor.getString(0))
            }.getOrNull()?.let(::withLocalPath)
        }
    }

    private fun withLocalPath(workspace: Workspace): Workspace {
        if (workspace.kind != com.muzhou.droidagent.agent.workspace.WorkspaceKind.LOCAL) return workspace
        val dir = File(File(appContext.filesDir, "workspaces"), workspace.id)
        return if (workspace.path == dir.absolutePath) workspace else workspace.copy(path = dir.absolutePath)
    }

    fun saveWorkspace(workspace: Workspace) = synchronized(lock) {
        writableDatabase.insertWithOnConflict(
            "workspaces",
            null,
            ContentValues().apply {
                put("id", workspace.id)
                put("raw", AgentJson.json.encodeToString(Workspace.serializer(), workspace))
                put("created_at", workspace.createdAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        Unit
    }

    /** 仅移除工作区登记，避免改动会话归属或删除磁盘文件。 */
    fun deleteWorkspace(id: String): Boolean = synchronized(lock) {
        if (id == "default") return@synchronized false
        writableDatabase.delete(
            "workspaces",
            "id = ? AND NOT EXISTS (SELECT 1 FROM sessions WHERE workspace_id = ?)",
            arrayOf(id, id),
        ) > 0
    }

    fun listMcpServers(): List<McpServerConfig> = synchronized(lock) {
        val result = ArrayList<McpServerConfig>()
        readableDatabase.query("mcp_servers", arrayOf("raw"), null, null, null, null, "updated_at ASC").use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    AgentJson.json.decodeFromString(McpServerConfig.serializer(), cursor.getString(0))
                }.getOrNull()?.let { config ->
                    result.add(config.copy(headers = decryptHeaders(config.headers)))
                }
            }
        }
        result
    }

    fun saveMcpServer(server: McpServerConfig) = synchronized(lock) {
        val stored = server.copy(headers = encryptHeaders(server.headers))
        writableDatabase.insertWithOnConflict(
            "mcp_servers",
            null,
            ContentValues().apply {
                put("id", stored.id)
                put("raw", AgentJson.json.encodeToString(McpServerConfig.serializer(), stored))
                put("updated_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        Unit
    }

    fun deleteMcpServer(id: String) = synchronized(lock) {
        writableDatabase.delete("mcp_servers", "id = ?", arrayOf(id))
        Unit
    }

    /** MCP 请求头常含 Bearer Token，落库前用 Keystore 加密；加密失败时丢弃而不是回退明文。 */
    private fun encryptHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (_, value) ->
            if (value.isEmpty()) {
                value
            } else {
                SecretCrypto.encryptOrNull(value)
                    ?: throw SecretCryptoException("Keystore is unavailable; MCP headers were not saved")
            }
        }

    private fun decryptHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (_, value) ->
            if (value.isEmpty()) value else SecretCrypto.decrypt(value)
        }

    /** 仅重写仍为明文的 MCP 请求头，避免每次启动重复加密。 */
    fun migrateMcpSecrets() = synchronized(lock) {
        val db = writableDatabase
        val pending = ArrayList<Pair<String, String>>()
        db.query("mcp_servers", arrayOf("id", "raw"), null, null, null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val config = runCatching {
                    AgentJson.json.decodeFromString(McpServerConfig.serializer(), cursor.getString(1))
                }.getOrNull() ?: continue
                val hasPlaintext = config.headers.values.any {
                    it.isNotEmpty() && !it.startsWith(SecretCrypto.VERSION)
                }
                if (!hasPlaintext) continue
                pending.add(
                    cursor.getString(0) to
                        AgentJson.json.encodeToString(
                            McpServerConfig.serializer(),
                            config.copy(headers = encryptHeaders(config.headers)),
                        ),
                )
            }
        }
        if (pending.isEmpty()) return@synchronized
        db.beginTransaction()
        try {
            pending.forEach { (id, raw) ->
                db.update(
                    "mcp_servers",
                    ContentValues().apply { put("raw", raw) },
                    "id = ?",
                    arrayOf(id),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listSubagentProfiles(): List<SubagentProfile> = synchronized(lock) {
        val result = ArrayList<SubagentProfile>()
        readableDatabase.query(
            "subagent_profiles",
            arrayOf("id", "name", "description", "system_prompt", "provider_id", "model", "reasoning_effort", "enabled", "agent_mode"),
            null,
            null,
            null,
            null,
            "created_at ASC, name COLLATE NOCASE ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    SubagentProfile(
                        id = cursor.getString(0),
                        name = cursor.getString(1),
                        description = cursor.getString(2),
                        systemPrompt = cursor.getString(3),
                        providerId = cursor.getString(4),
                        model = cursor.getString(5),
                        enabled = cursor.getInt(7) != 0,
                        reasoningEffort = cursor.getString(6)?.let { value ->
                            ReasoningEffort.entries.firstOrNull { it.apiValue == value }
                        },
                        mode = cursor.getString(8)?.let { value -> AgentMode.entries.firstOrNull { it.apiValue == value } },
                    ),
                )
            }
        }
        result
    }

    fun saveSubagentProfile(profile: SubagentProfile): SubagentProfile = synchronized(lock) {
        val normalized = normalizeSubagentProfile(profile)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = db.query(
                "subagent_profiles",
                arrayOf("id", "name"),
                null,
                null,
                null,
                null,
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1))
                }
            }
            if (existing.any { (id, name) ->
                    id != normalized.id && name.equals(normalized.name, ignoreCase = true)
                }
            ) {
                throw IllegalArgumentException("Subagent name already exists")
            }
            val isNew = existing.none { it.first == normalized.id }
            if (isNew && existing.size >= SubagentLimits.MAX_PROFILES) {
                throw IllegalArgumentException("Too many subagents")
            }
            val now = System.currentTimeMillis()
            val createdAt = if (isNew) {
                now
            } else {
                db.rawQuery(
                    "SELECT created_at FROM subagent_profiles WHERE id = ?",
                    arrayOf(normalized.id),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else now }
            }
            db.insertWithOnConflict(
                "subagent_profiles",
                null,
                ContentValues().apply {
                    put("id", normalized.id)
                    put("name", normalized.name)
                    put("description", normalized.description)
                    put("system_prompt", normalized.systemPrompt)
                    put("provider_id", normalized.providerId)
                    put("model", normalized.model)
                    put("reasoning_effort", normalized.reasoningEffort?.apiValue)
                    put("enabled", if (normalized.enabled) 1 else 0)
                    put("agent_mode", normalized.mode?.apiValue)
                    put("created_at", createdAt)
                    put("updated_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            db.setTransactionSuccessful()
            normalized
        } finally {
            db.endTransaction()
        }
    }

    fun setSubagentEnabled(id: String, enabled: Boolean) = synchronized(lock) {
        val values = ContentValues().apply {
            put("enabled", if (enabled) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        check(writableDatabase.update("subagent_profiles", values, "id = ?", arrayOf(id)) == 1)
    }

    fun deleteSubagentProfile(id: String): Boolean = synchronized(lock) {
        writableDatabase.delete("subagent_profiles", "id = ?", arrayOf(id)) > 0
    }

    private fun normalizeSubagentProfile(profile: SubagentProfile): SubagentProfile {
        val name = profile.name.trim()
        val description = profile.description.trim()
        val prompt = profile.systemPrompt.trim()
        val providerId = profile.providerId.trim()
        val model = profile.model.trim()
        require(profile.id.isNotBlank()) { "Subagent id is required" }
        require(name.isNotEmpty()) { "Subagent name is required" }
        require(name.length <= SubagentLimits.MAX_NAME_LENGTH) { "Subagent name is too long" }
        require(!name.equals(com.muzhou.droidagent.agent.BuiltInSubagents.general.name, ignoreCase = true)) {
            "Subagent name is reserved"
        }
        require(description.isNotEmpty()) { "Subagent description is required" }
        require(description.length <= SubagentLimits.MAX_DESCRIPTION_LENGTH) { "Subagent description is too long" }
        require(prompt.length <= SubagentLimits.MAX_PROMPT_LENGTH) { "Subagent prompt is too long" }
        return profile.copy(
            name = name,
            description = description,
            systemPrompt = prompt,
            providerId = providerId,
            model = model,
        )
    }

    companion object {
        private const val DB_NAME = "droidagent.db"
        private const val DB_VERSION = 9
    }
}
