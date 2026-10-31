package dev.borich.agydroid.tier3

import com.google.gson.JsonObject
import dev.borich.agydroid.contract.ExecutionMode
import dev.borich.agydroid.contract.SlashCommandRegistry
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.InMemoryToolApprovalGate
import dev.borich.agydroid.harness.NativeMobileMcpServer
import dev.borich.agydroid.harness.SlashCommandOutcome
import dev.borich.agydroid.harness.StandardCompactionEngine
import dev.borich.agydroid.harness.ToolExecutionOutcome
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tier 3: Cross-Feature Combinations (slash command /plan with execution mode switch,
 * /usage during streaming, /compact during tool execution, accept-edits with MCP tool calls).
 */
class CrossFeatureCombinationTest {

    private lateinit var harness: AgentSessionHarness
    private val mockFs = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockFs.clear()
        mockFs["/sdcard/app.kt"] = "val version = 1"
        harness = AgentSessionHarness()
        harness.mcpManager.registerServer(NativeMobileMcpServer(mockFilesystem = mockFs))
    }

    @Test
    fun testSlashPlanSwitchesModeAndEnforcesReadonlyGuard() = runTest {
        // 1. Session starts in AUTO mode: writing is allowed
        assertEquals(ExecutionMode.AUTO, harness.executionMode)
        val writeArgs = JsonObject().apply {
            addProperty("path", "/sdcard/test1.txt")
            addProperty("content", "Autonomous content")
        }
        val out1 = harness.executeTool("write_file", writeArgs)
        assertTrue(out1 is ToolExecutionOutcome.Success)
        assertEquals("Autonomous content", mockFs["/sdcard/test1.txt"])

        // 2. User invokes /plan slash command
        val outcome = harness.processSlashInput("/plan")
        assertTrue(outcome is SlashCommandOutcome.InstantExecuted)
        assertEquals(ExecutionMode.PLAN, harness.executionMode)

        // 3. Subsequent write tool is blocked by ModeEnforcer
        val writeBlockedArgs = JsonObject().apply {
            addProperty("path", "/sdcard/test2.txt")
            addProperty("content", "Plan content")
        }
        val out2 = harness.executeTool("write_file", writeBlockedArgs)
        assertTrue(out2 is ToolExecutionOutcome.BlockedByPolicy)
        assertFalse(mockFs.containsKey("/sdcard/test2.txt"))

        // 4. Read-only tool remains functional in PLAN mode
        val readArgs = JsonObject().apply {
            addProperty("path", "/sdcard/app.kt")
        }
        val outRead = harness.executeTool("read_file", readArgs)
        assertTrue(outRead is ToolExecutionOutcome.Success)
        assertEquals("val version = 1", (outRead as ToolExecutionOutcome.Success).output)
    }

    @Test
    fun testUsageTelemetryExtractionDuringActiveStreaming() = runTest {
        // Multi-turn streaming accumulates tokens continuously
        harness.addTurnAndEvaluateCompaction(
            userPrompt = "Turn 1 prompt",
            assistantResponse = "Turn 1 response",
            addedPromptTokens = 120_000L,
            addedCandidateTokens = 30_000L
        )

        // User opens /usage modal mid-stream
        val slashOutcome = harness.processSlashInput("/usage")
        assertTrue(slashOutcome is SlashCommandOutcome.InstantExecuted)

        val telemetryMid = harness.getUsageTelemetry("active@account.com")
        assertEquals(120_000L, telemetryMid.promptTokens)
        assertEquals(30_000L, telemetryMid.candidateTokens)
        assertEquals(150_000L, telemetryMid.totalTokens)
        assertEquals(1, telemetryMid.turnCount)

        // Second turn continues accumulating tokens seamlessly
        harness.addTurnAndEvaluateCompaction(
            userPrompt = "Turn 2 prompt",
            assistantResponse = "Turn 2 response",
            addedPromptTokens = 150_000L,
            addedCandidateTokens = 40_000L
        )

        val telemetryEnd = harness.getUsageTelemetry("active@account.com")
        assertEquals(270_000L, telemetryEnd.promptTokens)
        assertEquals(70_000L, telemetryEnd.candidateTokens)
        assertEquals(340_000L, telemetryEnd.totalTokens)
        assertEquals(2, telemetryEnd.turnCount)
    }

    @Test
    fun testCompactDuringActiveToolExecution() = runTest {
        // Simulate turns with tool execution results
        for (i in 1..6) {
            val toolCall = ToolCallInfo(
                name = "read_file",
                arguments = "{\"path\": \"/sdcard/app.kt\"}",
                output = "val version = $i",
                status = ToolStatus.COMPLETED
            )
            harness.messages.add(ChatMessage(role = MessageRole.USER, content = "User prompt $i"))
            harness.messages.add(
                ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = "Assistant response $i",
                    toolCalls = listOf(toolCall)
                )
            )
        }
        assertEquals(12, harness.messages.size)

        // Force compaction
        val compactionResult = harness.compactionEngine.forceCompact(harness.conversationId, harness.messages)
        assertTrue(compactionResult.compacted)
        assertNotNull(compactionResult.summary)
        assertTrue(compactionResult.summary!!.contains("<summary>"))
        // Keeps targetKeepTurns (4) + 1 summary turn
        assertEquals(5, compactionResult.remainingTurnCount)
    }

    @Test
    fun testAcceptEditsWithMcpToolsRequiresApprovalBeforeDispatch() = runTest {
        harness.executionMode = ExecutionMode.ACCEPT_EDITS

        val targetPath = "/sdcard/config.json"
        val newContent = "{\"theme\": \"dark\"}"
        val writeArgs = JsonObject().apply {
            addProperty("path", targetPath)
            addProperty("content", newContent)
        }

        val toolJob = async {
            harness.executeTool("write_file", writeArgs)
        }

        delay(40)
        // Gate is paused
        assertEquals(1, harness.approvalGate.getPendingCount())
        assertFalse("Target file must not be modified before user approval", mockFs.containsKey(targetPath))

        // Extract call ID and approve
        val pendingId = harness.approvalGate.getFirstPendingCallId()
        assertNotNull("Pending call ID should be present", pendingId)
        harness.approvalGate.approve(pendingId!!)

        val outcome = toolJob.await()
        assertTrue(outcome is ToolExecutionOutcome.Success)
        assertEquals(newContent, mockFs[targetPath])
        assertEquals(0, harness.approvalGate.getPendingCount())
    }

    @Test
    fun testModeSwitchFromPlanToAutoUnblocksPendingOperations() = runTest {
        harness.executionMode = ExecutionMode.PLAN
        val writeArgs = JsonObject().apply {
            addProperty("path", "/sdcard/schema.sql")
            addProperty("content", "CREATE TABLE users (id INT);")
        }

        // Blocked in PLAN
        val outPlan = harness.executeTool("write_file", writeArgs)
        assertTrue(outPlan is ToolExecutionOutcome.BlockedByPolicy)
        assertFalse(mockFs.containsKey("/sdcard/schema.sql"))

        // Switch to AUTO mode
        harness.executionMode = ExecutionMode.AUTO
        val outAuto = harness.executeTool("write_file", writeArgs)
        assertTrue(outAuto is ToolExecutionOutcome.Success)
        assertTrue(mockFs.containsKey("/sdcard/schema.sql"))
    }
}
