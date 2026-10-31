package dev.borich.agydroid.tier2

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import dev.borich.agydroid.contract.ExecutionMode
import dev.borich.agydroid.contract.JsonRpcError
import dev.borich.agydroid.contract.JsonRpcRequest
import dev.borich.agydroid.contract.JsonRpcResponse
import dev.borich.agydroid.contract.ModeEnforcer
import dev.borich.agydroid.contract.SlashCommandRegistry
import dev.borich.agydroid.contract.TokenAccounting
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.InMemoryToolApprovalGate
import dev.borich.agydroid.harness.McpClientManager
import dev.borich.agydroid.harness.NativeMobileMcpServer
import dev.borich.agydroid.harness.SlashCommandOutcome
import dev.borich.agydroid.harness.StandardCompactionEngine
import dev.borich.agydroid.harness.ToolExecutionOutcome
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tier 2: Boundary & Corner Cases (empty/unknown commands, token threshold edge cases,
 * 1M ceiling, invalid MCP JSON-RPC, approval gate concurrency & idempotency).
 */
class BoundaryAndCornerCasesTest {

    private lateinit var registry: SlashCommandRegistry
    private lateinit var compactionEngine: StandardCompactionEngine
    private lateinit var approvalGate: InMemoryToolApprovalGate
    private lateinit var mcpManager: McpClientManager
    private val mockFs = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockFs.clear()
        registry = SlashCommandRegistry()
        compactionEngine = StandardCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        approvalGate = InMemoryToolApprovalGate()
        mcpManager = McpClientManager()
        mcpManager.registerServer(NativeMobileMcpServer(mockFilesystem = mockFs))
    }

    // --- Slash Command Boundary Cases ---

    @Test
    fun testSlashCommandEmptySlashReturnsAllSuggestions() {
        val matches = registry.match("/")
        assertEquals(5, matches.size)
    }

    @Test
    fun testSlashCommandWithLeadingAndTrailingWhitespace() {
        val matches = registry.match("   /usage   ")
        assertEquals(1, matches.size)
        assertEquals("/usage", matches[0].command)
    }

    @Test
    fun testSlashCommandUnknownCommandReturnsNullAndUnknownOutcome() {
        val match = registry.find("/nonexistent")
        assertNull(match)

        val harness = AgentSessionHarness(slashRegistry = registry)
        val outcome = harness.processSlashInput("/nonexistent arg1 arg2")
        assertTrue(outcome is SlashCommandOutcome.Unknown)
        assertEquals("/nonexistent arg1 arg2", (outcome as SlashCommandOutcome.Unknown).rawInput)
    }

    @Test
    fun testSlashCommandCaseInsensitivity() {
        val upperMatch = registry.find("/USAGE")
        assertNotNull(upperMatch)
        assertEquals("/usage", upperMatch!!.command)

        val mixedMatch = registry.find("/CoMpAcT")
        assertNotNull(mixedMatch)
        assertEquals("/compact", mixedMatch!!.command)
    }

    @Test
    fun testSlashCommandWithoutLeadingSlashReturnsEmptyMatches() {
        val noSlashMatches = registry.match("usage")
        assertTrue(noSlashMatches.isEmpty())
    }

    @Test
    fun testParametricGoalWithMultipleConsecutiveSpaces() {
        val harness = AgentSessionHarness(slashRegistry = registry)
        val outcome = harness.processSlashInput("/goal    refactor   database   layer")
        assertTrue(outcome is SlashCommandOutcome.ParameterPopulated)
        val populated = outcome as SlashCommandOutcome.ParameterPopulated
        assertEquals("/goal refactor   database   layer", populated.populatedText)
    }

    // --- Compaction Threshold Boundary Cases ---

    @Test
    fun testCompactionThresholdBoundary749999DoesNotTrigger() = runTest {
        val history = (1..10).map { i ->
            ChatMessage(role = MessageRole.USER, content = "Turn $i")
        }
        val result = compactionEngine.maybeCompact("conv-edge", 749_999L, history)
        assertFalse("Tokens at 749,999 must NOT trigger automated compaction", result.compacted)
        assertEquals(749_999L, result.tokensAfter)
    }

    @Test
    fun testCompactionThresholdBoundary750000Triggers() = runTest {
        val history = (1..10).map { i ->
            ChatMessage(role = MessageRole.USER, content = "Turn $i")
        }
        val result = compactionEngine.maybeCompact("conv-edge", 750_000L, history)
        assertTrue("Tokens at exactly 750,000 MUST trigger automated compaction", result.compacted)
        assertTrue(result.tokensAfter < 750_000L)
    }

    @Test
    fun testCompactionThreshold1MTokenCeilingHandling() {
        val maxAccounting = TokenAccounting(
            promptTokens = 900_000L,
            candidateTokens = 148_576L,
            totalTokens = 1_048_576L
        )
        assertEquals(100.0f, maxAccounting.utilizationPercent, 0.001f)
        assertTrue(maxAccounting.isThresholdReached)
    }

    @Test
    fun testCompactionShortHistoryLessThanOrEqualToFourTurnsNotPruned() = runTest {
        // When history has 4 or fewer turns, compaction should not prune them
        val shortHistory = listOf(
            ChatMessage(role = MessageRole.USER, content = "User turn 1"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Assistant turn 1"),
            ChatMessage(role = MessageRole.USER, content = "User turn 2"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Assistant turn 2")
        )
        val result = compactionEngine.maybeCompact("conv-short", 850_000L, shortHistory)
        assertFalse("History with <= targetKeepTurns turns must NOT be pruned", result.compacted)
        assertEquals(4, result.remainingTurnCount)
    }

    @Test
    fun testCompactionPruningBoundaryFiveTurnsPrunesOneTurn() = runTest {
        // 5 turns: 1 turn pruned to summary, 4 turns kept
        val fiveTurns = (1..5).map { i ->
            ChatMessage(role = MessageRole.USER, content = "Turn $i")
        }
        val result = compactionEngine.maybeCompact("conv-5", 760_000L, fiveTurns)
        assertTrue(result.compacted)
        assertEquals(5, result.remainingTurnCount) // 4 kept + 1 summary turn
        assertTrue(result.summary!!.contains("1 historical turns"))
    }

    // --- MCP Protocol & Execution Boundary Cases ---

    @Test
    fun testMcpMalformedJsonRpcHandling() {
        val gson = Gson()
        val malformedJson = "{ \"jsonrpc\": \"2.0\", \"id\": 123, \"method\": }"
        var syntaxExceptionCaught = false
        try {
            gson.fromJson(malformedJson, JsonRpcRequest::class.java)
        } catch (e: JsonSyntaxException) {
            syntaxExceptionCaught = true
        }
        assertTrue("Malformed JSON-RPC must throw JsonSyntaxException", syntaxExceptionCaught)
    }

    @Test
    fun testMcpUnregisteredToolReturnsDescriptiveError() = runTest {
        val args = JsonObject().apply { addProperty("foo", "bar") }
        val result = mcpManager.executeTool("unregistered_tool_xyz", args)
        assertTrue(result.isError)
        assertTrue(result.textOutput.contains("No MCP server found"))
    }

    @Test
    fun testMcpMissingRequiredArgumentReturnsError() = runTest {
        // Calling read_file without 'path' argument
        val emptyArgs = JsonObject()
        val result = mcpManager.executeTool("read_file", emptyArgs)
        assertTrue(result.isError)
        assertTrue(result.textOutput.contains("missing 'path'"))
    }

    // --- Tool Approval Gate Boundary Cases ---

    @Test
    fun testToolApprovalGateDoubleResolutionIsIdempotent() = runTest {
        val callId = "call-idempotent-1"
        val gate = InMemoryToolApprovalGate()

        val job = async {
            gate.awaitApproval(callId, "write_file", "{}")
        }
        delay(30)
        assertEquals(1, gate.getPendingCount())

        // Approve once
        gate.approve(callId)
        // Approve second time should not throw
        gate.approve(callId)
        val approved = job.await()
        assertTrue(approved)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testToolApprovalGateConcurrentCallsHandledIndependently() = runTest {
        val gate = InMemoryToolApprovalGate()

        val job1 = async { gate.awaitApproval("call-1", "tool_a", "{}") }
        val job2 = async { gate.awaitApproval("call-2", "tool_b", "{}") }

        delay(30)
        assertEquals(2, gate.getPendingCount())

        // Approve call-1, Reject call-2
        gate.approve("call-1")
        gate.reject("call-2")

        val res1 = job1.await()
        val res2 = job2.await()

        assertTrue("call-1 must be approved", res1)
        assertFalse("call-2 must be rejected", res2)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testPlanModeAllowedReadOnlyShellCommands() {
        // Read-only shell commands must be permitted in PLAN mode
        val allowedCommands = listOf("ls -la /sdcard", "cat /sdcard/file.txt", "pwd", "whoami", "uname -a")
        for (cmd in allowedCommands) {
            val args = JsonObject().apply { addProperty("command", cmd) }
            val allowed = ModeEnforcer.isToolAllowedInPlanMode("run_command", args.toString())
            assertTrue("Command '$cmd' should be allowed in PLAN mode", allowed)
        }
    }
}
