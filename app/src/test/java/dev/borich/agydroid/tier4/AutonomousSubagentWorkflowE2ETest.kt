package dev.borich.agydroid.tier4

import dev.borich.agydroid.contract.*
import dev.borich.agydroid.harness.ContinuationStreamHarness
import dev.borich.agydroid.harness.ContinuationStreamHarness.MockLeg
import dev.borich.agydroid.harness.ContinuationStreamHarness.MockLegChunk
import dev.borich.agydroid.harness.SchedulerHarness
import dev.borich.agydroid.harness.SubagentEngineHarness
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Tier 4: Real-World Workload Scenario E2E Test.
 * Simulates a complete multi-agent autonomous engineering workflow:
 * - Parent session orchestration
 * - Dynamic subagent definition
 * - Background fallback timer scheduling with reactive cancellation
 * - Multi-agent parallel delegation (research + DeepCoder)
 * - CloudCode multi-leg continuation streaming with token accumulation
 * - Inter-agent message routing and reactive wakeup
 * - TasksModalDialog state tracking and audit log verification
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutonomousSubagentWorkflowE2ETest {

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
    fun testCompleteMultiAgentEngineeringWorkflow_E2E() = testScope.runTest {
        val parentConvId = "parent_lead_session"

        // Step 1: Define a specialized custom subagent
        val defResult = subagentEngine.defineSubagent(
            name = "security_sentinel",
            description = "Specialist in analyzing authentication and crypto routines",
            prompt = "You are a specialized security sentinel agent.",
            toolGroups = listOf("read", "shell")
        )
        assertTrue(defResult.contains("Defined custom subagent 'security_sentinel'"))

        // Step 2: Schedule a fallback safety timer with TimerCondition set to 'any'
        val schedOutput = scheduler.schedule(
            conversationId = parentConvId,
            args = ScheduleArgs(
                prompt = "Check if subagent tasks are stalled",
                durationSeconds = 600L,
                timerCondition = "any"
            )
        )
        assertTrue(schedOutput.contains("Scheduled timer for 600s"))
        val scheduledTimer = scheduler.listTasks(parentConvId).first()
        assertEquals(ScheduleTaskStatus.ACTIVE, scheduledTimer.status)

        // Step 3: Spawn two subagents concurrently (research + DeepCoder)
        val spawnJson = """
            [
                {
                    "typeName": "research",
                    "role": "vulnerability_analyst",
                    "prompt": "Survey CVEs in native crypto binary",
                    "workspace": "inherit"
                },
                {
                    "typeName": "DeepCoder",
                    "role": "remediation_engineer",
                    "prompt": "Implement fix for identified buffer boundaries",
                    "model": "gemini-3.8-pro",
                    "executionMode": "auto"
                }
            ]
        """.trimIndent()
        val spawnResult = subagentEngine.invokeSubagent(parentConvId, spawnJson)
        assertTrue(spawnResult.contains("Launched research"))
        assertTrue(spawnResult.contains("Launched DeepCoder"))

        val activeTasks = subagentEngine.tasksFlow.value
        assertEquals(2, activeTasks.size)
        val researchTask = activeTasks.first { it.typeName == "research" }
        val coderTask = activeTasks.first { it.typeName == "DeepCoder" }

        // Step 4: Research subagent performs deep audit via CloudCode multi-leg continuation streaming
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "[Audit Part 1: Buffer checks pass] ", promptTokens = 500L, candidateTokens = 1200L, continuationToken = "tok_e2e_1", finishReason = "MAX_TOKENS")
            )
        )
        val leg2 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "[Audit Part 2: Sanitizer added. Fix verified.]", promptTokens = 1700L, candidateTokens = 800L, finishReason = "STOP")
            )
        )

        val streamEvents = continuationHarness.simulateStreamWithContinuation(listOf(leg1, leg2)).toList()
        val finishedStream = streamEvents.filterIsInstance<ContinuationSseEvent.Finished>().first()
        assertEquals(2, finishedStream.totalLegs)
        assertEquals("STOP", finishedStream.finishReason)
        assertEquals(2000L, finishedStream.candidateTokens)

        val fullReport = streamEvents.filterIsInstance<ContinuationSseEvent.TextDelta>().map { it.text }.joinToString("")
        assertTrue(fullReport.contains("Buffer checks pass"))
        assertTrue(fullReport.contains("Sanitizer added"))

        // Step 5: Research subagent sends findings to parent session
        subagentEngine.sendMessage(researchTask.conversationId, parentConvId, fullReport)

        // Step 6: Parent receives message, triggers early cancellation of fallback timer
        val cancelled = scheduler.onMessageReceived(researchTask.conversationId)
        assertEquals(listOf(scheduledTimer.id), cancelled)
        assertEquals(ScheduleTaskStatus.CANCELLED, scheduler.getTask(scheduledTimer.id)!!.status)

        // Step 7: Advance coroutines so background tasks complete
        testScheduler.advanceUntilIdle()

        // Step 8: Verify TasksModalDialog UI state
        val finalTasks = subagentEngine.tasksFlow.value
        assertEquals(2, finalTasks.size)
        assertTrue("All tasks should be completed", finalTasks.all { it.status == SubagentStatus.COMPLETED })
        assertTrue("No tasks should be running", finalTasks.none { it.isRunning })

        // Check logs for each task
        val rLogs = subagentEngine.getTask(researchTask.id)!!.logs
        val cLogs = subagentEngine.getTask(coderTask.id)!!.logs
        assertTrue(rLogs.any { it.contains("Completed successfully") })
        assertTrue(cLogs.any { it.contains("Completed successfully") })

        // Verify parent mailbox has research report
        val parentInbox = subagentEngine.getMessages(parentConvId)
        assertEquals(1, parentInbox.size)
        assertTrue(parentInbox[0].contains("Sanitizer added. Fix verified."))
    }
}
