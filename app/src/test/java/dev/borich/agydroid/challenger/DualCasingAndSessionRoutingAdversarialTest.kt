package dev.borich.agydroid.challenger

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.daemon.AgyCloudCodeClient
import dev.borich.agydroid.daemon.AgyProcessManager
import dev.borich.agydroid.daemon.CompactionEngine
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.daemon.SessionRepository
import dev.borich.agydroid.daemon.subagents.*
import dev.borich.agydroid.model.*
import dev.borich.agydroid.root.RootProvider
import dev.borich.agydroid.root.RootShellManager
import dev.borich.agydroid.root.RootStatus
import dev.borich.agydroid.viewmodel.ChatUiState
import dev.borich.agydroid.viewmodel.ChatViewModel
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

/**
 * Empirical Adversarial Challenger Verification Suite:
 * 1. Dual-casing resilience in NativeAgentEngine.executeTool:
 *    - manage_subagents: Action="list" vs action="list", Action="kill", action="kill", etc.
 *    - send_message: Recipient/Message (PascalCase) vs recipient/message (camelCase) vs mixed.
 *    - define_subagent: system_prompt vs prompt vs Prompt vs SystemPrompt, name/Name, toolGroups variations.
 *    - invoke_subagent: Subagents vs subagents, TypeName vs typeName, Prompt vs prompt.
 * 2. Session routing:
 *    - Verify that background session events are persisted in SessionRepository without altering active session messages in UI state.
 *    - Verify replay deduplication (prevent duplicate event processing from replay buffer).
 *    - Verify active session vs background session divergence handling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DualCasingAndSessionRoutingAdversarialTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        mockkStatic(android.util.Log::class)
        every { android.util.Log.v(any(), any()) } returns 0
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0

        mockkObject(RootShellManager)
        every { RootShellManager.detectRoot(any()) } returns RootStatus(
            isGranted = false,
            provider = RootProvider.NONE
        )

        tempDir = Files.createTempDirectory("session_repo_test_${System.currentTimeMillis()}").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
        tempDir.deleteRecursively()
    }

    // =========================================================================
    // 1. Dual-Casing Resilience in NativeAgentEngine.executeTool
    // =========================================================================

    @Test
    fun testManageSubagents_DualCasing_ActionPascalCaseVsLowercase() = runBlocking(Dispatchers.Default) {
        val eventBus = SubagentEventBus()
        val runner = SubagentTaskRunner(
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ -> "done" }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, runner = runner)
        val engine = NativeAgentEngine(client = mockk(relaxed = true))
        engine.subagentManager = manager

        // Launch a task first so list is not empty
        manager.invokeSubagent("conv_parent", """[{"TypeName": "research", "Prompt": "Dual casing check"}]""")

        // 1. Test canonical Draft-07 PascalCase: Action = "list"
        val pascalResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"Action": "list"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertFalse("PascalCase Action='list' must not fail with missing argument", pascalResult.startsWith("Error:"))
        assertTrue("PascalCase Action='list' must list active subagent", pascalResult.contains("Dual casing check"))

        // 2. Test legacy camelCase: action = "list"
        val lowerResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"action": "list"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertFalse("Lowercase action='list' must not fail with missing argument", lowerResult.startsWith("Error:"))
        assertTrue("Lowercase action='list' must list active subagent", lowerResult.contains("Dual casing check"))

        // 3. Test uppercase and mixed case Action values: "LIST", "List"
        val upperValResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"Action": "LIST"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertTrue("Upper Action value must succeed", upperValResult.contains("Dual casing check"))

        // 4. Test missing Action/action entirely -> returns explicit error
        val missingResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"foo": "bar"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertEquals("Missing action must return specific error message", "Error: Missing 'action' argument", missingResult)

        // 5. Test precedence: when both Action and action are present, Action takes precedence
        val precedenceResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"Action": "list", "action": "nonexistent_action"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertTrue("PascalCase Action takes precedence over lower action", precedenceResult.contains("Dual casing check"))
    }

    @Test
    fun testManageSubagents_DualCasing_KillAndStatusWithConversationIds() = runBlocking(Dispatchers.Default) {
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val eventBus = SubagentEventBus()
        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ ->
                delay(5000)
                "done"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, runner = runner)
        val engine = NativeAgentEngine(client = mockk(relaxed = true))
        engine.subagentManager = manager

        // Launch 2 subagents
        val launchRes = manager.invokeSubagent(
            "conv_parent",
            """[
                {"TypeName": "research", "Prompt": "Kill test 1"},
                {"TypeName": "research", "Prompt": "Kill test 2"}
            ]"""
        )
        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.parentConversationId == "conv_parent" && it.isRunning } < 2) {
                delay(20)
            }
        }
        val tasks = manager.tasksFlow.value.filter { it.parentConversationId == "conv_parent" }
        assertEquals(2, tasks.size)
        val task1 = tasks[0]
        val task2 = tasks[1]

        // 1. Kill task1 using PascalCase Action and ConversationIds
        val killPascalResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"Action": "kill", "ConversationIds": ["${task1.id}"]}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertTrue("PascalCase kill must succeed: $killPascalResult", killPascalResult.contains("Terminated 1 subagents"))

        // 2. Kill task2 using lowercase action and conversationIds
        val killLowerResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"action": "kill", "conversationIds": ["${task2.id}"]}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_parent"
        )
        assertTrue("Lowercase kill must succeed: $killLowerResult", killLowerResult.contains("Terminated 1 subagents"))
        runnerScope.cancel()
    }

    @Test
    fun testSendMessage_DualCasing_RecipientAndMessageResilience() = runBlocking(Dispatchers.Default) {
        val eventBus = SubagentEventBus()
        val runner = SubagentTaskRunner(
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ -> "done" }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, runner = runner)
        val engine = NativeAgentEngine(client = mockk(relaxed = true))
        engine.subagentManager = manager

        // Launch child subagent
        manager.invokeSubagent("parent_sess", """[{"TypeName": "research", "Prompt": "Worker"}]""")
        val child = manager.tasksFlow.value.first { it.parentConversationId == "parent_sess" }

        // 1. Canonical PascalCase: Recipient + Message
        val res1 = engine.executeTool(
            name = "send_message",
            argsJson = """{"Recipient": "${child.conversationId}", "Message": "Msg 1"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("PascalCase Recipient/Message must deliver: $res1", res1.contains("Message delivered to ${child.conversationId}"))

        // 2. Lowercase: recipient + message
        val res2 = engine.executeTool(
            name = "send_message",
            argsJson = """{"recipient": "${child.conversationId}", "message": "Msg 2"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("Lowercase recipient/message must deliver: $res2", res2.contains("Message delivered to ${child.conversationId}"))

        // 3. Mixed: Recipient + message
        val res3 = engine.executeTool(
            name = "send_message",
            argsJson = """{"Recipient": "${child.conversationId}", "message": "Msg 3"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("Mixed Recipient + message must deliver: $res3", res3.contains("Message delivered to ${child.conversationId}"))

        // 4. Mixed: recipient + Message
        val res4 = engine.executeTool(
            name = "send_message",
            argsJson = """{"recipient": "${child.conversationId}", "Message": "Msg 4"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("Mixed recipient + Message must deliver: $res4", res4.contains("Message delivered to ${child.conversationId}"))

        // 5. Broadcast @children with PascalCase vs lowercase
        val broadcastPascal = engine.executeTool(
            name = "send_message",
            argsJson = """{"Recipient": "@children", "Message": "Broadcast Pascal"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("Broadcast PascalCase delivered: $broadcastPascal", broadcastPascal.contains("Broadcast message delivered to 1 child subagents"))

        val broadcastLower = engine.executeTool(
            name = "send_message",
            argsJson = """{"recipient": "@children", "message": "Broadcast Lower"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("Broadcast Lowercase delivered: $broadcastLower", broadcastLower.contains("Broadcast message delivered to 1 child subagents"))

        // 6. Missing Recipient/recipient -> error
        val errNoRecipient = engine.executeTool(
            name = "send_message",
            argsJson = """{"Message": "no recipient"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertEquals("Error: Missing 'recipient' argument", errNoRecipient)

        // 7. Missing Message/message -> error
        val errNoMessage = engine.executeTool(
            name = "send_message",
            argsJson = """{"Recipient": "${child.conversationId}"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertEquals("Error: Missing 'message' argument", errNoMessage)
    }

    @Test
    fun testDefineSubagent_DualCasing_PromptAndToolGroupsVariations() = runBlocking(Dispatchers.Default) {
        val eventBus = SubagentEventBus()
        val registry = SubagentRegistry()
        val runner = SubagentTaskRunner(
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ -> "done" }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)
        val engine = NativeAgentEngine(client = mockk(relaxed = true))
        engine.subagentManager = manager

        // Variant 1: canonical Antigravity system_prompt (snake_case) + toolGroups
        val def1 = engine.executeTool(
            name = "define_subagent",
            argsJson = """{
                "name": "custom_agent_1",
                "description": "Agent using system_prompt",
                "system_prompt": "You are custom 1",
                "toolGroups": ["read", "shell"]
            }""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("define_subagent with system_prompt must succeed: $def1", def1.contains("Defined custom subagent 'custom_agent_1'"))
        assertTrue("Registry must contain custom_agent_1", registry.isRegistered("custom_agent_1"))
        assertEquals("You are custom 1", registry.get("custom_agent_1")?.systemPromptTemplate)

        // Variant 2: prompt (lowercase) + ToolGroups (PascalCase) + Name
        val def2 = engine.executeTool(
            name = "define_subagent",
            argsJson = """{
                "Name": "custom_agent_2",
                "Description": "Agent using prompt",
                "prompt": "You are custom 2",
                "ToolGroups": ["read"]
            }""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("define_subagent with prompt must succeed: $def2", def2.contains("Defined custom subagent 'custom_agent_2'"))
        assertTrue("Registry must contain custom_agent_2", registry.isRegistered("custom_agent_2"))
        assertEquals("You are custom 2", registry.get("custom_agent_2")?.systemPromptTemplate)

        // Variant 3: Prompt (PascalCase) + tool_groups (snake_case)
        val def3 = engine.executeTool(
            name = "define_subagent",
            argsJson = """{
                "name": "custom_agent_3",
                "description": "Agent using Prompt",
                "Prompt": "You are custom 3",
                "tool_groups": ["shell"]
            }""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("define_subagent with Prompt must succeed: $def3", def3.contains("Defined custom subagent 'custom_agent_3'"))
        assertEquals("You are custom 3", registry.get("custom_agent_3")?.systemPromptTemplate)

        // Variant 4: SystemPrompt (PascalCase)
        val def4 = engine.executeTool(
            name = "define_subagent",
            argsJson = """{
                "name": "custom_agent_4",
                "description": "Agent using SystemPrompt",
                "SystemPrompt": "You are custom 4"
            }""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("define_subagent with SystemPrompt must succeed: $def4", def4.contains("Defined custom subagent 'custom_agent_4'"))
        assertEquals("You are custom 4", registry.get("custom_agent_4")?.systemPromptTemplate)

        // Negative check: Missing prompt argument entirely
        val defNoPrompt = engine.executeTool(
            name = "define_subagent",
            argsJson = """{
                "name": "no_prompt_agent",
                "description": "No prompt supplied"
            }""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertEquals("Error: Missing 'prompt' argument", defNoPrompt)

        // Verify newly defined subagent can be invoked via invoke_subagent
        val invokeResult = engine.executeTool(
            name = "invoke_subagent",
            argsJson = """[{"TypeName": "custom_agent_1", "Prompt": "Run custom test"}]""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "parent_sess"
        )
        assertTrue("Invocation of dynamically defined subagent must succeed: $invokeResult", invokeResult.contains("Launched custom_agent_1 as task-"))
    }

    // =========================================================================
    // 2. Session Routing & Background Event Persistence
    // =========================================================================

    private suspend fun createTestEnvironment(
        initialSessions: List<Pair<AgentSession, List<ChatMessage>>> = emptyList()
    ): Triple<ChatViewModel, SessionRepository, AgyProcessManager> {
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.filesDir } returns tempDir
        val mockPrefs = mockk<SharedPreferences>(relaxed = true)
        every { mockContext.getSharedPreferences(any(), any()) } returns mockPrefs
        every { mockPrefs.getString(any(), any()) } answers { secondArg() as? String }
        every { mockPrefs.getBoolean(any(), any()) } answers { secondArg() as? Boolean ?: false }
        every { mockPrefs.getInt(any(), any()) } answers { secondArg() as? Int ?: 0 }

        val mockApp = mockk<AgyApplication>(relaxed = true)
        every { mockApp.applicationScope } returns CoroutineScope(SupervisorJob() + Dispatchers.Default)
        every { mockApp.applicationContext } returns mockContext
        every { mockApp.filesDir } returns tempDir
        every { mockApp.getSharedPreferences(any(), any()) } returns mockPrefs

        val sessionRepository = SessionRepository(mockContext)

        // Seed initial sessions BEFORE constructing ChatViewModel
        for ((session, msgs) in initialSessions) {
            sessionRepository.saveSession(session, msgs)
        }

        val accountManager = mockk<AgyAccountManager>(relaxed = true)
        coEvery { accountManager.getAccounts() } returns emptyList()
        coEvery { accountManager.getActiveEmail() } returns "user@example.com"
        coEvery { accountManager.preseedDefaultAccount() } returns null

        val cloudClient = mockk<AgyCloudCodeClient>(relaxed = true)
        coEvery { cloudClient.fetchAvailableModels() } returns AgyProcessManager.FALLBACK_MODELS

        val eventBus = SubagentEventBus()
        val runner = SubagentTaskRunner(
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ -> "done" }
        )
        val subagentManager = DefaultSubagentManager(eventBus = eventBus, runner = runner)
        val processManager = AgyProcessManager(
            accountManager = accountManager,
            cloudClient = cloudClient,
            subagentEventBus = eventBus,
            subagentManager = subagentManager
        )

        val compactionEngine = mockk<CompactionEngine>(relaxed = true)

        val viewModel = ChatViewModel(
            application = mockApp,
            accountManager = accountManager,
            processManager = processManager,
            sessionRepository = sessionRepository,
            compactionEngine = compactionEngine
        )

        // Wait for ChatViewModel.init (loadSessions) to finish
        if (initialSessions.isNotEmpty()) {
            withTimeout(3000) {
                while (viewModel.uiState.value.sessions.size < initialSessions.size) {
                    delay(20)
                }
            }
        }

        return Triple(viewModel, sessionRepository, processManager)
    }

    @Test
    fun testSessionRouting_BackgroundSubagentFinished_PersistedWithoutAlteringActiveSessionMessages() = runBlocking(Dispatchers.Default) {
        val activeSession = AgentSession(
            id = "session_active_1",
            title = "Active Work Session",
            conversationId = "conv_active_1"
        )
        val backgroundSession = AgentSession(
            id = "session_bg_2",
            title = "Background Processing Session",
            conversationId = "conv_bg_2"
        )

        val initialActiveMessages = listOf(
            ChatMessage(id = "msg1", role = MessageRole.USER, content = "Active turn 1"),
            ChatMessage(id = "msg2", role = MessageRole.ASSISTANT, content = "Active response 1")
        )
        val initialBgMessages = listOf(
            ChatMessage(id = "bg_msg1", role = MessageRole.USER, content = "Background query 1")
        )

        val (viewModel, sessionRepository, processManager) = createTestEnvironment(
            initialSessions = listOf(
                activeSession to initialActiveMessages,
                backgroundSession to initialBgMessages
            )
        )

        // Ensure active session is selected
        viewModel.switchSession(activeSession.id)
        withTimeout(3000) {
            while (viewModel.uiState.value.currentSessionId != activeSession.id || viewModel.uiState.value.messages.size != 2) {
                delay(20)
            }
        }

        // Verify initial state: Active session is selected
        assertEquals("Active session must be current", activeSession.id, viewModel.uiState.value.currentSessionId)
        assertEquals(2, viewModel.uiState.value.messages.size)

        // Trigger SubagentFinished event targeted at Background Session (conv_bg_2)
        val bgFinishedEvent = WakeupEvent.SubagentFinished(
            taskId = "task_bg_finish_999",
            typeName = "research",
            parentConversationId = backgroundSession.conversationId!!,
            status = SubagentStatus.COMPLETED,
            report = "Empirical background research report details"
        )

        val handleMethod = ChatViewModel::class.java.getDeclaredMethod("handleWakeupEvent", WakeupEvent::class.java)
        handleMethod.isAccessible = true
        handleMethod.invoke(viewModel, bgFinishedEvent)

        // Wait for background persistence to finish
        withTimeout(3000) {
            while (sessionRepository.getMessages(backgroundSession.id).size < 2) {
                delay(20)
            }
        }

        // 1. VERIFY ACTIVE SESSION: UI state messages must be UNTOUCHED
        assertEquals("Active session messages count must NOT change", 2, viewModel.uiState.value.messages.size)
        assertEquals("Active turn 1", viewModel.uiState.value.messages[0].content)
        assertEquals("Active response 1", viewModel.uiState.value.messages[1].content)
        assertEquals("Active session ID must remain active", activeSession.id, viewModel.uiState.value.currentSessionId)

        // 2. VERIFY BACKGROUND SESSION: Message was persisted to SessionRepository
        val persistedBgMessages = sessionRepository.getMessages(backgroundSession.id)
        assertEquals("Background session must have received the persisted report message", 2, persistedBgMessages.size)
        val reportMessage = persistedBgMessages.last()
        assertEquals(MessageRole.SYSTEM, reportMessage.role)
        assertTrue(reportMessage.content.contains("[Субагент 'research' (COMPLETED)]:"))
        assertTrue(reportMessage.content.contains("Empirical background research report details"))

        // 3. VERIFY BACKGROUND SESSION TIMESTAMP UPDATED IN UI SESSIONS LIST
        val updatedBgInSessions = viewModel.uiState.value.sessions.first { it.id == backgroundSession.id }
        assertTrue("Background session updatedAt should be refreshed", updatedBgInSessions.updatedAt > 0)
    }

    @Test
    fun testSessionRouting_BackgroundMessageReceived_PersistedWithoutAlteringActiveSessionMessages() = runBlocking(Dispatchers.Default) {
        val activeSession = AgentSession(
            id = "session_active_msg",
            title = "Active Work Session",
            conversationId = "conv_active_msg"
        )
        val backgroundSession = AgentSession(
            id = "session_bg_msg",
            title = "Background Processing Session",
            conversationId = "conv_bg_msg"
        )

        val initialActiveMessages = listOf(
            ChatMessage(id = "msg1", role = MessageRole.USER, content = "Active message")
        )
        val initialBgMessages = listOf(
            ChatMessage(id = "bg1", role = MessageRole.USER, content = "Background message")
        )

        val (viewModel, sessionRepository, processManager) = createTestEnvironment(
            initialSessions = listOf(
                activeSession to initialActiveMessages,
                backgroundSession to initialBgMessages
            )
        )

        // Ensure active session is selected
        viewModel.switchSession(activeSession.id)
        withTimeout(3000) {
            while (viewModel.uiState.value.currentSessionId != activeSession.id || viewModel.uiState.value.messages.size != 1) {
                delay(20)
            }
        }

        // Event targeted at background session
        val msgEvent = WakeupEvent.MessageReceived(
            senderConversationId = "subagent_worker_77",
            recipientConversationId = backgroundSession.conversationId!!,
            message = "Status update from worker 77"
        )

        val handleMethod = ChatViewModel::class.java.getDeclaredMethod("handleWakeupEvent", WakeupEvent::class.java)
        handleMethod.isAccessible = true
        handleMethod.invoke(viewModel, msgEvent)

        withTimeout(3000) {
            while (sessionRepository.getMessages(backgroundSession.id).size < 2) {
                delay(20)
            }
        }

        // 1. Active session UI state messages MUST NOT be altered
        assertEquals("Active session messages count must remain exactly 1", 1, viewModel.uiState.value.messages.size)
        assertEquals("Active message", viewModel.uiState.value.messages[0].content)

        // 2. Background session in SessionRepository MUST be updated
        val persistedBgMessages = sessionRepository.getMessages(backgroundSession.id)
        assertEquals("Background session must have 2 messages now", 2, persistedBgMessages.size)
        val lastMsg = persistedBgMessages.last()
        assertEquals(MessageRole.SYSTEM, lastMsg.role)
        assertTrue(lastMsg.content.contains("[Сообщение от 'subagent_worker_77']:"))
        assertTrue(lastMsg.content.contains("Status update from worker 77"))
    }

    @Test
    fun testSessionRouting_ReplayDeduplication_DiscardsDuplicateTaskIds() = runBlocking(Dispatchers.Default) {
        val activeSession = AgentSession(
            id = "session_active_other",
            title = "Active Session",
            conversationId = "conv_active_other"
        )
        val backgroundSession = AgentSession(
            id = "session_bg_dedup",
            title = "Background Dedup Session",
            conversationId = "conv_bg_dedup"
        )

        val (viewModel, sessionRepository, processManager) = createTestEnvironment(
            initialSessions = listOf(
                activeSession to emptyList(),
                backgroundSession to emptyList()
            )
        )

        viewModel.switchSession(activeSession.id)
        withTimeout(3000) {
            while (viewModel.uiState.value.currentSessionId != activeSession.id) {
                delay(20)
            }
        }

        val event = WakeupEvent.SubagentFinished(
            taskId = "task_duplicate_id_100",
            typeName = "research",
            parentConversationId = backgroundSession.conversationId!!,
            status = SubagentStatus.COMPLETED,
            report = "Dedup report"
        )

        val handleMethod = ChatViewModel::class.java.getDeclaredMethod("handleWakeupEvent", WakeupEvent::class.java)
        handleMethod.isAccessible = true

        // First delivery: should process and persist
        handleMethod.invoke(viewModel, event)
        withTimeout(3000) {
            while (sessionRepository.getMessages(backgroundSession.id).size < 1) {
                delay(20)
            }
        }

        val messagesAfterFirst = sessionRepository.getMessages(backgroundSession.id)
        assertEquals("First event must be persisted", 1, messagesAfterFirst.size)

        // Second delivery (simulating replay from SubagentEventBus replay buffer): should be rejected by processedWakeupTaskIds
        handleMethod.invoke(viewModel, event)
        delay(100)

        val messagesAfterSecond = sessionRepository.getMessages(backgroundSession.id)
        assertEquals("Duplicate event must be discarded without duplicate persistence", 1, messagesAfterSecond.size)
    }

    @Test
    fun testSessionRouting_ActiveSessionReceivesWakeupDirectly() = runBlocking(Dispatchers.Default) {
        val activeSession = AgentSession(
            id = "session_active_direct",
            title = "Active Direct Session",
            conversationId = "conv_active_direct"
        )
        val initialActiveMessages = listOf(
            ChatMessage(id = "m1", role = MessageRole.USER, content = "User asking for subagent")
        )

        val (viewModel, sessionRepository, processManager) = createTestEnvironment(
            initialSessions = listOf(activeSession to initialActiveMessages)
        )

        // Set streaming = true so it buffers into engine history without triggering send message recursion
        val setUiStateMethod = ChatViewModel::class.java.getDeclaredField("_uiState")
        setUiStateMethod.isAccessible = true
        val uiStateFlow = setUiStateMethod.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ChatUiState>
        uiStateFlow.update { it.copy(isStreaming = true) }

        val activeEvent = WakeupEvent.SubagentFinished(
            taskId = "task_active_finish_200",
            typeName = "DeepCoder",
            parentConversationId = activeSession.conversationId!!,
            status = SubagentStatus.COMPLETED,
            report = "Code completed successfully"
        )

        val handleMethod = ChatViewModel::class.java.getDeclaredMethod("handleWakeupEvent", WakeupEvent::class.java)
        handleMethod.isAccessible = true
        handleMethod.invoke(viewModel, activeEvent)

        // For ACTIVE session: UI state messages MUST be updated directly
        withTimeout(3000) {
            while (viewModel.uiState.value.messages.size < 2) {
                delay(20)
            }
        }
        assertEquals("Active session UI messages must contain reportMsg", 2, viewModel.uiState.value.messages.size)
        val reportMessage = viewModel.uiState.value.messages.last()
        assertEquals(MessageRole.SYSTEM, reportMessage.role)
        assertTrue(reportMessage.content.contains("[Субагент 'DeepCoder' (COMPLETED)]:"))
        assertTrue(reportMessage.content.contains("Code completed successfully"))

        // And also persisted to repository
        withTimeout(3000) {
            while (sessionRepository.getMessages(activeSession.id).size < 2) {
                delay(20)
            }
        }
        val persistedActive = sessionRepository.getMessages(activeSession.id)
        assertEquals("Active session must be persisted with reportMsg", 2, persistedActive.size)
    }

    @Test
    fun testSessionRouting_ActiveSessionWakesUpAgent_WhenNotStreaming_CompletedStatus() = runBlocking(Dispatchers.Default) {
        val activeSession = AgentSession(
            id = "session_active_wakeup",
            title = "Active Wakeup Session",
            conversationId = "conv_active_wakeup"
        )
        val initialActiveMessages = listOf(
            ChatMessage(id = "m1", role = MessageRole.USER, content = "Main task started")
        )

        val (viewModel, sessionRepository, processManager) = createTestEnvironment(
            initialSessions = listOf(activeSession to initialActiveMessages)
        )

        viewModel.switchSession(activeSession.id)
        withTimeout(3000) {
            while (viewModel.uiState.value.currentSessionId != activeSession.id || viewModel.uiState.value.messages.size != 1) {
                delay(20)
            }
        }

        assertFalse("Initially agent must NOT be streaming", viewModel.uiState.value.isStreaming)

        val activeEvent = WakeupEvent.SubagentFinished(
            taskId = "task_active_wakeup_101",
            typeName = "research",
            parentConversationId = activeSession.conversationId!!,
            status = SubagentStatus.COMPLETED,
            report = "Research synthesis finished successfully"
        )

        val handleMethod = ChatViewModel::class.java.getDeclaredMethod("handleWakeupEvent", WakeupEvent::class.java)
        handleMethod.isAccessible = true
        handleMethod.invoke(viewModel, activeEvent)

        // Wakeup event must add system message and automatically wake up the agent (isStreaming = true)
        withTimeout(3000) {
            while (viewModel.uiState.value.messages.size < 2) {
                delay(20)
            }
        }

        val reportMessage = viewModel.uiState.value.messages.first { it.role == MessageRole.SYSTEM }
        assertTrue("Notification tag must be present", reportMessage.content.contains("[Notification]"))
        assertTrue("Subagent name and status must be present", reportMessage.content.contains("[Субагент 'research' (COMPLETED)]:"))
        assertTrue("Report text must be present", reportMessage.content.contains("Research synthesis finished successfully"))

        // Verify that agent was automatically woken up
        assertTrue("Agent must be woken up into streaming state", viewModel.uiState.value.isStreaming)
    }

    @Test
    fun testSessionRouting_ActiveSessionWakesUpAgent_WhenNotStreaming_CancelledStatus() = runBlocking(Dispatchers.Default) {
        val activeSession = AgentSession(
            id = "session_active_cancel",
            title = "Active Cancel Session",
            conversationId = "conv_active_cancel"
        )
        val initialActiveMessages = listOf(
            ChatMessage(id = "m1", role = MessageRole.USER, content = "User task with subagent")
        )

        val (viewModel, sessionRepository, processManager) = createTestEnvironment(
            initialSessions = listOf(activeSession to initialActiveMessages)
        )

        viewModel.switchSession(activeSession.id)
        withTimeout(3000) {
            while (viewModel.uiState.value.currentSessionId != activeSession.id || viewModel.uiState.value.messages.size != 1) {
                delay(20)
            }
        }

        val cancelEvent = WakeupEvent.SubagentFinished(
            taskId = "task_active_cancel_202",
            typeName = "DeepCoder",
            parentConversationId = activeSession.conversationId!!,
            status = SubagentStatus.CANCELLED,
            report = "Cancelled manually"
        )

        val handleMethod = ChatViewModel::class.java.getDeclaredMethod("handleWakeupEvent", WakeupEvent::class.java)
        handleMethod.isAccessible = true
        handleMethod.invoke(viewModel, cancelEvent)

        withTimeout(3000) {
            while (viewModel.uiState.value.messages.size < 2) {
                delay(20)
            }
        }

        val reportMessage = viewModel.uiState.value.messages.first { it.role == MessageRole.SYSTEM }
        assertEquals("[Notification] Субагент 'DeepCoder' остановлен.", reportMessage.content)
        assertTrue("Agent must be woken up into streaming state upon subagent cancellation", viewModel.uiState.value.isStreaming)
    }

    @Test
    fun testNativeAgentEngine_PromptAndToolDefinitionDirectives() = runBlocking(Dispatchers.Default) {
        val prompt = dev.borich.agydroid.daemon.NativeAgentEngine.buildSystemPrompt()
        assertTrue("System prompt must contain <messaging> block", prompt.contains("<messaging>"))
        assertTrue("System prompt must contain <subagents> block", prompt.contains("<subagents>"))
        assertTrue("System prompt must strictly forbid polling", prompt.contains("категорически ЗАПРЕЩЕНО опрашивать статус субагента в цикле"))
        assertTrue("System prompt must mention automatic [Notification]", prompt.contains("[Notification]"))

        val engine = dev.borich.agydroid.daemon.NativeAgentEngine(
            client = mockk(relaxed = true),
            mcpClientManager = mockk(relaxed = true),
            subagentManager = mockk(relaxed = true)
        )
        val tools = engine.getToolDefinitions()
        val decls = tools[0].asJsonObject.getAsJsonArray("functionDeclarations")
        val invokeTool = decls.map { it.asJsonObject }.firstOrNull { it.get("name")?.asString == "invoke_subagent" }
        assertNotNull("invoke_subagent must be present in tool definitions", invokeTool)
        val desc = invokeTool!!.get("description").asString
        assertTrue("Description must prohibit polling in a loop", desc.contains("Do NOT poll or check subagent status in a loop"))
        assertTrue("Description must instruct to end turn", desc.contains("End your turn."))
    }
}
