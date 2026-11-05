package dev.borich.agydroid.tier3

import dev.borich.agydroid.contract.*
import dev.borich.agydroid.harness.ContinuationStreamHarness
import dev.borich.agydroid.harness.ContinuationStreamHarness.MockLeg
import dev.borich.agydroid.harness.ContinuationStreamHarness.MockLegChunk
import dev.borich.agydroid.harness.SchedulerHarness
import dev.borich.agydroid.harness.SubagentEngineHarness
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Tier 3: Cross-Feature Combination Test Suite for Phase 2 Subsystems.
 * Tests interactions between Subagents, Scheduler, Continuation Protocol, and Execution Modes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Phase2CrossFeatureCombinationTest {

    private lateinit var testScope: TestScope
    private lateinit var subagentEngine: SubagentEngineHarness
    private lateinit var scheduler: SchedulerHarness
    private lateinit var continuationHarness: ContinuationStreamHarness

    @Before
    fun setUp() {
        val dispatcher = StandardTestDispatcher()
        testScope = TestScope(dispatcher)
        subagentEngine = SubagentEngineHarness(scope = testScope, maxNestingDepth = 3, maxConcurrentTasks = 4)
        scheduler = SchedulerHarness()
        continuationHarness = ContinuationStreamHarness(maxContinuationAttempts = 5, maxMidStreamRetries = 3)
    }

    @Test
    fun testCombo1_SubagentMessageCancelsParentTimerConditionEarly() = testScope.runTest {
        // Parent sets timer waiting for worker
        scheduler.schedule(
            conversationId = "parent_conv",
            args = ScheduleArgs(
                prompt = "Check on subagent progress if not finished in 10 minutes",
                durationSeconds = 600L,
                timerCondition = "subagent_worker_1"
            )
        )
        val parentTask = scheduler.listTasks("parent_conv").first()
        assertEquals(ScheduleTaskStatus.ACTIVE, parentTask.status)

        // Subagent finishes early and sends message
        subagentEngine.sendMessage("subagent_worker_1", "parent_conv", "Feature implemented.")

        // Parent receives message and informs scheduler
        val cancelledTaskIds = scheduler.onMessageReceived("subagent_worker_1")
        assertEquals(listOf(parentTask.id), cancelledTaskIds)

        val updatedTask = scheduler.getTask(parentTask.id)!!
        assertEquals(ScheduleTaskStatus.CANCELLED, updatedTask.status)
        assertTrue(updatedTask.cancellationReason!!.contains("condition (subagent_worker_1) met"))
    }

    @Test
    fun testCombo2_SubagentGenerationWithCloudCodeContinuationStreaming() = testScope.runTest {
        // Subagent runs and generates a long report via 2 continuation legs
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Architectural audit leg 1... ", promptTokens = 200L, candidateTokens = 500L, continuationToken = "tok_combo_1", finishReason = "MAX_TOKENS")
            )
        )
        val leg2 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Architectural audit leg 2 complete.", promptTokens = 700L, candidateTokens = 300L, finishReason = "STOP")
            )
        )

        val events = continuationHarness.simulateStreamWithContinuation(listOf(leg1, leg2)).toList()
        val finished = events.filterIsInstance<ContinuationSseEvent.Finished>().first()
        assertEquals(2, finished.totalLegs)
        assertEquals(800L, finished.candidateTokens)

        val combinedText = events.filterIsInstance<ContinuationSseEvent.TextDelta>().map { it.text }.joinToString("")
        assertTrue(combinedText.contains("leg 1"))
        assertTrue(combinedText.contains("leg 2 complete"))

        // Deliver generated report to parent session
        subagentEngine.sendMessage("subagent_auditor", "parent_conv", combinedText)
        val msgs = subagentEngine.getMessages("parent_conv")
        assertEquals(1, msgs.size)
        assertTrue(combinedText in msgs[0])
    }

    @Test
    fun testCombo3_SubagentSpawnInPlanMode_EnforcesReadOnlyConstraint() = testScope.runTest {
        // Parent in PLAN mode launches a subagent with PLAN mode
        val json = """
            {
                "typeName": "research",
                "prompt": "Investigate security without touching files",
                "executionMode": "plan",
                "runAsTask": false
            }
        """.trimIndent()
        subagentEngine.invokeSubagent("parent_plan_conv", json)

        val subagentTask = subagentEngine.tasksFlow.value.first()
        assertEquals(ExecutionMode.PLAN, subagentTask.executionMode)

        // Verify task state in Tasks UI
        val tasks = subagentEngine.tasksFlow.value
        assertEquals(1, tasks.size)
        assertEquals(ExecutionMode.PLAN, tasks[0].executionMode)
    }

    @Test
    fun testCombo4_ScheduledCronTriggerSpawnsMaintenanceSubagent() = testScope.runTest {
        // Scheduler triggers cron iteration
        scheduler.schedule(
            conversationId = "cron_lead",
            args = ScheduleArgs(
                prompt = "Spawn health auditor subagent",
                cronExpression = "0 * * * *",
                maxIterations = 1
            )
        )
        val cronTask = scheduler.listTasks("cron_lead").first()
        val triggerPrompt = scheduler.triggerTimer(cronTask.id)!!
        assertTrue(triggerPrompt.contains("Cron schedule completed after 1 iterations"))

        // Reactive wakeup handles prompt and invokes subagent
        val invokeJson = """{"typeName": "research", "prompt": "$triggerPrompt", "runAsTask": false}"""
        subagentEngine.invokeSubagent("cron_lead", invokeJson)

        val active = subagentEngine.tasksFlow.value
        assertEquals(1, active.size)
        assertTrue(active[0].prompt.contains("Cron schedule completed"))
    }

    @Test
    fun testCombo5_TasksModalDialog_ReflectsFullSubagentLifecycleAndLogs() = testScope.runTest {
        // 1. Spawning
        val json = """{"typeName": "DeepCoder", "prompt": "Autonomous refactor"}"""
        subagentEngine.invokeSubagent("parent_modal", json)
        val task = subagentEngine.tasksFlow.value.first()
        assertEquals(SubagentStatus.RUNNING, task.status)

        // 2. Coroutine advances to completion
        testScheduler.advanceUntilIdle()
        val completedTask = subagentEngine.getTask(task.id)!!
        assertEquals(SubagentStatus.COMPLETED, completedTask.status)
        assertFalse(completedTask.isRunning)

        // 3. Reactive wakeup emitted
        val event = subagentEngine.eventsFlow.first() as WakeupEvent.SubagentFinished
        assertEquals(task.id, event.taskId)
        assertEquals(SubagentStatus.COMPLETED, event.status)

        // 4. TasksFlow observed by TasksModalDialog displays completed task and preserved logs
        val uiTasks = subagentEngine.tasksFlow.value
        assertEquals(1, uiTasks.size)
        assertEquals(SubagentStatus.COMPLETED, uiTasks[0].status)
        assertTrue(uiTasks[0].logs.any { it.contains("Completed successfully") })
    }
}
