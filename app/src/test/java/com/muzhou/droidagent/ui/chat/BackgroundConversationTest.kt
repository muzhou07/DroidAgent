package com.muzhou.droidagent.ui.chat

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.muzhou.droidagent.agent.PermissionMode
import com.muzhou.droidagent.agent.llm.ChatMessage
import com.muzhou.droidagent.agent.llm.LlmClient
import com.muzhou.droidagent.agent.llm.LlmConfig
import com.muzhou.droidagent.agent.llm.LlmEvent
import com.muzhou.droidagent.agent.llm.ToolDefinition
import com.muzhou.droidagent.agent.tool.ApprovalDecision
import com.muzhou.droidagent.data.AgentRunner
import com.muzhou.droidagent.data.AppContainer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackgroundConversationTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun switchingChatsIsolatesStreamingApprovalAndStop() {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
            Dispatchers.setMain(main)
            try {
                runBlocking(main) { withTimeout(20_000) { verifyBackgroundConversation() } }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    private suspend fun verifyBackgroundConversation() {
        val context: Application = RuntimeEnvironment.getApplication()
        val container = AppContainer(context)
        val client = ConversationClient()
        val runner = AgentRunner(context, container.mcp, container.web, client, container.jobs)
        val viewModel = ChatViewModel(container, runner)
        try {
            viewModel.state.first { it.ready && it.session != null }
            val workspace = container.db.ensureDefaultWorkspace()
            val alpha = container.db.createSession("Alpha", workspace.id).id
            val beta = container.db.createSession("Beta", workspace.id).id
            val gamma = container.db.createSession("Gamma", workspace.id).id
            suspend fun select(id: String): ChatUiState {
                viewModel.selectSession(id)
                return viewModel.state.first { it.session?.id == id }
            }

            select(alpha)
            assertEquals(PermissionMode.ASK, viewModel.state.value.settings.permissionMode)
            assertTrue(viewModel.send(alpha, "Alpha question"))
            client.alphaStarted.await()
            select(beta)
            assertFalse(viewModel.send(alpha, "Stale send"))
            assertTrue(viewModel.send(beta, "Beta question"))
            val betaOutput = viewModel.state.first { state ->
                state.items.any { it is ChatItem.Assistant && it.text == "Beta partial" }
            }
            assertEquals(setOf(alpha, beta), betaOutput.runningSessionIds)
            assertTrue(betaOutput.items.none { it is ChatItem.Assistant && it.text.contains("Alpha") })

            client.requestWrite.complete(Unit)
            select(alpha)
            val waiting = withTimeoutOrNull(5_000) {
                viewModel.state.first { it.pendingApproval != null || !it.isRunning }
            } ?: viewModel.state.value
            val approval = checkNotNull(waiting.pendingApproval) { "Expected Alpha approval: ${waiting.items}" }
            assertEquals("write_file", approval.request.toolName)
            assertNull(select(beta).pendingApproval)
            viewModel.resolveApproval(approval, ApprovalDecision.ALLOW_ONCE)
            viewModel.stop(beta)
            val betaStopped = viewModel.state.first { !it.isRunning }
            assertEquals(setOf(alpha), betaStopped.runningSessionIds)
            assertTrue(betaStopped.unreadCompletedSessionIds.isEmpty())
            assertFalse(File(checkNotNull(workspace.path), "alpha.txt").exists())

            assertSame(approval, select(alpha).pendingApproval)
            viewModel.resolveApproval(approval, ApprovalDecision.ALLOW_ONCE)
            client.alphaToolFinished.await()
            select(gamma)
            assertTrue(viewModel.send(gamma, "Gamma question"))
            client.gammaStarted.await()
            select(beta)
            client.finishAlpha.complete(Unit)
            client.finishGamma.complete(Unit)
            val finishedInBackground = viewModel.state.first { it.runningSessionIds.isEmpty() }
            assertEquals(beta, finishedInBackground.session?.id)
            assertEquals(setOf(alpha, gamma), finishedInBackground.unreadCompletedSessionIds)
            assertTrue(finishedInBackground.items.none { it is ChatItem.Assistant && it.text.contains("Alpha") })
            val openedAlpha = select(alpha)
            assertTrue(openedAlpha.items.any { it is ChatItem.Assistant && it.text == "Alpha done" })
            assertEquals(setOf(gamma), openedAlpha.unreadCompletedSessionIds)
            assertEquals("fixture", File(checkNotNull(workspace.path), "alpha.txt").readText())

            assertTrue(viewModel.send(alpha, "Alpha follow-up"))
            val finishedInView = viewModel.state.first { !it.isRunning }
            assertEquals(setOf(gamma), finishedInView.unreadCompletedSessionIds)
            viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()
            container.db.close()
            val restarted = ChatViewModel(container, runner)
            try {
                val restored = restarted.state.first { it.ready && it.session != null }
                assertEquals(setOf(gamma), restored.unreadCompletedSessionIds)
                restarted.selectSession(gamma)
                val openedGamma = restarted.state.first { it.session?.id == gamma }
                assertTrue(openedGamma.unreadCompletedSessionIds.isEmpty())
                assertTrue(container.db.listUnreadCompletedSessionIds().isEmpty())
            } finally {
                restarted.viewModelScope.cancel()
            }
        } finally {
            viewModel.viewModelScope.cancel()
            container.appScope.cancel()
        }
    }

    private class ConversationClient : LlmClient {
        val alphaStarted = CompletableDeferred<Unit>()
        val requestWrite = CompletableDeferred<Unit>()
        val alphaToolFinished = CompletableDeferred<Unit>()
        val finishAlpha = CompletableDeferred<Unit>()
        val gammaStarted = CompletableDeferred<Unit>()
        val finishGamma = CompletableDeferred<Unit>()

        override suspend fun streamChat(
            config: LlmConfig,
            messages: List<ChatMessage>,
            tools: List<ToolDefinition>,
            onEvent: suspend (LlmEvent) -> Unit,
        ) {
            when (messages.last { it.role == "user" }.plainText()) {
                "Beta question" -> {
                    onEvent(LlmEvent.Content("Beta partial"))
                    awaitCancellation()
                }
                "Gamma question" -> {
                    gammaStarted.complete(Unit)
                    finishGamma.await()
                    onEvent(LlmEvent.Content("Gamma done"))
                    onEvent(LlmEvent.Finished("stop"))
                    return
                }
            }
            if (messages.any { it.role == "tool" }) {
                alphaToolFinished.complete(Unit)
                finishAlpha.await()
                onEvent(LlmEvent.Content("Alpha done"))
                onEvent(LlmEvent.Finished("stop"))
            } else {
                onEvent(LlmEvent.Content("Alpha partial"))
                alphaStarted.complete(Unit)
                requestWrite.await()
                onEvent(LlmEvent.ToolDelta(0, "write", "write_file", """{"path":"alpha.txt","content":"fixture"}"""))
                onEvent(LlmEvent.Finished("tool_calls"))
            }
        }

        override suspend fun complete(
            config: LlmConfig,
            messages: List<ChatMessage>,
            maxTokens: Int,
            temperature: Double,
        ): String = error("These conversations already have titles")
    }
}
