package dev.borich.agydroid.challenger

import com.google.gson.JsonObject
import dev.borich.agydroid.daemon.AgyCloudCodeClient
import dev.borich.agydroid.daemon.DefaultToolApprovalGate
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.daemon.ToolApprovalGate
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.StreamOutputEnvelope
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.viewmodel.ChatUiState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/**
 * Empirical Adversarial Test Suite for M2-2:
 * Stress-testing Accept-Edits Mode and ToolApprovalGate:
 * 1. Coroutine suspension: engine genuinely pauses before executeTool() until user approval or rejection.
 * 2. Rejection flow: rejecting tool stops execution, marks status REJECTED, and returns rejection message to LLM.
 * 3. Double approval/rejection race conditions and idempotency.
 * 4. Concurrent tool calls awaiting approval independently.
 * 5. Session clearing / cancellation during pending approval: clear() safely completes pending deferreds with false without deadlocks.
 * 6. Mode transitions: switching from PLAN to AUTO or ACCEPT_EDITS during session.
 */
class ToolApprovalGateAdversarialTest {

    private lateinit var gate: DefaultToolApprovalGate

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0

        gate = DefaultToolApprovalGate()
    }

    @After
    fun tearDown() {
        gate.clear()
        unmockkAll()
    }

    // =========================================================================
    // 1. Coroutine Suspension & Timing Verification
    // =========================================================================

    @Test
    fun testAwaitApprovalSuspendsUntilApprove() = runTest {
        val callId = "call-suspend-approve-1"
        val toolName = "write_file"
        val args = "{\"path\": \"/sdcard/test.txt\", \"content\": \"hello\"}"

        val deferredResult = async {
            gate.awaitApproval(callId, toolName, args)
        }

        // Allow coroutine to reach suspension
        delay(50)
        assertEquals(1, gate.getPendingCount())
        assertFalse("Job must still be active and suspended waiting for approval", deferredResult.isCompleted)

        // Simulate user clicking "Подтвердить"
        gate.approve(callId)

        val outcome = deferredResult.await()
        assertTrue("Outcome must be true when approved", outcome)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testAwaitApprovalSuspendsUntilReject() = runTest {
        val callId = "call-suspend-reject-1"
        val toolName = "run_command"
        val args = "{\"command\": \"reboot\"}"

        val deferredResult = async {
            gate.awaitApproval(callId, toolName, args)
        }

        delay(50)
        assertEquals(1, gate.getPendingCount())
        assertFalse("Job must still be active and suspended waiting for rejection", deferredResult.isCompleted)

        // Simulate user clicking "Отклонить"
        gate.reject(callId)

        val outcome = deferredResult.await()
        assertFalse("Outcome must be false when rejected", outcome)
        assertEquals(0, gate.getPendingCount())
    }

    // =========================================================================
    // 2. Idempotency & Repeat Calls
    // =========================================================================

    @Test
    fun testDoubleApproveIdempotent() = runTest {
        val callId = "call-double-approve"
        val deferredResult = async {
            gate.awaitApproval(callId, "tool", "{}")
        }

        delay(30)
        assertEquals(1, gate.getPendingCount())

        // Approve twice
        gate.approve(callId)
        gate.approve(callId)

        val outcome = deferredResult.await()
        assertTrue(outcome)
        assertEquals(0, gate.getPendingCount())

        // Third approval after cleanup is also safe no-op
        gate.approve(callId)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testDoubleRejectIdempotent() = runTest {
        val callId = "call-double-reject"
        val deferredResult = async {
            gate.awaitApproval(callId, "tool", "{}")
        }

        delay(30)
        assertEquals(1, gate.getPendingCount())

        // Reject twice
        gate.reject(callId)
        gate.reject(callId)

        val outcome = deferredResult.await()
        assertFalse(outcome)
        assertEquals(0, gate.getPendingCount())

        gate.reject(callId)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testFirstResolutionWinsApproveThenReject() = runTest {
        val callId = "call-first-wins-approve"
        val deferredResult = async {
            gate.awaitApproval(callId, "tool", "{}")
        }

        delay(30)
        gate.approve(callId)
        gate.reject(callId) // Should be ignored because deferred is already completed

        val outcome = deferredResult.await()
        assertTrue("First resolution (approve) MUST win", outcome)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testFirstResolutionWinsRejectThenApprove() = runTest {
        val callId = "call-first-wins-reject"
        val deferredResult = async {
            gate.awaitApproval(callId, "tool", "{}")
        }

        delay(30)
        gate.reject(callId)
        gate.approve(callId) // Should be ignored because deferred is already completed

        val outcome = deferredResult.await()
        assertFalse("First resolution (reject) MUST win", outcome)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testApproveOrRejectUnknownCallIdIsSafeNoOp() {
        assertEquals(0, gate.getPendingCount())
        gate.approve("non-existent-uuid-1")
        gate.reject("non-existent-uuid-2")
        gate.approve("")
        gate.reject("")
        assertEquals(0, gate.getPendingCount())
    }

    // =========================================================================
    // 3. Concurrency & Stress Tests (Multiple Independent Tools)
    // =========================================================================

    @Test
    fun testConcurrentMultipleIndependentToolsAwaitingIndependently() = runTest {
        val count = 50
        val callIds = (1..count).map { "call-concurrent-$it" }

        val jobs = callIds.mapIndexed { index, id ->
            async {
                gate.awaitApproval(id, "tool_$index", "{\"index\": $index}")
            }
        }

        delay(50)
        assertEquals(count, gate.getPendingCount())

        // Concurrently resolve: even indices approved, odd indices rejected
        callIds.forEachIndexed { index, id ->
            if (index % 2 == 0) {
                gate.approve(id)
            } else {
                gate.reject(id)
            }
        }

        val results = jobs.awaitAll()
        assertEquals(count, results.size)
        results.forEachIndexed { index, outcome ->
            if (index % 2 == 0) {
                assertTrue("Tool $index should be approved", outcome)
            } else {
                assertFalse("Tool $index should be rejected", outcome)
            }
        }

        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testConcurrentDoubleResolutionRaceConditionOnSingleCall() = runTest {
        val callId = "race-single-call"
        val job = async {
            gate.awaitApproval(callId, "tool", "{}")
        }

        delay(30)
        assertEquals(1, gate.getPendingCount())

        // Launch 25 coroutines attempting to approve and 25 attempting to reject concurrently
        val resolutionJobs = (1..50).map { i ->
            async(Dispatchers.Default) {
                if (i % 2 == 0) {
                    gate.approve(callId)
                } else {
                    gate.reject(callId)
                }
            }
        }

        resolutionJobs.awaitAll()
        val outcome = job.await()
        // Outcome must be deterministic boolean (either true or false), never hanging or throwing
        assertNotNull(outcome)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testSelectiveResolutionDoesNotAffectOtherPendingCalls() = runTest {
        val idA = "call-selective-A"
        val idB = "call-selective-B"
        val idC = "call-selective-C"

        val jobA = async { gate.awaitApproval(idA, "toolA", "{}") }
        val jobB = async { gate.awaitApproval(idB, "toolB", "{}") }
        val jobC = async { gate.awaitApproval(idC, "toolC", "{}") }

        delay(30)
        assertEquals(3, gate.getPendingCount())

        // Only approve B
        gate.approve(idB)
        val resultB = jobB.await()
        assertTrue(resultB)

        // A and C must remain pending
        assertEquals(2, gate.getPendingCount())
        assertFalse(jobA.isCompleted)
        assertFalse(jobC.isCompleted)

        // Now reject A and approve C
        gate.reject(idA)
        gate.approve(idC)

        assertFalse(jobA.await())
        assertTrue(jobC.await())
        assertEquals(0, gate.getPendingCount())
    }

    // =========================================================================
    // 4. Cancellation & Clear Operations
    // =========================================================================

    @Test
    fun testClearCompletesAllPendingDeferredsWithFalse() = runTest {
        val count = 20
        val callIds = (1..count).map { "call-clear-$it" }

        val jobs = callIds.map { id ->
            async {
                gate.awaitApproval(id, "tool", "{}")
            }
        }

        delay(50)
        assertEquals(count, gate.getPendingCount())

        // Trigger session cancel / clear
        gate.clear()

        val results = jobs.awaitAll()
        assertEquals(count, results.size)
        // All pending approvals must complete with false (rejected/aborted)
        results.forEach { outcome ->
            assertFalse("All cleared approvals must resolve to false", outcome)
        }
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testClearOnEmptyGateDoesNotThrow() {
        assertEquals(0, gate.getPendingCount())
        gate.clear()
        gate.clear()
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testCoroutineJobCancellationCleansPendingCalls() = runTest {
        val callId = "call-external-cancel"
        val childJob = launch {
            gate.awaitApproval(callId, "tool", "{}")
        }

        delay(30)
        assertEquals(1, gate.getPendingCount())

        // Externally cancel the coroutine
        childJob.cancel()
        childJob.join()

        // The finally block in awaitApproval must have removed callId
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testClearDuringConcurrentApprovalsDoesNotDeadlock() = runTest {
        val count = 30
        val callIds = (1..count).map { "call-clear-race-$it" }

        val jobs = callIds.map { id ->
            async {
                gate.awaitApproval(id, "tool", "{}")
            }
        }

        delay(30)
        assertEquals(count, gate.getPendingCount())

        // Concurrently run clear() while other threads call approve()
        val clearJob = async(Dispatchers.Default) {
            delay(10)
            gate.clear()
        }
        val approveJobs = callIds.map { id ->
            async(Dispatchers.Default) {
                gate.approve(id)
            }
        }

        clearJob.await()
        approveJobs.awaitAll()

        val results = jobs.awaitAll()
        assertEquals(count, results.size)
        // Every job completed cleanly without deadlock
        assertEquals(0, gate.getPendingCount())
    }

    // =========================================================================
    // 5. Engine Stream Integration (NativeAgentEngine.streamPrompt)
    // =========================================================================

    @Test
    fun testStreamPromptAcceptEditsModeEmitsAwaitingApprovalAndExecutesWhenApproved() = runBlocking(Dispatchers.Default) {
        val mockClient = mockk<AgyCloudCodeClient>()
        val toolCallId = "sse-call-1"
        val toolArgs = "{\"path\": \"/sdcard/approved.txt\", \"content\": \"approved content\"}"

        var turn = 0
        every {
            mockClient.streamGenerateContent(
                model = any(),
                contents = any(),
                tools = any(),
                systemInstruction = any()
            )
        } answers {
            turn++
            if (turn == 1) {
                flow {
                    emit(
                        AgyCloudCodeClient.SseEvent.ToolCall(
                            name = "write_file",
                            argsJson = toolArgs,
                            id = toolCallId
                        )
                    )
                    emit(
                        AgyCloudCodeClient.SseEvent.Finished(
                            finishReason = "STOP",
                            promptTokens = 100,
                            candidateTokens = 50
                        )
                    )
                }
            } else {
                flow {
                    emit(AgyCloudCodeClient.SseEvent.TextDelta("Operation finished."))
                    emit(
                        AgyCloudCodeClient.SseEvent.Finished(
                            finishReason = "STOP",
                            promptTokens = 150,
                            candidateTokens = 20
                        )
                    )
                }
            }
        }

        val engine = NativeAgentEngine(client = mockClient)
        val envelopes = java.util.Collections.synchronizedList(mutableListOf<StreamOutputEnvelope>())

        val streamJob = launch {
            engine.streamPrompt(
                prompt = "Write approved file",
                executionMode = ExecutionMode.ACCEPT_EDITS,
                approvalGate = gate
            ).collect { env ->
                envelopes.add(env)
            }
        }

        // Wait until engine pauses on gate
        var waited = 0
        while (gate.getPendingCount() == 0 && waited < 2000) {
            delay(20)
            waited += 20
        }
        assertEquals(1, gate.getPendingCount())

        // Check that step_update with state="AWAITING_APPROVAL" was emitted
        val awaitingStep = envelopes.mapNotNull { it.stepUpdate }.find { it.state == "AWAITING_APPROVAL" }
        assertNotNull("Must emit AWAITING_APPROVAL step update", awaitingStep)
        assertEquals(toolCallId, awaitingStep!!.toolCallId)
        assertEquals("write_file", awaitingStep.toolName)

        // Approve tool
        gate.approve(toolCallId)

        streamJob.join()

        // Check that tool was executed and step_update with state="DONE" was emitted
        val doneStep = envelopes.mapNotNull { it.stepUpdate }.find { it.state == "DONE" }
        assertNotNull("Must emit DONE step update after approval", doneStep)
        assertEquals(toolCallId, doneStep!!.toolCallId)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testStreamPromptAcceptEditsModeRejectionHaltsExecutionAndReportsRejection() = runBlocking(Dispatchers.Default) {
        val mockClient = mockk<AgyCloudCodeClient>()
        val toolCallId = "sse-call-reject-1"
        val toolArgs = "{\"command\": \"rm -rf /data\"}"

        var turn = 0
        every {
            mockClient.streamGenerateContent(
                model = any(),
                contents = any(),
                tools = any(),
                systemInstruction = any()
            )
        } answers {
            turn++
            if (turn == 1) {
                flow {
                    emit(
                        AgyCloudCodeClient.SseEvent.ToolCall(
                            name = "run_command",
                            argsJson = toolArgs,
                            id = toolCallId
                        )
                    )
                    emit(
                        AgyCloudCodeClient.SseEvent.Finished(
                            finishReason = "STOP",
                            promptTokens = 120,
                            candidateTokens = 60
                        )
                    )
                }
            } else {
                flow {
                    emit(AgyCloudCodeClient.SseEvent.TextDelta("Understood rejection."))
                    emit(
                        AgyCloudCodeClient.SseEvent.Finished(
                            finishReason = "STOP",
                            promptTokens = 140,
                            candidateTokens = 30
                        )
                    )
                }
            }
        }

        val engine = NativeAgentEngine(client = mockClient)
        val envelopes = java.util.Collections.synchronizedList(mutableListOf<StreamOutputEnvelope>())

        val streamJob = launch {
            engine.streamPrompt(
                prompt = "Destructive command",
                executionMode = ExecutionMode.ACCEPT_EDITS,
                approvalGate = gate
            ).collect { env ->
                envelopes.add(env)
            }
        }

        var waited = 0
        while (gate.getPendingCount() == 0 && waited < 2000) {
            delay(20)
            waited += 20
        }
        assertEquals(1, gate.getPendingCount())

        // Reject tool call
        gate.reject(toolCallId)

        streamJob.join()

        // Verify that step_update with state="REJECTED" was emitted
        val rejectedStep = envelopes.mapNotNull { it.stepUpdate }.find { it.state == "REJECTED" }
        assertNotNull("Must emit REJECTED step update after rejection", rejectedStep)
        assertEquals(toolCallId, rejectedStep!!.toolCallId)
        assertEquals(NativeAgentEngine.USER_REJECTED_MESSAGE, rejectedStep.toolOutput)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testStreamPromptAcceptEditsModeWithNullGateFallsBackGracefully() = runTest {
        val mockClient = mockk<AgyCloudCodeClient>()
        val toolCallId = "sse-call-nullgate"
        val toolArgs = "{\"path\": \"/sdcard/test.txt\"}"

        every {
            mockClient.streamGenerateContent(
                model = any(),
                contents = any(),
                tools = any(),
                systemInstruction = any()
            )
        } returnsMany listOf(
            flow {
                emit(
                    AgyCloudCodeClient.SseEvent.ToolCall(
                        name = "read_file",
                        argsJson = toolArgs,
                        id = toolCallId
                    )
                )
                emit(
                    AgyCloudCodeClient.SseEvent.Finished(
                        finishReason = "STOP",
                        promptTokens = 50,
                        candidateTokens = 20
                    )
                )
            },
            flow {
                emit(AgyCloudCodeClient.SseEvent.TextDelta("Done"))
                emit(
                    AgyCloudCodeClient.SseEvent.Finished(
                        finishReason = "STOP",
                        promptTokens = 60,
                        candidateTokens = 10
                    )
                )
            }
        )

        val engine = NativeAgentEngine(client = mockClient)
        // Pass null approvalGate in ACCEPT_EDITS mode
        val envelopes = engine.streamPrompt(
            prompt = "Read file with null gate",
            executionMode = ExecutionMode.ACCEPT_EDITS,
            approvalGate = null
        ).toList()

        // Must execute directly without hanging
        val doneStep = envelopes.mapNotNull { it.stepUpdate }.find { it.state == "DONE" }
        assertNotNull("Must execute tool and emit DONE step even if approvalGate is null", doneStep)
    }

    @Test
    fun testStreamPromptAutoModeDoesNotUseApprovalGate() = runTest {
        val mockClient = mockk<AgyCloudCodeClient>()
        val toolCallId = "sse-call-auto"
        val toolArgs = "{\"path\": \"/sdcard/test.txt\"}"

        every {
            mockClient.streamGenerateContent(
                model = any(),
                contents = any(),
                tools = any(),
                systemInstruction = any()
            )
        } returnsMany listOf(
            flow {
                emit(
                    AgyCloudCodeClient.SseEvent.ToolCall(
                        name = "read_file",
                        argsJson = toolArgs,
                        id = toolCallId
                    )
                )
                emit(
                    AgyCloudCodeClient.SseEvent.Finished(
                        finishReason = "STOP",
                        promptTokens = 50,
                        candidateTokens = 20
                    )
                )
            },
            flow {
                emit(AgyCloudCodeClient.SseEvent.TextDelta("Done"))
                emit(
                    AgyCloudCodeClient.SseEvent.Finished(
                        finishReason = "STOP",
                        promptTokens = 60,
                        candidateTokens = 10
                    )
                )
            }
        )

        val engine = NativeAgentEngine(client = mockClient)
        // In AUTO mode, even with approvalGate provided, gate is NOT paused
        val envelopes = engine.streamPrompt(
            prompt = "Read file in auto mode",
            executionMode = ExecutionMode.AUTO,
            approvalGate = gate
        ).toList()

        assertEquals(0, gate.getPendingCount())
        val doneStep = envelopes.mapNotNull { it.stepUpdate }.find { it.state == "DONE" }
        assertNotNull("Must complete tool immediately in AUTO mode", doneStep)
    }

    @Test
    fun testStreamPromptPlanModeBlocksWriteToolsDirectlyWithoutGate() = runTest {
        val mockClient = mockk<AgyCloudCodeClient>()
        val toolCallId = "sse-call-plan"
        val toolArgs = "{\"path\": \"/sdcard/test.txt\", \"content\": \"forbidden\"}"

        every {
            mockClient.streamGenerateContent(
                model = any(),
                contents = any(),
                tools = any(),
                systemInstruction = any()
            )
        } returns flow {
            emit(
                AgyCloudCodeClient.SseEvent.ToolCall(
                    name = "write_file",
                    argsJson = toolArgs,
                    id = toolCallId
                )
            )
            emit(
                AgyCloudCodeClient.SseEvent.Finished(
                    finishReason = "STOP",
                    promptTokens = 50,
                    candidateTokens = 20
                )
            )
        }

        val engine = NativeAgentEngine(client = mockClient)
        val envelopes = engine.streamPrompt(
            prompt = "Write in plan mode",
            executionMode = ExecutionMode.PLAN,
            approvalGate = gate
        ).toList()

        assertEquals(0, gate.getPendingCount())
        val doneStep = envelopes.mapNotNull { it.stepUpdate }.find { it.stepType == "tool_call" && it.state == "DONE" }
        assertNotNull(doneStep)
        assertEquals(NativeAgentEngine.PLAN_BLOCKED_MESSAGE, doneStep!!.toolOutput)
    }

    // =========================================================================
    // 6. UI & State Transition Stress Tests
    // =========================================================================

    @Test
    fun testToolStatusTransitionsInUiState() {
        val initialTool = ToolCallInfo(
            id = "tool-ui-1",
            name = "write_file",
            arguments = "{\"path\": \"test.txt\"}",
            status = ToolStatus.AWAITING_APPROVAL
        )

        val msg = ChatMessage(
            role = MessageRole.ASSISTANT,
            content = "I will edit the file.",
            toolCalls = listOf(initialTool)
        )

        var state = ChatUiState(
            executionMode = ExecutionMode.ACCEPT_EDITS,
            messages = listOf(msg)
        )

        // 1. Simulate approveToolCall logic: status -> RUNNING
        val approvedMessages = state.messages.map { m ->
            val updated = m.toolCalls.map { tc ->
                if (tc.id == "tool-ui-1") tc.copy(status = ToolStatus.RUNNING) else tc
            }
            m.copy(toolCalls = updated)
        }
        state = state.copy(messages = approvedMessages)

        assertEquals(ToolStatus.RUNNING, state.messages.first().toolCalls.first().status)

        // 2. Simulate rejectToolCall logic: status -> REJECTED
        val rejectedMessages = state.messages.map { m ->
            val updated = m.toolCalls.map { tc ->
                if (tc.id == "tool-ui-1") tc.copy(status = ToolStatus.REJECTED, output = "Отклонено пользователем") else tc
            }
            m.copy(toolCalls = updated)
        }
        state = state.copy(messages = rejectedMessages)

        val finalTool = state.messages.first().toolCalls.first()
        assertEquals(ToolStatus.REJECTED, finalTool.status)
        assertEquals("Отклонено пользователем", finalTool.output)
    }

    @Test
    fun testModeTransitionsPreserveActiveState() {
        var state = ChatUiState(executionMode = ExecutionMode.AUTO)
        assertEquals(ExecutionMode.AUTO, state.executionMode)

        state = state.copy(executionMode = ExecutionMode.PLAN)
        assertEquals(ExecutionMode.PLAN, state.executionMode)
        assertEquals("PLAN", state.executionMode.badgeText)

        state = state.copy(executionMode = ExecutionMode.ACCEPT_EDITS)
        assertEquals(ExecutionMode.ACCEPT_EDITS, state.executionMode)
        assertEquals("EDIT", state.executionMode.badgeText)

        state = state.copy(executionMode = ExecutionMode.AUTO)
        assertEquals(ExecutionMode.AUTO, state.executionMode)
        assertEquals("AUTO", state.executionMode.badgeText)
    }
}
