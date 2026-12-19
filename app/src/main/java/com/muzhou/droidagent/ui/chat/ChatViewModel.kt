package com.muzhou.droidagent.ui.chat

import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.AgentEvent
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.CommittedMessage
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.history.HistorySanitizer
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.agent.tool.ApprovalHandler
import com.muzhou.droidagent.agent.tool.ApprovalRequest
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import com.muzhou.droidagent.data.AppContainer
import com.muzhou.droidagent.data.AppSettings
import com.muzhou.droidagent.data.AgentRunner
import com.muzhou.droidagent.data.Session
import com.muzhou.droidagent.data.defaultSessionTitles
import com.muzhou.droidagent.data.isDefaultSessionTitle
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.UUID

class ChatViewModel(
    private val container: AppContainer,
    private val runner: AgentRunner = container.runner,
) : ViewModel() {
    private val db = container.db
    private val stringsContext: android.content.Context get() = container.localizedContext
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var visibleConversation: ChatConversation? = null
    private val titleJobs = mutableMapOf<String, Job>()
    private class QuickChoice<T>(val value: T)
    private var pendingAgentMode: QuickChoice<AgentMode>? = null
    private var pendingReasoningEffort: QuickChoice<ReasoningEffort>? = null
    private var searchJob: Job? = null
    private val sessionOperations = ChatSessionOperations()
    // Serialize opening a chat with recording an offscreen completion.
    private val unreadCompletionMutex = Mutex()

    private fun updateConversation(conversation: ChatConversation, change: (ChatConversationUi) -> ChatConversationUi) {
        conversation.ui = change(conversation.ui)
        if (visibleConversation === conversation) _state.update { it.withConversation(conversation.ui) }
    }

    init {
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update {
                    it.copy(
                        settings = settings.copy(
                            agentMode = pendingAgentMode?.value ?: settings.agentMode,
                            reasoningEffort = pendingReasoningEffort?.value ?: settings.reasoningEffort,
                        ),
                    )
                }
            }
        }
        viewModelScope.launch {
            container.settings.secretsUnavailable.collect { failed ->
                _state.update {
                    it.copy(
                        secretWarning = if (failed) {
                            stringsContext.getString(R.string.settings_secrets_unavailable)
                        } else {
                            null
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            container.mcp.states.collect { states ->
                _state.update { it.copy(mcpStates = states) }
            }
        }
        viewModelScope.launch {
            container.jobs.events.collect { event ->
                val conversation = sessionOperations.runFor(event.ownerId)?.conversation
                    ?: visibleConversation?.takeIf { it.sessionId == event.ownerId }
                if (conversation != null) {
                    val status = when {
                        event.killed -> stringsContext.getString(R.string.vm_job_killed)
                        event.exitCode == 0 -> stringsContext.getString(R.string.vm_job_exit0)
                        event.exitCode != null -> stringsContext.getString(R.string.vm_job_exit, event.exitCode)
                        else -> stringsContext.getString(R.string.vm_job_finished)
                    }
                    addNote(
                        conversation,
                        stringsContext.getString(
                            R.string.vm_job_note,
                            event.id,
                            status,
                            event.command.lineSequence().firstOrNull().orEmpty().take(60),
                        ),
                    )
                }
            }
        }
        viewModelScope.launch { initialize() }
    }

    private suspend fun initialize() = sessionOperations.change {
        val draftTitle = stringsContext.getString(R.string.vm_new_chat)
        withContext(Dispatchers.IO) {
            db.renameDraftSessions(
                oldTitles = defaultSessionTitles(draftTitle),
                newTitle = draftTitle,
            )
            db.renameDefaultWorkspace(stringsContext.getString(R.string.chat_default_workspace))
        }
        var workspaces = withContext(Dispatchers.IO) { db.listWorkspaces() }
        if (workspaces.none { it.id == "default" }) {
            withContext(Dispatchers.IO) { db.ensureDefaultWorkspace() }
            workspaces = withContext(Dispatchers.IO) { db.listWorkspaces() }
        }
        val lastWorkspaceId = withContext(Dispatchers.IO) { container.settings.lastWorkspaceId() }
        val activeWorkspace = workspaces.firstOrNull { it.id == lastWorkspaceId }
            ?: workspaces.firstOrNull { it.id == "default" }
            ?: workspaces.first()
        withContext(Dispatchers.IO) {
            db.deleteEmptyDrafts(defaultSessionTitles(draftTitle))
        }
        val draft = withContext(Dispatchers.IO) {
            db.createSession(draftTitle, activeWorkspace.id)
        }
        val (refreshedSessions, unreadCompletedSessionIds) = withContext(Dispatchers.IO) {
            db.listSessions() to db.listUnreadCompletedSessionIds()
        }
        _state.update {
            it.copy(
                sessions = refreshedSessions,
                workspaces = workspaces,
                unreadCompletedSessionIds = unreadCompletedSessionIds,
                ready = true,
            )
        }
        loadSessionInternal(draft)
    }

    private suspend fun loadSessionInternal(input: Session, openedByUser: Boolean = false) {
        val session = withContext(Dispatchers.IO) { db.getSession(input.id) } ?: input
        val workspaces = withContext(Dispatchers.IO) { db.listWorkspaces() }
        val fallback = workspaces.firstOrNull { it.id == "default" } ?: workspaces.first()
        val workspace = workspaces.firstOrNull { it.id == session.workspaceId } ?: fallback
        if (workspace.id != session.workspaceId) {
            withContext(Dispatchers.IO) { db.updateSessionWorkspace(session.id, workspace.id) }
        }
        viewModelScope.launch {
            container.settings.saveLastWorkspaceId(workspace.id)
        }
        val live = sessionOperations.runFor(session.id)?.conversation
        val conversation = live ?: run {
            val stored = withContext(Dispatchers.IO) { db.listMessages(session.id) }
            withContext(Dispatchers.Default) {
                ChatConversation(
                    session.id,
                    HistorySanitizer.sanitize(stored.map { it.message }).toMutableList(),
                    ChatConversationUi(buildItems(stored)),
                )
            }
        }
        unreadCompletionMutex.withLock {
            if (openedByUser) clearUnreadCompletion(session.id)
            visibleConversation = conversation
            _state.update {
                it.copy(
                    session = session.copy(workspaceId = workspace.id),
                    workspace = workspace,
                    workspaces = workspaces,
                    error = null,
                ).withConversation(conversation.ui)
            }
        }
        if (live != null) return
        val initialHistory = conversation.history.toList()
        viewModelScope.launch {
            val contextStats = withContext(Dispatchers.IO) {
                runCatching {
                    val settings = container.settings.settings.value
                    runner.estimateContext(
                        sessionId = session.id,
                        workspace = workspace,
                        settings = settings,
                        subagentProfiles = if (settings.customSubagentsEnabled) db.listSubagentProfiles() else emptyList(),
                        history = initialHistory,
                    )
                }.getOrNull()
            }
            if (!conversation.ui.isRunning && conversation.ui.contextStats == null &&
                conversation.history == initialHistory
            ) {
                updateConversation(conversation) { it.copy(contextStats = contextStats) }
            }
        }
    }

    fun newSession(workspaceId: String? = null) {
        viewModelScope.launch {
            sessionOperations.change {
                val targetWorkspaceId = workspaceId
                    ?: _state.value.workspace?.id
                    ?: "default"
                val current = _state.value.session
                if (current != null && sessionOperations.runFor(current.id) == null &&
                    current.title == stringsContext.getString(R.string.vm_new_chat)
                ) {
                    val empty = withContext(Dispatchers.IO) { db.messageCount(current.id) } == 0
                    if (empty) {
                        if (current.workspaceId == targetWorkspaceId) return@change
                        deleteStoredSession(current.id)
                    }
                }
                val session = withContext(Dispatchers.IO) {
                    db.createSession(stringsContext.getString(R.string.vm_new_chat), targetWorkspaceId)
                }
                refreshSessions()
                loadSessionInternal(session)
            }
        }
    }

    fun selectSession(sessionId: String) {
        viewModelScope.launch {
            sessionOperations.change {
                val current = _state.value.session
                if (current?.id == sessionId) {
                    unreadCompletionMutex.withLock { clearUnreadCompletion(sessionId) }
                    return@change
                }
                val session = withContext(Dispatchers.IO) { db.getSession(sessionId) } ?: return@change
                if (current != null && sessionOperations.runFor(current.id) == null &&
                    current.title == stringsContext.getString(R.string.vm_new_chat)
                ) {
                    val empty = withContext(Dispatchers.IO) { db.messageCount(current.id) } == 0
                    if (empty) {
                        deleteStoredSession(current.id)
                    }
                }
                loadSessionInternal(session, openedByUser = true)
                refreshSessions()
            }
        }
    }

    private suspend fun clearUnreadCompletion(sessionId: String) {
        if (sessionId in _state.value.unreadCompletedSessionIds && persistUnreadCompletion(sessionId, false)) {
            _state.update { it.copy(unreadCompletedSessionIds = it.unreadCompletedSessionIds - sessionId) }
        }
    }

    private suspend fun persistUnreadCompletion(sessionId: String, unread: Boolean): Boolean = try {
        withContext(Dispatchers.IO) { db.setUnreadCompletion(sessionId, unread) }
        true
    } catch (_: SQLiteException) {
        Log.w("ChatViewModel", "Could not save unread completion state")
        false
    }

    fun searchSessions(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _state.update { it.copy(searchHits = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(160)
            val hits = withContext(Dispatchers.IO) { db.searchSessions(query) }
            if (query.isNotBlank()) {
                _state.update { it.copy(searchHits = hits) }
            }
        }
    }

    fun renameSession(sessionId: String, title: String) {
        val trimmed = title.trim().ifBlank { stringsContext.getString(R.string.vm_untitled) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.updateSessionTitle(sessionId, trimmed) }
            _state.update { st ->
                st.copy(
                    sessions = st.sessions.map { if (it.id == sessionId) it.copy(title = trimmed) else it },
                    session = if (st.session?.id == sessionId) st.session.copy(title = trimmed) else st.session,
                )
            }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            sessionOperations.change {
                deleteStoredSession(sessionId)
                val remaining = withContext(Dispatchers.IO) { db.listSessions() }
                if (remaining.isEmpty()) {
                    val workspaceId = _state.value.workspace?.id ?: "default"
                    val created = withContext(Dispatchers.IO) {
                        db.createSession(stringsContext.getString(R.string.vm_new_chat), workspaceId)
                    }
                    _state.update { it.copy(sessions = listOf(created)) }
                    loadSessionInternal(created)
                } else {
                    val next = if (_state.value.session?.id == sessionId) remaining.first() else _state.value.session ?: remaining.first()
                    _state.update { it.copy(sessions = remaining) }
                    if (_state.value.session?.id == sessionId) loadSessionInternal(next)
                }
            }
        }
    }

    private suspend fun deleteStoredSession(sessionId: String) {
        val run = sessionOperations.runFor(sessionId)
        titleJobs.remove(sessionId)?.cancelAndJoin()
        if (run != null) {
            stopRun(run)
            run.job?.join()
        }
        withContext(Dispatchers.IO) {
            db.deleteSession(sessionId)
            runner.forgetSession(sessionId)
            container.jobs.killOwner(sessionId)
        }
        _state.update { it.copy(unreadCompletedSessionIds = it.unreadCompletedSessionIds - sessionId) }
    }

    fun send(sessionId: String, text: String, attachments: List<AttachmentInput> = emptyList()): Boolean {
        val snapshot = _state.value
        val session = snapshot.session ?: return false
        val workspace = snapshot.workspace ?: return false
        val conversation = visibleConversation?.takeIf { it.sessionId == sessionId } ?: return false
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return false
        val message = buildUserMessage(trimmed, attachments)
        val userItem = userItemFromMessage(message, attachments.map { it.name })
        val run = sessionOperations.tryStart(conversation) ?: return false
        val runHistory = conversation.history
        runHistory.add(message)
        updateConversation(conversation) { it.copy(items = it.items + userItem) }
        launchRun(run, R.string.vm_send_failed) {
            withContext(Dispatchers.IO) { db.appendMessage(run.sessionId, message) }
            startTitleJob(session, trimmed, attachments, snapshot.settings)
            executeRun(run, workspace, snapshot.settings, runHistory)
        }
        return true
    }

    fun regenerate(answerKey: String) {
        val snapshot = _state.value
        if (snapshot.regenerationTargetKey() != answerKey) return
        val workspace = snapshot.workspace ?: return
        val conversation = visibleConversation ?: return
        val run = sessionOperations.tryStart(conversation) ?: return
        launchRun(run, R.string.vm_regen_failed) {
            val stored = withContext(Dispatchers.IO) { db.listMessages(run.sessionId) }
            val lastUser = stored.lastOrNull { it.message.role == "user" } ?: return@launchRun
            val originalTailSeq = stored.last().seq
            val previousItems = snapshot.items.associateBy { it.key }
            val lastUserIndex = snapshot.items.indexOfLast { it is ChatItem.User }
            val answerKeys = if (lastUserIndex >= 0) {
                snapshot.items.drop(lastUserIndex + 1).mapTo(HashSet()) { it.key }
            } else emptySet()
            val retryHistory = withContext(Dispatchers.Default) {
                HistorySanitizer.sanitize(stored.takeWhile { it.seq <= lastUser.seq }.map { it.message }).toMutableList()
            }
            val attempt = RegenerationAttempt { persistRunMessage(run, it) }
            var replaced = false
            try {
                executeRun(
                    run, workspace, snapshot.settings, retryHistory,
                    saveMessage = attempt::onMessage,
                    onEvent = { event ->
                        attempt.onEvent(event)
                        // A stopped retry must not mark the original answer as interrupted.
                        if (event != AgentEvent.Cancelled) handleEvent(run, event)
                    },
                )
                currentCoroutineContext().ensureActive()
                val reply = attempt.completedReply() ?: return@launchRun
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        db.replaceRegeneratedReply(run.sessionId, lastUser.seq, originalTailSeq, reply)
                    }
                    conversation.history = retryHistory
                    updateConversation(conversation) { state -> state.copy(items = state.items.filterNot { it.key in answerKeys }) }
                    replaced = true
                }
            } finally {
                if (!replaced) {
                    finishStreaming(run)
                    val interrupted = stringsContext.getString(R.string.chat_interrupted_tool)
                    updateConversation(conversation) { state ->
                        state.copy(
                            items = state.items.mapNotNull { item ->
                                previousItems[item.key] ?: when {
                                    item !is ChatItem.Assistant -> item
                                    item.toolCalls.isEmpty() -> null
                                    else -> item.copy(toolCalls = item.toolCalls.map { it.interruptIfRunning(interrupted) })
                                }
                            },
                            usage = snapshot.usage,
                            contextStats = snapshot.contextStats,
                        )
                    }
                    if (attempt.hasToolMessages) {
                        // The failed retry may have performed tools. Keep their results in future context.
                        withContext(NonCancellable) {
                            conversation.history = withContext(Dispatchers.IO) {
                                HistorySanitizer.sanitize(db.listMessages(run.sessionId).map { it.message }).toMutableList()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun launchRun(
        run: ChatRun,
        failureMessage: Int,
        block: suspend () -> Unit,
    ) {
        val conversation = run.conversation
        val previousItemKeys = conversation.ui.items.mapTo(HashSet()) { it.key }
        conversation.ui = conversation.ui.copy(isRunning = true, usage = null)
        _state.update {
            it.withConversation(conversation.ui).copy(error = null, runningSessionIds = sessionOperations.runningSessionIds())
        }
        val job = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                handleEvent(
                    run,
                    AgentEvent.Error(
                        stringsContext.getString(failureMessage, e.message ?: e.javaClass.simpleName),
                        fatal = true,
                    ),
                )
            } finally {
                finishStreaming(run)
                withContext(NonCancellable) { run.noteWrite?.join() }
                if (run.stopRequested) {
                    markInterruptedTools(conversation, previousItemKeys)
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) { container.jobs.stopRun(run.id) }
                    }
                }
                markAllAssistantDone(conversation)
                val finishedNaturally = currentCoroutineContext().isActive
                withContext(NonCancellable) {
                    unreadCompletionMutex.withLock {
                        val visible = visibleConversation === conversation
                        val markUnread = !visible && !run.stopRequested && finishedNaturally &&
                            persistUnreadCompletion(run.sessionId, true)
                        sessionOperations.complete(run)
                        conversation.ui = conversation.ui.copy(isRunning = false, pendingApproval = null)
                        _state.update { state ->
                            val updated = if (visible) state.withConversation(conversation.ui) else state
                            updated.copy(
                                runningSessionIds = sessionOperations.runningSessionIds(),
                                unreadCompletedSessionIds = if (markUnread) {
                                    state.unreadCompletedSessionIds + run.sessionId
                                } else state.unreadCompletedSessionIds,
                            )
                        }
                    }
                }
                refreshSessions()
            }
        }
        if (sessionOperations.owns(run)) run.job = job
    }

    private suspend fun executeRun(
        run: ChatRun,
        workspace: Workspace,
        settings: AppSettings,
        runHistory: MutableList<ChatMessage>,
        saveMessage: suspend (CommittedMessage) -> Unit = { persistRunMessage(run, it) },
        onEvent: (AgentEvent) -> Unit = { handleEvent(run, it) },
    ) {
        run.lastActivityAt = System.currentTimeMillis()
        val watchdog = viewModelScope.launch {
            while (sessionOperations.owns(run)) {
                delay(15_000)
                if (sessionOperations.owns(run) && run.isUnresponsive(System.currentTimeMillis())) {
                    onEvent(
                        AgentEvent.Error(stringsContext.getString(R.string.vm_watchdog), fatal = true),
                    )
                    stopRun(run)
                    break
                }
            }
        }
        try {
            val subagentProfiles = if (settings.customSubagentsEnabled) {
                withContext(Dispatchers.IO) { db.listSubagentProfiles() }
            } else emptyList()
            runner.run(
                sessionId = run.sessionId,
                workspace = workspace,
                settings = settings,
                subagentProfiles = subagentProfiles,
                history = runHistory,
                approval = ApprovalHandler { request -> requestApproval(run, request) },
                onEvent = onEvent,
                backgroundJobRunId = run.id,
                onMessage = { committed ->
                    saveMessage(committed)
                    if (sessionOperations.owns(run)) ensureCommittedItem(run, committed)
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            onEvent(
                AgentEvent.Error(
                    stringsContext.getString(R.string.vm_run_failed, e.message ?: e.javaClass.simpleName),
                    fatal = true,
                ),
            )
        } finally {
            watchdog.cancel()
        }
    }

    private suspend fun persistRunMessage(run: ChatRun, committed: CommittedMessage) {
        withContext(Dispatchers.IO) {
            db.appendMessage(
                sessionId = run.sessionId,
                message = committed.message,
                id = "db_${committed.id}",
                usage = committed.usage,
                elapsedMs = committed.elapsedMs,
                firstTokenMs = committed.firstTokenMs,
            )
        }
    }

    fun stop(sessionId: String) {
        if (visibleConversation?.sessionId != sessionId) return
        sessionOperations.runFor(sessionId)?.let(::stopRun)
    }

    private fun stopRun(run: ChatRun) {
        run.stopRequested = true
        titleJobs[run.sessionId]?.cancel()
        run.job?.cancel()
        run.conversation.ui.pendingApproval?.decision?.complete(ApprovalDecision.DENY)
    }

    fun setAgentMode(mode: AgentMode) {
        if (_state.value.settings.agentMode == mode) return
        val choice = QuickChoice(mode)
        pendingAgentMode = choice
        _state.update { it.copy(settings = it.settings.copy(agentMode = mode)) }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                container.settings.saveAgentMode(mode)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (pendingAgentMode === choice) {
                    _state.update {
                        it.copy(
                            settings = it.settings.copy(agentMode = container.settings.settings.value.agentMode),
                            error = stringsContext.getString(R.string.chat_quick_setting_save_failed),
                        )
                    }
                }
            } finally {
                if (pendingAgentMode === choice) pendingAgentMode = null
            }
        }
    }

    fun setReasoningEffort(effort: ReasoningEffort) {
        if (_state.value.settings.reasoningEffort == effort) return
        val choice = QuickChoice(effort)
        pendingReasoningEffort = choice
        _state.update { it.copy(settings = it.settings.copy(reasoningEffort = effort)) }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                container.settings.saveReasoningEffort(effort)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (pendingReasoningEffort === choice) {
                    _state.update {
                        it.copy(
                            settings = it.settings.copy(reasoningEffort = container.settings.settings.value.reasoningEffort),
                            error = stringsContext.getString(R.string.chat_quick_setting_save_failed),
                        )
                    }
                }
            } finally {
                if (pendingReasoningEffort === choice) pendingReasoningEffort = null
            }
        }
    }

    fun resolveApproval(approval: ChatApproval, decision: ApprovalDecision) {
        if (visibleConversation?.ui?.pendingApproval === approval) approval.decision.complete(decision)
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun createLocalWorkspace(name: String) {
        viewModelScope.launch {
            try {
                val workspace = withContext(Dispatchers.IO) {
                    val workspace = WorkspaceFactory.createLocalWorkspace(container.context, name)
                    db.saveWorkspace(workspace)
                    workspace
                }
                afterWorkspaceCreated(workspace)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        error = stringsContext.getString(R.string.vm_create_ws_failed, e.message),
                    )
                }
            }
        }
    }

    fun createExternalWorkspace(name: String) {
        viewModelScope.launch {
            try {
                val workspace = withContext(Dispatchers.IO) {
                    val workspace = WorkspaceFactory.createExternalWorkspace(name)
                    db.saveWorkspace(workspace)
                    workspace
                }
                afterWorkspaceCreated(workspace)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        error = stringsContext.getString(R.string.vm_create_shared_failed, e.message),
                    )
                }
            }
        }
    }

    fun addSafWorkspace(uriString: String) {
        viewModelScope.launch {
            try {
                val uri = Uri.parse(uriString)
                val doc = DocumentFile.fromTreeUri(container.context, uri)
                val workspace = Workspace(
                    id = "saf_" + UUID.randomUUID().toString().take(8),
                    name = doc?.name?.ifBlank { stringsContext.getString(R.string.vm_saf_workspace) }
                        ?: stringsContext.getString(R.string.vm_saf_workspace),
                    kind = WorkspaceKind.SAF,
                    uri = uriString,
                    createdAt = System.currentTimeMillis(),
                )
                withContext(Dispatchers.IO) { db.saveWorkspace(workspace) }
                afterWorkspaceCreated(workspace)
            } catch (e: Exception) {
                _state.update {
                    it.copy(error = stringsContext.getString(R.string.vm_open_saf_failed, e.message))
                }
            }
        }
    }

    private suspend fun afterWorkspaceCreated(workspace: Workspace) {
        val workspaces = withContext(Dispatchers.IO) { db.listWorkspaces() }
        _state.update { it.copy(workspaces = workspaces) }
    }

    fun deleteWorkspace(workspaceId: String) {
        if (workspaceId == "default") return
        _state.update { it.copy(error = null) }
        viewModelScope.launch {
            sessionOperations.change {
                val workspace = _state.value.workspaces.firstOrNull { it.id == workspaceId } ?: return@change
                val workspaces = try {
                    withContext(Dispatchers.IO) {
                        if (db.deleteWorkspace(workspaceId)) db.listWorkspaces() else null
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _state.update { it.copy(error = stringsContext.getString(R.string.vm_delete_ws_failed)) }
                    return@change
                }
                if (workspaces == null) {
                    _state.update { it.copy(error = stringsContext.getString(R.string.vm_ws_has_sessions)) }
                    return@change
                }
                val uri = workspace.uri
                if (workspace.kind == WorkspaceKind.SAF && !uri.isNullOrBlank() && workspaces.none { it.uri == uri }) {
                    runCatching {
                        container.context.contentResolver.releasePersistableUriPermission(
                            Uri.parse(uri),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                }
                _state.update { it.copy(workspaces = workspaces, error = null) }
            }
        }
    }

    /** 同一会话内的并发子代理按顺序审批。其他会话在切回时显示各自的审批。 */
    private suspend fun requestApproval(
        run: ChatRun,
        request: ApprovalRequest,
    ): ApprovalDecision = run.approvalMutex.withLock {
        currentCoroutineContext().ensureActive()
        if (!sessionOperations.owns(run)) return@withLock ApprovalDecision.DENY
        val approval = ChatApproval(request)
        updateConversation(run.conversation) { it.copy(pendingApproval = approval) }
        try {
            approval.decision.await()
        } finally {
            run.lastActivityAt = System.currentTimeMillis()
            updateConversation(run.conversation) { it.copy(pendingApproval = null) }
        }
    }

    fun refreshMcp() {
        container.refreshMcp()
    }

    private fun startTitleJob(session: Session, text: String, attachments: List<AttachmentInput>, settings: AppSettings) {
        if (titleJobs[session.id]?.isActive == true ||
            !isDefaultSessionTitle(session.title, stringsContext.getString(R.string.vm_new_chat))
        ) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                generateTitle(session, text, attachments, settings)
            } finally {
                titleJobs.remove(session.id)
            }
        }
        titleJobs[session.id] = job
        job.start()
    }

    private suspend fun generateTitle(
        session: Session,
        text: String,
        attachments: List<AttachmentInput>,
        settings: AppSettings,
    ) {
        val defaultTitle = stringsContext.getString(R.string.vm_new_chat)
        val seed = buildString {
            if (text.isNotBlank()) append(text.take(1500))
            if (attachments.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("Attachments: ")
                append(attachments.joinToString(", ") { it.name })
            }
        }
        val fallback = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(24)
            ?: attachments.firstOrNull()?.name?.take(24)
            ?: stringsContext.getString(R.string.vm_new_chat)
        val generated = try {
            withContext(Dispatchers.IO) {
                container.client.complete(
                    config = settings.toAgentSettings(container.context).llmConfig(),
                    messages = listOf(
                        ChatMessage.system(
                            stringsContext.getString(R.string.vm_title_prompt),
                        ),
                        ChatMessage.user(
                            stringsContext.getString(R.string.vm_title_user, seed.take(2000)),
                        ),
                    ),
                    maxTokens = 32,
                    temperature = 0.2,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val title = generated
            ?.lineSequence()
            ?.firstOrNull()
            ?.trim()
            ?.removePrefix("标题：")
            ?.removePrefix("标题:")
            ?.removePrefix("Title:")
            ?.removePrefix("Title：")
            ?.trim(' ', '"', '“', '”', '\'', '《', '》', '「', '」', '。', '.', '：', ':')
            ?.replace(Regex("\\s+"), " ")
            ?.take(24)
            ?.takeIf { it.isNotBlank() }
            ?: fallback
        val current = withContext(Dispatchers.IO) { db.getSession(session.id) }
        if (current == null || !isDefaultSessionTitle(current.title, defaultTitle)) return
        withContext(Dispatchers.IO) { db.updateSessionTitle(session.id, title) }
        _state.update { st ->
            st.copy(
                session = if (st.session?.id == session.id) st.session.copy(title = title) else st.session,
                sessions = st.sessions.map { if (it.id == session.id) it.copy(title = title) else it },
            )
        }
    }

    private fun refreshSessions() {
        viewModelScope.launch {
            val sessions = withContext(Dispatchers.IO) { db.listSessions() }
            _state.update { st ->
                st.copy(
                    sessions = sessions,
                    session = st.session?.let { current -> sessions.firstOrNull { it.id == current.id } ?: current },
                )
            }
        }
    }

    /** 解析历史消息里的附件标记；兼容 1.1.0 之前写入的中文标记。 */
    private fun attachmentName(content: String): String? {
        val prefix = when {
            content.startsWith("[Attachment: ") -> "[Attachment: "
            content.startsWith("[附件: ") -> "[附件: "
            else -> return null
        }
        return content.removePrefix(prefix).substringBefore(']').substringBefore('）').ifBlank { null }
    }

    private fun buildUserMessage(text: String, attachments: List<AttachmentInput>): ChatMessage {
        if (attachments.isEmpty()) return ChatMessage.user(text)
        val array = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", text.ifBlank { "Please check the attachments." })
            })
            attachments.forEach { attachment ->
                if (attachment.isImage) {
                    val mime = attachment.mimeType.ifBlank { "image/png" }
                    val base64 = Base64.encodeToString(attachment.bytes, Base64.NO_WRAP)
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", "data:$mime;base64,$base64") })
                    })
                } else {
                    val content = if (looksBinary(attachment.bytes)) {
                        "[Attachment: ${attachment.name}] (binary file, content omitted)"
                    } else {
                        "[Attachment: ${attachment.name}]\n" + String(attachment.bytes, Charsets.UTF_8).take(400_000)
                    }
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", content)
                    })
                }
            }
        }
        return ChatMessage(role = "user", content = array)
    }

    private fun looksBinary(bytes: ByteArray): Boolean =
        bytes.take(4000).any { it == 0.toByte() }

    private fun userItemFromMessage(
        message: ChatMessage,
        attachmentNames: List<String> = emptyList(),
        key: String? = null,
    ): ChatItem.User {
        val itemKey = key ?: ("user_" + UUID.randomUUID().toString().take(8))
        val array = message.content as? JsonArray
        if (array == null || array.isEmpty()) {
            return ChatItem.User(
                key = itemKey,
                text = message.plainText(),
                attachments = attachmentNames,
            )
        }
        var text = ""
        val attachmentLabels = ArrayList<String>(attachmentNames)
        var images = 0
        array.forEachIndexed { index, element ->
            val obj = element as? JsonObject ?: return@forEachIndexed
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
            if (type == "image_url") {
                images++
            } else if (type == "text") {
                val content = (obj["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (index == 0) {
                    text = content
                } else {
                    val name = attachmentName(content)
                    if (name != null && name !in attachmentLabels) attachmentLabels.add(name)
                }
            }
        }
        return ChatItem.User(
            key = itemKey,
            text = text.ifBlank {
                if (images > 0 || attachmentLabels.isNotEmpty()) {
                    stringsContext.getString(R.string.chat_attachment_message)
                } else {
                    ""
                }
            },
            attachments = attachmentLabels,
            imageCount = images,
        )
    }

    private fun buildItems(stored: List<com.muzhou.droidagent.data.StoredMessage>): List<ChatItem> {
        val items = ArrayList<ChatItem>()
        val toolLocations = HashMap<String, Pair<Int, Int>>()
        for (entry in stored) {
            val message = entry.message
            when (message.role) {
                "user" -> items.add(userItemFromMessage(message, key = entry.id).copy(createdAt = entry.createdAt))
                "assistant" -> {
                    if (message.plainText().isBlank() && message.toolCalls.isNullOrEmpty() &&
                        message.reasoningContent.isNullOrBlank()
                    ) {
                        continue
                    }
                    val calls = message.toolCalls.orEmpty().map { call ->
                        UiToolCall(
                            id = call.id,
                            name = call.function.name,
                            arguments = call.function.arguments,
                            status = ToolStatus.WAITING,
                        )
                    }
                    val index = items.size
                    items.add(
                        ChatItem.Assistant(
                            key = entry.id,
                            text = message.plainText(),
                            reasoning = message.reasoningContent.orEmpty(),
                            toolCalls = calls,
                            streaming = false,
                            createdAt = entry.createdAt,
                            usage = entry.usage,
                            elapsedMs = entry.elapsedMs,
                            firstTokenMs = entry.firstTokenMs,
                        ),
                    )
                    calls.forEachIndexed { callIndex, call -> toolLocations[call.id] = index to callIndex }
                }
                "tool" -> {
                    val location = message.toolCallId?.let { toolLocations[it] }
                    if (location != null) {
                        val assistant = items[location.first] as ChatItem.Assistant
                        val calls = assistant.toolCalls.toMutableList()
                        val call = calls[location.second]
                        val output = message.plainText()
                        calls[location.second] = call.copy(
                            output = output,
                            status = if (message.isError == true) ToolStatus.ERROR else ToolStatus.DONE,
                            subagentRun = message.subagentRun,
                        )
                        items[location.first] = assistant.copy(toolCalls = calls)
                    }
                }
                "note" -> items.add(
                    ChatItem.Note(
                        key = entry.id,
                        text = message.plainText(),
                        error = false,
                    ),
                )
                "note_error" -> items.add(
                    ChatItem.Note(
                        key = entry.id,
                        text = message.plainText(),
                        error = true,
                    ),
                )
                else -> Unit
            }
        }
        return items.map { item ->
            if (item is ChatItem.Assistant && item.toolCalls.any { it.status == ToolStatus.WAITING }) {
                item.copy(
                    toolCalls = item.toolCalls.map { call ->
                        if (call.status == ToolStatus.WAITING) {
                            call.copy(
                                status = ToolStatus.ERROR,
                                output = stringsContext.getString(R.string.chat_interrupted_tool),
                            )
                        } else {
                            call
                        }
                    },
                )
            } else {
                item
            }
        }
    }

    private fun ensureCommittedItem(run: ChatRun, committed: CommittedMessage) {
        if (committed.message.role != "assistant") return
        // The committed message already includes every delta, including any waiting for the next UI flush.
        synchronized(run.streamLock) {
            run.pendingText.remove(committed.id)
            run.pendingReasoning.remove(committed.id)
        }
        val text = committed.message.plainText()
        val reasoning = committed.message.reasoningContent.orEmpty()
        updateConversation(run.conversation) { st ->
            val index = st.items.indexOfFirst { it is ChatItem.Assistant && it.key == committed.id }
            if (index >= 0) {
                val item = st.items[index] as ChatItem.Assistant
                val items = st.items.toMutableList()
                items[index] = item.copy(
                    text = text,
                    reasoning = reasoning,
                    usage = committed.usage ?: item.usage,
                    elapsedMs = committed.elapsedMs.takeIf { it > 0 } ?: item.elapsedMs,
                    firstTokenMs = committed.firstTokenMs.takeIf { it > 0 } ?: item.firstTokenMs,
                )
                st.copy(items = items)
            } else {
                st.copy(
                    items = st.items + ChatItem.Assistant(
                        key = committed.id,
                        text = text,
                        reasoning = reasoning,
                        streaming = st.isRunning,
                        usage = committed.usage,
                        elapsedMs = committed.elapsedMs,
                        firstTokenMs = committed.firstTokenMs,
                    ),
                )
            }
        }
    }

    private fun handleEvent(run: ChatRun, event: AgentEvent) {
        if (!sessionOperations.owns(run)) return
        run.recordActivity(event, System.currentTimeMillis())
        val conversation = run.conversation
        when (event) {
            AgentEvent.TurnStarted -> flushStreams(run)
            is AgentEvent.AssistantDelta -> enqueueDelta(run, event.messageId, event.text, false)
            is AgentEvent.ReasoningDelta -> enqueueDelta(run, event.messageId, event.text, true)
            is AgentEvent.RoundCommitted -> {
                flushStreams(run)
                markAssistantDone(conversation, event.messageId)
            }
            is AgentEvent.ToolCallStarted -> {
                flushStreams(run)
                addToolCall(conversation, event.toolCallId, event.name, event.arguments)
            }
            is AgentEvent.ToolCallFinished -> {
                updateToolCall(conversation, event.toolCallId) {
                    it.copy(
                        output = event.output,
                        status = if (event.isError) ToolStatus.ERROR else ToolStatus.DONE,
                        summary = event.summary,
                        subagentRun = event.subagentRun,
                    )
                }
            }
            is AgentEvent.TodoUpdated -> updateConversation(conversation) { it.copy(todo = event.items) }
            is AgentEvent.UsageUpdated -> {
                updateConversation(conversation) { st ->
                    val items = st.items.map { item ->
                        if (item is ChatItem.Assistant && item.key == event.messageId) {
                            item.copy(
                                usage = event.usage ?: item.usage,
                                elapsedMs = event.elapsedMs.takeIf { it > 0 } ?: item.elapsedMs,
                                firstTokenMs = event.firstTokenMs.takeIf { it > 0 } ?: item.firstTokenMs,
                            )
                        } else {
                            item
                        }
                    }
                    st.copy(
                        items = items,
                        usage = event.usage ?: st.usage,
                    )
                }
            }
            is AgentEvent.ContextStats -> updateConversation(conversation) { it.copy(contextStats = event) }

            is AgentEvent.Error -> {
                flushStreams(run)
                addNote(conversation, event.message, error = true)
                persistNote(run, event.message)
            }
            is AgentEvent.Cancelled -> {
                flushStreams(run)
                markAllAssistantDone(conversation, interrupted = true)
            }
            is AgentEvent.Finished -> {
                flushStreams(run)
                markAllAssistantDone(conversation)
            }
        }
    }

    private fun enqueueDelta(run: ChatRun, messageId: String, text: String, reasoning: Boolean) {
        synchronized(run.streamLock) {
            val target = if (reasoning) {
                run.pendingReasoning.getOrPut(messageId) { StringBuilder() }
            } else {
                run.pendingText.getOrPut(messageId) { StringBuilder() }
            }
            target.append(text)
            if (run.flushJob?.isActive != true) {
                run.flushJob = viewModelScope.launch {
                    delay(70)
                    synchronized(run.streamLock) { run.flushJob = null }
                    flushStreams(run)
                }
            }
        }
    }

    private fun finishStreaming(run: ChatRun) {
        synchronized(run.streamLock) {
            run.flushJob?.cancel()
            run.flushJob = null
        }
        flushStreams(run)
    }

    private fun flushStreams(run: ChatRun) {
        val texts: Map<String, String>
        val reasonings: Map<String, String>
        synchronized(run.streamLock) {
            texts = run.pendingText.mapValues { it.value.toString() }.filterValues { it.isNotEmpty() }
            reasonings = run.pendingReasoning.mapValues { it.value.toString() }.filterValues { it.isNotEmpty() }
            run.pendingText.clear()
            run.pendingReasoning.clear()
        }
        if (texts.isEmpty() && reasonings.isEmpty()) return
        updateConversation(run.conversation) { st ->
            val items = st.items.toMutableList()
            (texts.keys + reasonings.keys).forEach { id ->
                val index = items.indexOfFirst { it is ChatItem.Assistant && it.key == id }
                if (index >= 0) {
                    val assistant = items[index] as ChatItem.Assistant
                    items[index] = assistant.copy(
                        text = assistant.text + texts[id].orEmpty(),
                        reasoning = assistant.reasoning + reasonings[id].orEmpty(),
                        streaming = st.isRunning,
                    )
                } else {
                    items.add(
                        ChatItem.Assistant(
                            key = id,
                            text = texts[id].orEmpty(),
                            reasoning = reasonings[id].orEmpty(),
                            streaming = st.isRunning,
                        ),
                    )
                }
            }
            st.copy(items = items)
        }
    }

    private fun markAssistantDone(conversation: ChatConversation, messageId: String) {
        updateConversation(conversation) { st ->
            st.copy(items = st.items.map {
                if (it is ChatItem.Assistant && it.key == messageId) it.copy(streaming = false) else it
            })
        }
    }

    private fun markInterruptedTools(conversation: ChatConversation, previousItemKeys: Set<String>) {
        val interrupted = stringsContext.getString(R.string.chat_interrupted_tool)
        updateConversation(conversation) { ui ->
            ui.copy(items = ui.items.map { item ->
                if (item is ChatItem.Assistant && item.key !in previousItemKeys) {
                    item.copy(toolCalls = item.toolCalls.map { it.interruptIfRunning(interrupted) })
                } else item
            })
        }
    }

    private fun UiToolCall.interruptIfRunning(message: String): UiToolCall =
        if (status == ToolStatus.RUNNING || status == ToolStatus.WAITING) copy(status = ToolStatus.ERROR, output = message)
        else this

    private fun markAllAssistantDone(conversation: ChatConversation, interrupted: Boolean? = null) {
        updateConversation(conversation) { st ->
            val lastAssistantIndex = st.items.indexOfLast { it is ChatItem.Assistant }
            st.copy(items = st.items.mapIndexed { index, item ->
                if (item is ChatItem.Assistant) {
                    item.copy(
                        streaming = false,
                        interrupted = interrupted?.let { it && index == lastAssistantIndex }
                            ?: item.interrupted,
                    )
                } else {
                    item
                }
            })
        }
    }

    private fun addToolCall(conversation: ChatConversation, toolCallId: String, name: String, arguments: String) {
        updateConversation(conversation) { st ->
            val items = st.items.toMutableList()
            var index = items.indexOfLast { it is ChatItem.Assistant }
            if (index < 0) {
                items.add(ChatItem.Assistant(key = "asst_" + UUID.randomUUID().toString().take(8), streaming = false))
                index = items.lastIndex
            }
            val assistant = items[index] as ChatItem.Assistant
            if (assistant.toolCalls.any { it.id == toolCallId }) return@updateConversation st
            items[index] = assistant.copy(
                toolCalls = assistant.toolCalls + UiToolCall(
                    id = toolCallId,
                    name = name,
                    arguments = arguments,
                    status = ToolStatus.RUNNING,
                ),
            )
            st.copy(items = items)
        }
    }

    private fun updateToolCall(conversation: ChatConversation, toolCallId: String, transform: (UiToolCall) -> UiToolCall) {
        updateConversation(conversation) { st ->
            st.copy(items = st.items.map { item ->
                if (item is ChatItem.Assistant && item.toolCalls.any { it.id == toolCallId }) {
                    item.copy(toolCalls = item.toolCalls.map {
                        if (it.id == toolCallId) transform(it) else it
                    })
                } else {
                    item
                }
            })
        }
    }

    private fun addNote(conversation: ChatConversation, text: String, error: Boolean = false) {
        updateConversation(conversation) {
            it.copy(items = it.items + ChatItem.Note("note_" + UUID.randomUUID().toString().take(8), text, error))
        }
    }

    private fun persistNote(run: ChatRun, text: String) {
        if (text.isBlank()) return
        val preceding = run.noteWrite
        run.noteWrite = viewModelScope.launch {
            preceding?.join()
            withContext(Dispatchers.IO) {
                runCatching { db.appendNote(run.sessionId, text, error = true) }
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { ChatViewModel(container) }
        }
    }
}
