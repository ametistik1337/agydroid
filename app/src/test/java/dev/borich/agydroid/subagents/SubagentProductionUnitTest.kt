package dev.borich.agydroid.subagents

import dev.borich.agydroid.daemon.subagents.*
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SubagentProductionUnitTest {

    private lateinit var testScope: TestScope
    private lateinit var eventBus: SubagentEventBus
    private lateinit var registry: SubagentRegistry
    private lateinit var runner: SubagentTaskRunner
    private lateinit var manager: DefaultSubagentManager

    @Before
    fun setUp() {
        val dispatcher = StandardTestDispatcher()
        testScope = TestScope(dispatcher)
        eventBus = SubagentEventBus()
        registry = SubagentRegistry()
        runner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, onLog ->
                onLog("Executing mock task: ${task.typeName}")
                "Finished: ${task.prompt}"
            }
        )
        manager = DefaultSubagentManager(
            eventBus = eventBus,
            registry = registry,
            runner = runner
        )
    }

    // ==========================================
    // 1. Models & Registry Verification
    // ==========================================

    @Test
    fun testSubagentStatus_TerminalStates() {
        assertFalse(SubagentStatus.PENDING.isTerminal)
        assertFalse(SubagentStatus.RUNNING.isTerminal)
        assertTrue(SubagentStatus.COMPLETED.isTerminal)
        assertTrue(SubagentStatus.FAILED.isTerminal)
        assertTrue(SubagentStatus.CANCELLED.isTerminal)
    }

    @Test
    fun testBuiltinArchetypes_LoadedAndAvailable() {
        val archetypes = registry.getAllArchetypes()
        val names = archetypes.map { it.archetype.lowercase() }
        assertTrue(names.contains("research"))
        assertTrue(names.contains("deepcoder"))
        assertTrue(names.contains("deepinvestigator"))
        assertTrue(names.contains("teamwork_preview"))
        assertTrue(names.contains("self"))

        val researchSpec = registry.get("research")
        assertNotNull(researchSpec)
        assertFalse(researchSpec!!.isHidden)
        assertTrue(researchSpec.isBuiltin)

        val allowed = registry.resolveAllowedTools("research")
        assertTrue(allowed.contains("read_file"))
        assertTrue(allowed.contains("run_command"))
        assertFalse(allowed.contains("write_file"))
    }

    @Test
    fun testDefineSubagent_SanitizationAndDuplicateRejection() {
        val sanitized = registry.defineSubagent(
            name = "custom/security-auditor!!",
            description = "Audits crypto code",
            prompt = "Perform audit",
            toolGroups = listOf("read", "shell")
        )
        assertEquals("Defined custom subagent 'custom_security-auditor' successfully", sanitized)

        assertTrue(registry.isRegistered("custom_security-auditor"))
        assertNotNull(registry.get("custom_security-auditor"))

        // Duplicate rejection without allowOverwrite
        try {
            registry.defineSubagent(
                name = "custom_security-auditor",
                description = "Duplicate",
                prompt = "Prompt",
                allowOverwrite = false
            )
            fail("Expected IllegalArgumentException on duplicate registration")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("already registered"))
        }

        // Built-in overwrite rejection
        try {
            registry.defineSubagent(
                name = "research",
                description = "Cannot overwrite builtin",
                prompt = "Prompt"
            )
            fail("Expected IllegalArgumentException when trying to overwrite builtin archetype")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Cannot overwrite built-in"))
        }
    }

    // ==========================================
    // 2. Invocation Parsing & Validation
    // ==========================================

    @Test
    fun testInvokeSubagent_ArrayAndObjectFormats() = testScope.runTest {
        val jsonArray = """
            [
                {"typeName": "research", "prompt": "Task 1", "role": "Researcher"},
                {"typeName": "teamwork_preview", "prompt": "Task 2"}
            ]
        """.trimIndent()

        val result = manager.invokeSubagent("parent_sess_1", jsonArray)
        assertTrue(result.contains("Launched research as task-"))
        assertTrue(result.contains("Launched teamwork_preview as task-"))

        val tasks = manager.tasksFlow.value
        assertEquals(2, tasks.size)
        assertEquals("workspace_parent_sess_1", tasks[0].workspace)

        // Single object invocation with wrapper
        val jsonWrapped = """
            {
                "subagents": [
                    {"typeName": "self", "prompt": "Clone task", "workspace": "/sdcard/sandboxes/custom"}
                ]
            }
        """.trimIndent()

        val wrappedResult = manager.invokeSubagent("parent_sess_1", jsonWrapped)
        assertTrue(wrappedResult.contains("Launched self as task-"))

        val updatedTasks = manager.tasksFlow.value
        assertEquals(3, updatedTasks.size)
        val customTask = updatedTasks.first { it.typeName == "self" }
        assertEquals("/sdcard/sandboxes/custom", customTask.workspace)
    }

    @Test
    fun testInvokeSubagent_NestingDepthLimitEnforcement() = testScope.runTest {
        // Root: depth 0
        manager.invokeSubagent("root_sess", """[{"typeName": "research", "prompt": "L1"}]""")
        val l1Task = manager.tasksFlow.value.first { it.parentConversationId == "root_sess" }

        // Child 1: depth 1
        manager.invokeSubagent(l1Task.conversationId, """[{"typeName": "research", "prompt": "L2"}]""")
        val l2Task = manager.tasksFlow.value.first { it.parentConversationId == l1Task.conversationId }

        // Child 2: depth 2
        manager.invokeSubagent(l2Task.conversationId, """[{"typeName": "research", "prompt": "L3"}]""")
        val l3Task = manager.tasksFlow.value.first { it.parentConversationId == l2Task.conversationId }

        // Child 3: depth 3 -> should fail! (maxNestingDepth = 3)
        try {
            manager.invokeSubagent(l3Task.conversationId, """[{"typeName": "research", "prompt": "L4"}]""")
            fail("Expected IllegalStateException due to nesting depth limit")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Maximum subagent nesting depth"))
        }
    }

    @Test
    fun testInvokeSubagent_ConcurrencyLimitEnforcement() = testScope.runTest {
        val jsonArray = """
            [
                {"typeName": "research", "prompt": "T1"},
                {"typeName": "research", "prompt": "T2"},
                {"typeName": "research", "prompt": "T3"},
                {"typeName": "research", "prompt": "T4"}
            ]
        """.trimIndent()

        manager.invokeSubagent("parent_sess", jsonArray)
        assertEquals(4, manager.tasksFlow.value.count { it.isRunning })

        // 5th task should exceed concurrency limit 4
        try {
            manager.invokeSubagent("parent_sess", """[{"typeName": "research", "prompt": "T5"}]""")
            fail("Expected IllegalStateException due to concurrency saturation")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Max concurrent subagent limit reached"))
        }
    }

    // ==========================================
    // 3. Management Actions & Lifecycle
    // ==========================================

    @Test
    fun testManageSubagents_ListStatusKillAndKillAll() = testScope.runTest {
        manager.invokeSubagent(
            "parent_sess",
            """[{"typeName": "research", "prompt": "Audit code"}, {"typeName": "DeepCoder", "prompt": "Fix bug"}]"""
        )
        val initialTasks = manager.tasksFlow.value.filter { it.parentConversationId == "parent_sess" }
        assertEquals(2, initialTasks.size)

        // List action
        val listResult = manager.manageSubagents("parent_sess", "list", emptyList())
        assertTrue(listResult.contains("research"))
        assertTrue(listResult.contains("DeepCoder"))

        // Status action
        val statusResult = manager.manageSubagents("parent_sess", "status", listOf(initialTasks[0].id))
        assertTrue(statusResult.contains("status=RUNNING"))

        // Kill single subagent
        val killResult = manager.manageSubagents("parent_sess", "kill", listOf(initialTasks[0].id))
        assertTrue(killResult.contains("Terminated 1 subagents"))
        val killedTask = manager.getTask(initialTasks[0].id)
        assertNotNull(killedTask)
        assertEquals(SubagentStatus.CANCELLED, killedTask!!.status)
        assertFalse(killedTask.isRunning)

        // Kill all remaining subagents
        val killAllResult = manager.manageSubagents("parent_sess", "kill_all", emptyList())
        assertTrue(killAllResult.contains("Terminated 1 subagents"))
        assertEquals(0, manager.tasksFlow.value.count { it.isRunning })
    }

    // ==========================================
    // 4. Inter-Agent Messaging & Reactive Wakeup
    // ==========================================

    @Test
    fun testSendMessage_DirectAndChildrenBroadcast() = testScope.runTest {
        manager.invokeSubagent(
            "parent_sess",
            """[{"typeName": "research", "prompt": "C1"}, {"typeName": "research", "prompt": "C2"}]"""
        )
        val children = manager.tasksFlow.value.filter { it.parentConversationId == "parent_sess" }
        assertEquals(2, children.size)

        // Direct message
        val directResult = manager.sendMessage("parent_sess", children[0].conversationId, "Direct ping")
        assertTrue(directResult.contains("Message delivered to ${children[0].conversationId}"))
        val c1Msgs = manager.getMessages(children[0].conversationId)
        assertEquals(1, c1Msgs.size)
        assertTrue(c1Msgs[0].contains("Direct ping"))

        // Broadcast to @children
        val broadcastResult = manager.sendMessage("parent_sess", "@children", "Sync team checkpoint")
        assertTrue(broadcastResult.contains("Broadcast message delivered to 2 child subagents"))

        val c1After = manager.getMessages(children[0].conversationId)
        val c2After = manager.getMessages(children[1].conversationId)
        assertEquals(2, c1After.size)
        assertEquals(1, c2After.size)
        assertTrue(c2After[0].contains("Sync team checkpoint"))
    }

    // ==========================================
    // 5. Production Wiring & EventBus Connectivity
    // ==========================================

    @Test
    fun testAgyProcessManager_ProductionWiring_SharedEventBus() {
        val processManager = dev.borich.agydroid.daemon.AgyProcessManager()
        assertNotNull("subagentEventBus must be initialized", processManager.subagentEventBus)
        assertSame(
            "subagentManager.eventBus must share the exact same instance as subagentEventBus",
            processManager.subagentEventBus,
            processManager.subagentManager.eventBus
        )
        assertSame(
            "runner.eventBus must share the exact same instance as subagentEventBus",
            processManager.subagentEventBus,
            (processManager.subagentManager as dev.borich.agydroid.daemon.subagents.DefaultSubagentManager).runner.eventBus
        )
        assertSame(
            "agentEngine.subagentManager must be wired to subagentManager",
            processManager.subagentManager,
            processManager.agentEngine.subagentManager
        )
    }

    @Test
    fun testAgyProcessManager_ReactiveWakeupEndToEnd_EmitsOnSharedBus() = runTest {
        val sharedBus = SubagentEventBus()
        val runner = SubagentTaskRunner(
            scope = this,
            eventBus = sharedBus,
            executor = { task, _ -> "Task ${task.id} report" }
        )
        val manager = DefaultSubagentManager(
            eventBus = sharedBus,
            runner = runner
        )
        val processManager = dev.borich.agydroid.daemon.AgyProcessManager(
            subagentEventBus = sharedBus,
            subagentManager = manager
        )

        val events = mutableListOf<WakeupEvent>()
        val collectJob = launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            processManager.subagentEventBus.eventsFlow.collect { events.add(it) }
        }

        processManager.subagentManager.invokeSubagent(
            parentConvId = "parent_test",
            entriesJson = """[{"TypeName": "research", "Prompt": "Verify shared eventBus"}]"""
        )
        testScheduler.advanceUntilIdle()

        val finishedEvent = events.filterIsInstance<WakeupEvent.SubagentFinished>().firstOrNull()
        assertNotNull("SubagentFinished event must be received on processManager.subagentEventBus", finishedEvent)
        assertEquals(SubagentStatus.COMPLETED, finishedEvent!!.status)
        assertEquals("parent_test", finishedEvent.parentConversationId)

        collectJob.cancel()
    }
}
