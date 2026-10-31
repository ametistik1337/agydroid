package dev.borich.agydroid.tier1

import com.google.gson.JsonObject
import dev.borich.agydroid.contract.ExecutionMode
import dev.borich.agydroid.contract.ModeEnforcer
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.InMemoryToolApprovalGate
import dev.borich.agydroid.harness.NativeMobileMcpServer
import dev.borich.agydroid.harness.ToolExecutionOutcome
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tier 1: Feature Coverage for Agent Execution Modes & Tool Approval Gate (F4, F5, F6, F7, F8).
 */
class ExecutionModeFeatureTest {

    private lateinit var harness: AgentSessionHarness
    private lateinit var mockFilesystem: MutableMap<String, String>

    @Before
    fun setUp() {
        mockFilesystem = mutableMapOf("/data/project/test.txt" to "Initial content")
        harness = AgentSessionHarness()
        harness.mcpManager.registerServer(NativeMobileMcpServer(mockFilesystem = mockFilesystem))
    }

    @Test
    fun testExecutionModeModelPropertiesAndBadges() {
        // F4, F6: Verify ExecutionMode enum, ids, labels, and TopAppBar badge text
        assertEquals("auto", ExecutionMode.AUTO.id)
        assertEquals("AUTO", ExecutionMode.AUTO.badgeText)
        assertEquals("Авто", ExecutionMode.AUTO.label)

        assertEquals("plan", ExecutionMode.PLAN.id)
        assertEquals("PLAN", ExecutionMode.PLAN.badgeText)
        assertEquals("План", ExecutionMode.PLAN.label)

        assertEquals("accept-edits", ExecutionMode.ACCEPT_EDITS.id)
        assertEquals("EDIT", ExecutionMode.ACCEPT_EDITS.badgeText)
        assertEquals("Подтверждение", ExecutionMode.ACCEPT_EDITS.label)
    }

    @Test
    fun testPlanModeEnforcementBlocksWriteFile() = runTest {
        // F7: In PLAN mode, file modifications must be rejected by ModeEnforcer
        harness.executionMode = ExecutionMode.PLAN

        val writeArgs = JsonObject().apply {
            addProperty("path", "/data/project/new.txt")
            addProperty("content", "New content")
        }

        val outcome = harness.executeTool("write_file", writeArgs)
        assertTrue(outcome is ToolExecutionOutcome.BlockedByPolicy)
        val blocked = outcome as ToolExecutionOutcome.BlockedByPolicy
        assertTrue(blocked.reason.contains("Blocked in PLAN mode"))
        // Filesystem is unchanged
        assertFalse(mockFilesystem.containsKey("/data/project/new.txt"))
    }

    @Test
    fun testPlanModeEnforcementBlocksDestructiveShellCommands() = runTest {
        // F7: In PLAN mode, destructive shell commands (rm, mv, redirection) are rejected
        harness.executionMode = ExecutionMode.PLAN

        val rmArgs = JsonObject().apply {
            addProperty("command", "rm -rf /data/project")
        }
        val outcome = harness.executeTool("run_command", rmArgs)
        assertTrue(outcome is ToolExecutionOutcome.BlockedByPolicy)

        val redirectArgs = JsonObject().apply {
            addProperty("command", "echo 'hack' > /data/project/test.txt")
        }
        val outcomeRedirect = harness.executeTool("run_command", redirectArgs)
        assertTrue(outcomeRedirect is ToolExecutionOutcome.BlockedByPolicy)
    }

    @Test
    fun testPlanModeAllowsReadOnlyTools() = runTest {
        // F7: In PLAN mode, read-only tools like read_file and list_dir are allowed
        harness.executionMode = ExecutionMode.PLAN

        val readArgs = JsonObject().apply {
            addProperty("path", "/data/project/test.txt")
        }
        val outcome = harness.executeTool("read_file", readArgs)
        assertTrue(outcome is ToolExecutionOutcome.Success)
        val success = outcome as ToolExecutionOutcome.Success
        assertEquals("Initial content", success.output)

        val listArgs = JsonObject().apply {
            addProperty("path", "/data/project")
        }
        val listOutcome = harness.executeTool("list_dir", listArgs)
        assertTrue(listOutcome is ToolExecutionOutcome.Success)
    }

    @Test
    fun testAcceptEditsModeSuspendsUntilApproved() = runTest {
        // F8: In ACCEPT_EDITS mode, tool calls pause via coroutine CompletableDeferred until approved
        harness.executionMode = ExecutionMode.ACCEPT_EDITS

        val writeArgs = JsonObject().apply {
            addProperty("path", "/data/project/accepted.txt")
            addProperty("content", "Approved modification")
        }

        // Launch tool execution asynchronously
        val toolJob = async {
            harness.executeTool("write_file", writeArgs)
        }

        // Allow coroutine to reach suspension point
        delay(50)
        assertEquals(1, harness.approvalGate.getPendingCount())

        // User clicks Approve button in UI
        val pendingId = harness.approvalGate.getFirstPendingCallId()
        assertNotNull("Pending call ID should be present", pendingId)
        harness.approvalGate.approve(pendingId!!)

        val result = toolJob.await()
        assertTrue(result is ToolExecutionOutcome.Success)
        assertEquals("Approved modification", mockFilesystem["/data/project/accepted.txt"])
        assertEquals(0, harness.approvalGate.getPendingCount())
    }

    @Test
    fun testAcceptEditsModeRejectionStopsToolExecution() = runTest {
        // F8: In ACCEPT_EDITS mode, clicking Reject halts the tool execution
        harness.executionMode = ExecutionMode.ACCEPT_EDITS

        val writeArgs = JsonObject().apply {
            addProperty("path", "/data/project/rejected.txt")
            addProperty("content", "Rejected content")
        }

        val toolJob = async {
            harness.executeTool("write_file", writeArgs)
        }

        delay(50)
        assertEquals(1, harness.approvalGate.getPendingCount())

        val pendingCallId = harness.approvalGate.getFirstPendingCallId()
        assertNotNull("Pending call ID should be present", pendingCallId)
        harness.approvalGate.reject(pendingCallId!!)

        val result = toolJob.await()
        assertTrue(result is ToolExecutionOutcome.RejectedByUser)
        assertFalse(mockFilesystem.containsKey("/data/project/rejected.txt"))
        assertEquals(0, harness.approvalGate.getPendingCount())
    }

    @Test
    fun testAutoModeExecutesWithoutGate() = runTest {
        // Auto mode executes autonomously without pausing for approval
        harness.executionMode = ExecutionMode.AUTO

        val writeArgs = JsonObject().apply {
            addProperty("path", "/data/project/auto.txt")
            addProperty("content", "Autonomous content")
        }

        val outcome = harness.executeTool("write_file", writeArgs)
        assertTrue(outcome is ToolExecutionOutcome.Success)
        assertEquals("Autonomous content", mockFilesystem["/data/project/auto.txt"])
        assertEquals(0, harness.approvalGate.getPendingCount())
    }
}
