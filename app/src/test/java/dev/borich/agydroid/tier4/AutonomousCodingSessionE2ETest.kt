package dev.borich.agydroid.tier4

import com.google.gson.JsonObject
import dev.borich.agydroid.contract.ExecutionMode
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.InMemoryToolApprovalGate
import dev.borich.agydroid.harness.NativeMobileMcpServer
import dev.borich.agydroid.harness.SlashCommandOutcome
import dev.borich.agydroid.harness.ToolExecutionOutcome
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
 * Tier 4: Real-World Scenarios — Full Multi-Turn Autonomous Coding Session E2E
 * (autonomous objective, tool approvals, slash command monitoring, background compaction).
 */
class AutonomousCodingSessionE2ETest {

    private lateinit var harness: AgentSessionHarness
    private val mockFs = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockFs.clear()
        mockFs["/data/project/Storage.kt"] = "// Legacy storage implementation\nclass Storage {\n    fun save() {}\n}"
        harness = AgentSessionHarness()
        harness.mcpManager.registerServer(NativeMobileMcpServer(mockFilesystem = mockFs))
    }

    @Test
    fun testFullAutonomousCodingSessionWithToolApprovalAndCompaction() = runTest {
        // --- Step 1: User launches autonomous goal with /goal ---
        val goalOutcome = harness.processSlashInput("/goal Refactor native storage to Room")
        assertTrue(goalOutcome is SlashCommandOutcome.ParameterPopulated)
        assertEquals("/goal Refactor native storage to Room", (goalOutcome as SlashCommandOutcome.ParameterPopulated).populatedText)

        // Session starts in PLAN mode for architectural analysis
        harness.executionMode = ExecutionMode.PLAN
        assertEquals(ExecutionMode.PLAN, harness.executionMode)

        // Model inspects existing code with read_file (allowed in PLAN mode)
        val readArgs = JsonObject().apply { addProperty("path", "/data/project/Storage.kt") }
        val readOutcome = harness.executeTool("read_file", readArgs)
        assertTrue(readOutcome is ToolExecutionOutcome.Success)
        val readSuccess = readOutcome as ToolExecutionOutcome.Success
        assertTrue(readSuccess.output.contains("Legacy storage"))

        // Record Turn 1 (Plan & Architecture)
        harness.addTurnAndEvaluateCompaction(
            userPrompt = "Refactor native storage to Room database",
            assistantResponse = "Architecture Plan: 1. Create RoomEntity. 2. Implement RoomDao. 3. Swap Storage calls.",
            addedPromptTokens = 50_000L,
            addedCandidateTokens = 15_000L,
            toolCalls = listOf(
                ToolCallInfo(
                    name = "read_file",
                    arguments = readArgs.toString(),
                    output = readSuccess.output,
                    status = ToolStatus.COMPLETED
                )
            )
        )
        assertEquals(1, harness.turnCount)
        assertEquals(65_000L, harness.totalTokens)

        // --- Step 2: User approves plan and transitions to ACCEPT_EDITS ---
        harness.executionMode = ExecutionMode.ACCEPT_EDITS
        assertEquals(ExecutionMode.ACCEPT_EDITS, harness.executionMode)

        // Turn 2: Agent issues write_file to create RoomStorage.kt
        val newStoragePath = "/data/project/RoomStorage.kt"
        val newStorageContent = "@Entity\ndata class RoomStorage(val id: Int)"
        val writeArgs = JsonObject().apply {
            addProperty("path", newStoragePath)
            addProperty("content", newStorageContent)
        }

        val writeJob = async {
            harness.executeTool("write_file", writeArgs)
        }

        delay(40)
        // Verify gate paused execution before touching filesystem
        assertEquals(1, harness.approvalGate.getPendingCount())
        assertFalse(mockFs.containsKey(newStoragePath))

        // User clicks "Approve" button
        val pendingId = harness.approvalGate.getFirstPendingCallId()
        assertNotNull("Pending call ID should be present", pendingId)
        harness.approvalGate.approve(pendingId!!)

        val writeOutcome = writeJob.await()
        assertTrue(writeOutcome is ToolExecutionOutcome.Success)
        assertTrue(mockFs.containsKey(newStoragePath))
        assertEquals(newStorageContent, mockFs[newStoragePath])

        // Record Turn 2
        harness.addTurnAndEvaluateCompaction(
            userPrompt = "Proceed with Room entity implementation",
            assistantResponse = "Created RoomStorage.kt successfully.",
            addedPromptTokens = 80_000L,
            addedCandidateTokens = 25_000L,
            toolCalls = listOf(
                ToolCallInfo(
                    name = "write_file",
                    arguments = writeArgs.toString(),
                    output = (writeOutcome as ToolExecutionOutcome.Success).output,
                    status = ToolStatus.COMPLETED
                )
            )
        )
        assertEquals(2, harness.turnCount)
        assertEquals(170_000L, harness.totalTokens)

        // --- Step 3: Subsequent turns with heavy context accumulation ---
        // Turn 3
        harness.addTurnAndEvaluateCompaction(
            userPrompt = "Implement DAO interfaces and queries",
            assistantResponse = "Created DAO interface with insert and query methods.",
            addedPromptTokens = 150_000L,
            addedCandidateTokens = 40_000L
        )

        // Turn 4
        harness.addTurnAndEvaluateCompaction(
            userPrompt = "Run unit tests and verification build",
            assistantResponse = "Ran compilation check: 0 errors.",
            addedPromptTokens = 180_000L,
            addedCandidateTokens = 50_000L
        )

        // Turn 5: Large context turn pushing total tokens above 750,000 threshold
        val compactionResult = harness.addTurnAndEvaluateCompaction(
            userPrompt = "Verify integration with agent session repository and generate migration",
            assistantResponse = "Room migration verified and integrated.",
            addedPromptTokens = 200_000L,
            addedCandidateTokens = 40_000L
        )

        // --- Step 4: Verify Automated Background Compaction Triggered ---
        assertTrue("Compaction must trigger when tokens exceed 750,000", compactionResult.compacted)
        val summary = compactionResult.summary
        assertNotNull(summary)
        assertTrue(summary!!.contains("<summary>"))
        assertTrue(summary.contains("historical turns"))
        // Check that active token count was compressed
        assertTrue(harness.totalTokens < 750_000L)

        // Verify message list structure: System summary message + retained turns
        val firstMessage = harness.messages.first()
        assertEquals(MessageRole.SYSTEM, firstMessage.role)
        assertTrue(firstMessage.content.startsWith("<summary>"))
        // Keeps targetKeepTurns (4) + 1 summary turn
        assertEquals(5, harness.messages.size)

        // --- Step 5: User verifies live telemetry via /usage ---
        val usageOutcome = harness.processSlashInput("/usage")
        assertTrue(usageOutcome is SlashCommandOutcome.InstantExecuted)

        val telemetry = harness.getUsageTelemetry("lead-dev@antigravity.corp")
        assertEquals("lead-dev@antigravity.corp", telemetry.activeAccount)
        assertEquals(5, telemetry.turnCount)
        assertTrue(telemetry.totalTokens < 750_000L)
        assertTrue(telemetry.contextUtilizationRatio < 0.75f)

        // --- Step 6: Session concludes with completed state ---
        val finalMessage = harness.messages.last()
        assertNotNull(finalMessage.content)
    }
}
