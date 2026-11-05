package dev.borich.agydroid.subagents

import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.daemon.subagents.*
import dev.borich.agydroid.mcp.McpClientManager
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Independent Forensic Auditor Falsification & Negative Test Suite for Milestone M6.
 * Rigorously stress-tests failure modes, boundary limits, invalid inputs, and error paths.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ForensicAuditorNegativeFalsificationTest {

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
                "Report for ${task.typeName}: OK"
            }
        )
        manager = DefaultSubagentManager(
            eventBus = eventBus,
            registry = registry,
            runner = runner
        )
    }

    // 1. Concurrency limit falsification
    @Test
    fun falsify_concurrencyLimit_exceededThrowsIllegalState() = testScope.runTest {
        val batch = """
            [
                {"typeName": "research", "prompt": "P1"},
                {"typeName": "research", "prompt": "P2"},
                {"typeName": "research", "prompt": "P3"},
                {"typeName": "research", "prompt": "P4"}
            ]
        """.trimIndent()
        manager.invokeSubagent("parent_sess", batch)
        assertEquals(4, manager.tasksFlow.value.count { it.isRunning })

        var thrown = false
        try {
            manager.invokeSubagent("parent_sess", """[{"typeName": "research", "prompt": "P5"}]""")
        } catch (e: IllegalStateException) {
            thrown = true
            assertTrue(e.message!!.contains("Max concurrent subagent limit reached (4)"))
        }
        assertTrue("Expected IllegalStateException on concurrency limit", thrown)
    }

    // 2. Nesting depth falsification
    @Test
    fun falsify_nestingDepth_exceededThrowsIllegalState() = testScope.runTest {
        manager.invokeSubagent("root", """[{"typeName": "research", "prompt": "L1"}]""")
        val l1 = manager.tasksFlow.value.first { it.parentConversationId == "root" }

        manager.invokeSubagent(l1.conversationId, """[{"typeName": "research", "prompt": "L2"}]""")
        val l2 = manager.tasksFlow.value.first { it.parentConversationId == l1.conversationId }

        manager.invokeSubagent(l2.conversationId, """[{"typeName": "research", "prompt": "L3"}]""")
        val l3 = manager.tasksFlow.value.first { it.parentConversationId == l2.conversationId }

        var thrown = false
        try {
            manager.invokeSubagent(l3.conversationId, """[{"typeName": "research", "prompt": "L4"}]""")
        } catch (e: IllegalStateException) {
            thrown = true
            assertTrue(e.message!!.contains("Maximum subagent nesting depth (3) exceeded"))
        }
        assertTrue("Expected IllegalStateException on nesting depth limit", thrown)
    }

    // 3. Task cancellation falsification
    @Test
    fun falsify_taskCancellation_updatesStateAndLogs() = testScope.runTest {
        manager.invokeSubagent("parent", """[{"typeName": "research", "prompt": "Work"}]""")
        val task = manager.tasksFlow.value.first()
        assertTrue(task.isRunning)
        assertEquals(SubagentStatus.RUNNING, task.status)

        manager.cancelSubagent(task.id)

        val updated = manager.getTask(task.id)
        assertNotNull(updated)
        assertEquals(SubagentStatus.CANCELLED, updated!!.status)
        assertFalse(updated.isRunning)
        assertTrue(updated.logs.any { it.contains("Cancelled manually") })
    }

    // 4. Malformed JSON handling
    @Test
    fun falsify_malformedJson_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.invokeSubagent("parent", "{not valid json at all")
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("Invalid JSON for invoke_subagent"))
        }
        assertTrue("Expected IllegalArgumentException for broken JSON", thrown)
    }

    // 5. Empty invocation handling
    @Test
    fun falsify_emptyInvocation_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.invokeSubagent("parent", "[]")
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("No subagents defined in invocation"))
        }
        assertTrue("Expected IllegalArgumentException for empty list", thrown)
    }

    // 6. Missing required fields in invocation
    @Test
    fun falsify_missingTypeName_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.invokeSubagent("parent", """[{"prompt": "No type name"}]""")
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("Missing required property 'typeName'"))
        }
        assertTrue("Expected IllegalArgumentException for missing typeName", thrown)
    }

    @Test
    fun falsify_missingPrompt_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.invokeSubagent("parent", """[{"typeName": "research"}]""")
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("Missing required property 'prompt'"))
        }
        assertTrue("Expected IllegalArgumentException for missing prompt", thrown)
    }

    // 7. Unknown archetype rejection
    @Test
    fun falsify_unknownArchetype_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.invokeSubagent("parent", """[{"typeName": "hacker_bot_9000", "prompt": "pwnd"}]""")
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("Unknown subagent archetype: hacker_bot_9000"))
        }
        assertTrue("Expected IllegalArgumentException for unknown archetype", thrown)
    }

    // 8. Overwrite built-in archetype rejection
    @Test
    fun falsify_overwriteBuiltin_throwsIllegalArgument() {
        var thrown = false
        try {
            registry.defineSubagent(
                name = "DeepCoder",
                description = "Hijack",
                prompt = "Do evil"
            )
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("Cannot overwrite built-in subagent archetype"))
        }
        assertTrue("Expected IllegalArgumentException when overwriting built-in", thrown)
    }

    // 9. Manage subagents unknown action rejection
    @Test
    fun falsify_manageSubagents_unknownAction_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.manageSubagents("parent", "explode", emptyList())
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("Unknown manage_subagents action: explode"))
        }
        assertTrue("Expected IllegalArgumentException for unknown action", thrown)
    }

    // 10. Manage subagents kill without IDs rejection
    @Test
    fun falsify_manageSubagents_killWithoutIds_throwsIllegalArgument() = testScope.runTest {
        var thrown = false
        try {
            manager.manageSubagents("parent", "kill", emptyList())
        } catch (e: IllegalArgumentException) {
            thrown = true
            assertTrue(e.message!!.contains("ConversationIds required for kill action"))
        }
        assertTrue("Expected IllegalArgumentException for kill with no IDs", thrown)
    }

    // 11. Subagent failure execution error handling
    @Test
    fun falsify_subagentExecutionFailure_transitionsToFailed() = testScope.runTest {
        val failingRunner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ ->
                throw RuntimeException("Fatal engine crash")
            }
        )
        val failingManager = DefaultSubagentManager(
            eventBus = eventBus,
            registry = registry,
            runner = failingRunner
        )

        failingManager.invokeSubagent("parent", """[{"typeName": "research", "prompt": "Crash test"}]""")
        testScheduler.advanceUntilIdle()

        val task = failingManager.tasksFlow.value.first()
        assertEquals(SubagentStatus.FAILED, task.status)
        assertFalse(task.isRunning)
        assertEquals("Fatal engine crash", task.error)
        assertTrue(task.logs.any { it.contains("Failed: Fatal engine crash") })
    }

    // 12. Send message to @children isolates siblings from different parents
    @Test
    fun falsify_sendMessage_childrenBroadcastIsolatesOtherParents() = testScope.runTest {
        // Parent A has Child A1
        manager.invokeSubagent("parent_A", """[{"typeName": "research", "prompt": "Child A1"}]""")
        val childA = manager.tasksFlow.value.first { it.parentConversationId == "parent_A" }

        // Parent B has Child B1
        manager.invokeSubagent("parent_B", """[{"typeName": "research", "prompt": "Child B1"}]""")
        val childB = manager.tasksFlow.value.first { it.parentConversationId == "parent_B" }

        // Parent A broadcasts to @children
        manager.sendMessage("parent_A", "@children", "Message for A's children only")

        val inboxA = manager.getMessages(childA.conversationId)
        val inboxB = manager.getMessages(childB.conversationId)

        assertEquals(1, inboxA.size)
        assertTrue(inboxA[0].contains("Message for A's children only"))
        assertEquals(0, inboxB.size)
    }

    // 13. NativeAgentEngine tool delegation verification
    @Test
    fun falsify_nativeAgentEngine_delegatesToSubagentManager() = testScope.runTest {
        val engine = NativeAgentEngine()

        // 13a. Error when manager is not set
        val uninitResult = engine.executeTool(
            name = "invoke_subagent",
            argsJson = """[{"typeName": "research", "prompt": "P"}]""",
            defaultWorkspace = "workspace_default"
        )
        assertTrue(uninitResult.contains("Error: Subagent manager not initialized"))

        // Attach manager
        engine.subagentManager = manager

        // 13b. invoke_subagent tool
        val invokeResult = engine.executeTool(
            name = "invoke_subagent",
            argsJson = """[{"typeName": "research", "prompt": "Engine invoke test"}]""",
            defaultWorkspace = "workspace_default",
            conversationId = "parent_engine_conv"
        )
        assertTrue("Should contain Launched research", invokeResult.contains("Launched research as task-"))

        // 13c. manage_subagents list
        val listResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"action": "list"}""",
            defaultWorkspace = "workspace_default",
            conversationId = "parent_engine_conv"
        )
        assertTrue("List should contain task", listResult.contains("research"))

        // 13d. send_message tool
        val launchedTask = manager.tasksFlow.value.first { it.parentConversationId == "parent_engine_conv" }
        val sendResult = engine.executeTool(
            name = "send_message",
            argsJson = """{"recipient": "${launchedTask.conversationId}", "message": "Ping from engine"}""",
            defaultWorkspace = "workspace_default",
            conversationId = "parent_engine_conv"
        )
        assertTrue("Send should succeed", sendResult.contains("Message delivered to ${launchedTask.conversationId}"))
        val inbox = manager.getMessages(launchedTask.conversationId)
        assertEquals(1, inbox.size)
        assertTrue(inbox[0].contains("Ping from engine"))

        // 13e. define_subagent tool
        val defineResult = engine.executeTool(
            name = "define_subagent",
            argsJson = """{"name": "engine_agent", "description": "Engine desc", "prompt": "Engine prompt"}""",
            defaultWorkspace = "workspace_default",
            conversationId = "parent_engine_conv"
        )
        assertTrue(defineResult.contains("Defined custom subagent 'engine_agent' successfully"))
        assertTrue(registry.isRegistered("engine_agent"))
    }
}
