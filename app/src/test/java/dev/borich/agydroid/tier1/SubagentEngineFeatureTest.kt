package dev.borich.agydroid.tier1

import dev.borich.agydroid.contract.*
import dev.borich.agydroid.harness.SubagentEngineHarness
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Tier 1: Feature Coverage Tests for Requirement R2 / Features F20–F23 (Subagent Engine).
 * Covers F20 (Models & Schemas), F21 (Task Runner), F22 (Reactive Wakeup), F23 (Tasks UI Modal).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubagentEngineFeatureTest {

    private lateinit var testScope: TestScope
    private lateinit var harness: SubagentEngineHarness

    @Before
    fun setUp() {
        val dispatcher = StandardTestDispatcher()
        testScope = TestScope(dispatcher)
        harness = SubagentEngineHarness(scope = testScope, maxNestingDepth = 3, maxConcurrentTasks = 4)
    }

    // ==========================================
    // Feature F20: Subagent Data Models & Schemas (>= 5 tests)
    // ==========================================

    @Test
    fun testF20_SubagentSpec_DefaultValuesAndValidation() {
        val spec = SubagentSpec(
            typeName = "DeepCoder",
            prompt = "Implement feature X"
        )
        assertEquals("DeepCoder", spec.typeName)
        assertEquals("general", spec.role)
        assertEquals("inherit", spec.workspace)
        assertEquals(ExecutionMode.AUTO, spec.executionMode)
        assertTrue(spec.runAsTask)
        assertNull(spec.model)
    }

    @Test
    fun testF20_MultiSubagentInvocationJsonParsing_ArrayFormat() = testScope.runTest {
        val json = """
            [
                {"typeName": "research", "prompt": "Survey topic A", "role": "researcher"},
                {"typeName": "DeepCoder", "prompt": "Implement topic A", "role": "coder"}
            ]
        """.trimIndent()

        val output = harness.invokeSubagent("parent_conv_1", json)
        assertTrue(output.contains("Launched research"))
        assertTrue(output.contains("Launched DeepCoder"))

        val tasks = harness.tasksFlow.value
        assertEquals(2, tasks.size)
        assertEquals("researcher", tasks.first { it.typeName == "research" }.role)
        assertEquals("coder", tasks.first { it.typeName == "DeepCoder" }.role)
    }

    @Test
    fun testF20_SingleSubagentInvocationJsonParsing_ObjectFormat() = testScope.runTest {
        val json = """
            {
                "typeName": "research",
                "prompt": "Investigate security policy",
                "model": "gemini-3.8-flash",
                "executionMode": "plan"
            }
        """.trimIndent()

        val output = harness.invokeSubagent("parent_conv_2", json)
        assertTrue(output.contains("Launched research"))

        val task = harness.tasksFlow.value.first()
        assertEquals("gemini-3.8-flash", task.model)
        assertEquals(ExecutionMode.PLAN, task.executionMode)
    }

    @Test
    fun testF20_DefineSubagent_SanitizesNameAndPersistsInRegistry() = testScope.runTest {
        val result = harness.defineSubagent(
            name = "custom/security-auditor!!",
            description = "Audits permissions and access tokens",
            prompt = "You are a security auditor.",
            toolGroups = listOf("read", "shell")
        )
        assertTrue(result.contains("Defined custom subagent"))

        // Invoking with sanitized name should succeed
        val invokeJson = """
            {"typeName": "custom_security-auditor", "prompt": "Audit repo"}
        """.trimIndent()
        val invokeResult = harness.invokeSubagent("conv_3", invokeJson)
        assertTrue(invokeResult.contains("Launched custom_security-auditor"))
    }

    @Test
    fun testF20_SubagentTaskStatus_TransitionsFromRunningToCompleted() = testScope.runTest {
        val json = """{"typeName": "research", "prompt": "Quick check"}"""
        harness.invokeSubagent("parent_conv_4", json)

        testScheduler.advanceUntilIdle()

        val task = harness.tasksFlow.value.first()
        assertEquals(SubagentStatus.COMPLETED, task.status)
        assertFalse(task.isRunning)
        assertTrue(task.logs.any { it.contains("Completed successfully") })
    }

    // ==========================================
    // Feature F21: Asynchronous Subagent Task Runner (>= 5 tests)
    // ==========================================

    @Test
    fun testF21_IsolatedConversationId_EachSubagentGetsUniqueId() = testScope.runTest {
        val json = """
            [
                {"typeName": "research", "prompt": "Task 1"},
                {"typeName": "research", "prompt": "Task 2"}
            ]
        """.trimIndent()
        harness.invokeSubagent("parent_conv_5", json)

        val tasks = harness.tasksFlow.value
        assertEquals(2, tasks.size)
        assertNotEquals(tasks[0].conversationId, tasks[1].conversationId)
        assertTrue(tasks[0].conversationId.startsWith("subagent_"))
        assertTrue(tasks[1].conversationId.startsWith("subagent_"))
    }

    @Test
    fun testF21_WorkspaceInheritance_MapsToParentWorkspace() = testScope.runTest {
        val json = """{"typeName": "DeepCoder", "prompt": "Edit files", "workspace": "inherit"}"""
        harness.invokeSubagent("parent_123", json)

        val task = harness.tasksFlow.value.first()
        assertEquals("workspace_parent_123", task.workspace)
    }

    @Test
    fun testF21_WorkspaceBranch_MaintainsExplicitBranchPath() = testScope.runTest {
        val json = """{"typeName": "DeepCoder", "prompt": "Sandbox task", "workspace": "/sdcard/sandboxes/agent_branch_a"}"""
        harness.invokeSubagent("parent_456", json)

        val task = harness.tasksFlow.value.first()
        assertEquals("/sdcard/sandboxes/agent_branch_a", task.workspace)
    }

    @Test
    fun testF21_TaskCancellation_ManageSubagentsKillAction() = testScope.runTest {
        val json = """{"typeName": "research", "prompt": "Long running analysis", "runAsTask": false}"""
        harness.invokeSubagent("parent_789", json)

        val task = harness.tasksFlow.value.first()
        assertTrue(task.isRunning)

        val killResult = harness.manageSubagents("parent_789", "kill", listOf(task.conversationId))
        assertTrue(killResult.contains("Terminated 1 subagents"))

        val updatedTask = harness.getTask(task.id)!!
        assertEquals(SubagentStatus.CANCELLED, updatedTask.status)
        assertFalse(updatedTask.isRunning)
    }

    @Test
    fun testF21_NestingDepthEnforcement_ExceedingLimitRejectsSpawn() = testScope.runTest {
        val json1 = """{"typeName": "research", "prompt": "Level 1", "runAsTask": false}"""
        harness.invokeSubagent("root_conv", json1)
        val l1Conv = harness.tasksFlow.value.first { it.parentConversationId == "root_conv" }.conversationId

        val json2 = """{"typeName": "research", "prompt": "Level 2", "runAsTask": false}"""
        harness.invokeSubagent(l1Conv, json2)
        val l2Conv = harness.tasksFlow.value.first { it.parentConversationId == l1Conv }.conversationId

        val json3 = """{"typeName": "research", "prompt": "Level 3", "runAsTask": false}"""
        harness.invokeSubagent(l2Conv, json3)
        val l3Conv = harness.tasksFlow.value.first { it.parentConversationId == l2Conv }.conversationId

        // Level 4 should exceed maxNestingDepth = 3
        val json4 = """{"typeName": "research", "prompt": "Level 4", "runAsTask": false}"""
        try {
            harness.invokeSubagent(l3Conv, json4)
            fail("Should throw IllegalStateException on exceeding nesting depth")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Maximum subagent nesting depth"))
        }
    }

    // ==========================================
    // Feature F22: Reactive Wakeup & Event Bus (>= 5 tests)
    // ==========================================

    @Test
    fun testF22_SubagentCompletion_EmitsWakeupEventOnEventBus() = testScope.runTest {
        val json = """{"typeName": "research", "prompt": "Analyze dataset"}"""
        harness.invokeSubagent("parent_conv_6", json)

        testScheduler.advanceUntilIdle()

        val event = harness.eventsFlow.first()
        assertTrue(event is WakeupEvent.SubagentFinished)
        val finished = event as WakeupEvent.SubagentFinished
        assertEquals("research", finished.typeName)
        assertEquals("parent_conv_6", finished.parentConversationId)
        assertEquals(SubagentStatus.COMPLETED, finished.status)
    }

    @Test
    fun testF22_SendMessage_DirectInterAgentDelivery() = testScope.runTest {
        val result = harness.sendMessage("subagent_1", "parent_conv_7", "Work item complete.")
        assertTrue(result.contains("Message delivered to parent_conv_7"))

        val msgs = harness.getMessages("parent_conv_7")
        assertEquals(1, msgs.size)
        assertTrue(msgs[0].contains("Work item complete"))
    }

    @Test
    fun testF22_SendMessage_BroadcastToChildren() = testScope.runTest {
        val json = """
            [
                {"typeName": "research", "prompt": "Task 1", "runAsTask": false},
                {"typeName": "DeepCoder", "prompt": "Task 2", "runAsTask": false}
            ]
        """.trimIndent()
        harness.invokeSubagent("boss_conv", json)

        val broadcastResult = harness.sendMessage("boss_conv", "@children", "Sync point reached")
        assertTrue(broadcastResult.contains("delivered to 2 child subagents"))

        val tasks = harness.tasksFlow.value
        for (task in tasks) {
            val msgs = harness.getMessages(task.conversationId)
            assertEquals(1, msgs.size)
            assertTrue(msgs[0].contains("Sync point reached"))
        }
    }

    @Test
    fun testF22_ReactiveWakeup_CarriesSubagentReportWithoutPolling() = testScope.runTest {
        val json = """{"typeName": "DeepCoder", "prompt": "Build microservice"}"""
        harness.invokeSubagent("lead_conv", json)
        testScheduler.advanceUntilIdle()

        val event = harness.eventsFlow.first() as WakeupEvent.SubagentFinished
        assertTrue(event.report.contains("DeepCoder"))
        assertTrue(event.report.contains("completed task"))
    }

    @Test
    fun testF22_ConcurrentInterAgentMessaging_ThreadSafeDelivery() = testScope.runTest {
        for (i in 1..10) {
            harness.sendMessage("worker_$i", "shared_target", "Ping $i")
        }
        val targetMsgs = harness.getMessages("shared_target")
        assertEquals(10, targetMsgs.size)
    }

    // ==========================================
    // Feature F23: TasksModalDialog & UI Feed Card (>= 5 tests)
    // ==========================================

    @Test
    fun testF23_TasksFlow_EmitsRealtimeUpdatesToUiSubscribers() = testScope.runTest {
        val json = """{"typeName": "research", "prompt": "Quick check", "runAsTask": false}"""
        harness.invokeSubagent("conv_ui_1", json)

        val activeList = harness.tasksFlow.value
        assertEquals(1, activeList.size)
        assertEquals("research", activeList[0].typeName)
        assertTrue(activeList[0].isRunning)
    }

    @Test
    fun testF23_TasksModal_DisplaysExecutionModeAndModel() = testScope.runTest {
        val json = """
            {
                "typeName": "DeepCoder",
                "prompt": "Refactor architecture",
                "model": "gemini-3.8-pro",
                "executionMode": "accept-edits",
                "runAsTask": false
            }
        """.trimIndent()
        harness.invokeSubagent("conv_ui_2", json)

        val task = harness.tasksFlow.value.first()
        assertEquals(ExecutionMode.ACCEPT_EDITS, task.executionMode)
        assertEquals("gemini-3.8-pro", task.model)
    }

    @Test
    fun testF23_TasksModal_ManualKillPreservesLogs() = testScope.runTest {
        val json = """{"typeName": "research", "prompt": "Heavy crawl", "runAsTask": false}"""
        harness.invokeSubagent("conv_ui_3", json)

        val task = harness.tasksFlow.value.first()
        harness.cancelSubagent(task.id)

        val updated = harness.tasksFlow.value.first()
        assertEquals(SubagentStatus.CANCELLED, updated.status)
        assertFalse(updated.isRunning)
        assertTrue(updated.logs.any { it.contains("Cancelled manually") })
    }

    @Test
    fun testF23_ManageSubagentsStatus_FormatsStateForDialog() = testScope.runTest {
        val json = """{"typeName": "research", "prompt": "Telemetry test", "runAsTask": false}"""
        harness.invokeSubagent("conv_ui_4", json)
        val task = harness.tasksFlow.value.first()

        val statusOutput = harness.manageSubagents("conv_ui_4", "status", listOf(task.id))
        assertTrue(statusOutput.contains("status=RUNNING"))
        assertTrue(statusOutput.contains("running=true"))
    }

    @Test
    fun testF23_ConcurrencyLimit_MaxConcurrentTasksSaturatedRejectsExcess() = testScope.runTest {
        for (i in 1..4) {
            val json = """{"typeName": "research", "prompt": "Task $i", "runAsTask": false}"""
            harness.invokeSubagent("conv_ui_5", json)
        }
        assertEquals(4, harness.tasksFlow.value.count { it.isRunning })

        val excessJson = """{"typeName": "research", "prompt": "Excess task", "runAsTask": false}"""
        try {
            harness.invokeSubagent("conv_ui_5", excessJson)
            fail("Should throw on exceeding maxConcurrentTasks = 4")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Max concurrent subagent limit reached"))
        }
    }
}
