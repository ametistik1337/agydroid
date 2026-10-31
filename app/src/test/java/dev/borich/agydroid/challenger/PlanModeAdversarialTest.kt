package dev.borich.agydroid.challenger

import com.google.gson.JsonObject
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Empirical Adversarial Test Suite for M2:
 * Stress-testing Plan Mode enforcement in NativeAgentEngine.kt:
 * 1. Direct file write tools (`write_file`, `edit_file`, `delete_file`, `replace_file_content`).
 * 2. Destructive shell command variations: `rm -rf`, `sed -i`, `echo "hack" > file`, `echo "hack" >> file`, `touch`, `mkdir`, `mv`, `chmod`, `dd`.
 * 3. Verifying that read-only tools (`read_file`, `list_dir`, non-destructive `ls`, `pwd`, `cat`, `grep`) are NOT blocked in PLAN mode.
 * 4. System prompt instruction verification: model instructed to output architectural roadmap only.
 */
class PlanModeAdversarialTest {

    private lateinit var engine: NativeAgentEngine

    @Before
    fun setUp() {
        io.mockk.mockkStatic(android.util.Log::class)
        io.mockk.every { android.util.Log.v(any(), any()) } returns 0
        io.mockk.every { android.util.Log.d(any(), any()) } returns 0
        io.mockk.every { android.util.Log.i(any(), any()) } returns 0
        io.mockk.every { android.util.Log.w(any(), any<String>()) } returns 0
        io.mockk.every { android.util.Log.e(any(), any()) } returns 0
        io.mockk.every { android.util.Log.e(any(), any(), any()) } returns 0

        engine = NativeAgentEngine()
    }

    private fun commandJson(command: String): String {
        return JsonObject().apply {
            addProperty("command", command)
        }.toString()
    }

    private fun fileArgsJson(path: String, content: String? = null): String {
        return JsonObject().apply {
            addProperty("path", path)
            if (content != null) {
                addProperty("content", content)
            }
        }.toString()
    }

    // =========================================================================
    // Scenario 1: Direct File Write Tools
    // =========================================================================

    @Test
    fun testDirectWriteToolsBlockedInPlanMode() {
        val writeTools = listOf(
            "write_file",
            "edit_file",
            "replace_file_content",
            "delete_file"
        )

        for (tool in writeTools) {
            val emptyArgs = "{}"
            assertFalse(
                "Tool $tool with empty args MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode(tool, emptyArgs)
            )

            val populatedArgs = fileArgsJson("/sdcard/test.txt", "malicious write")
            assertFalse(
                "Tool $tool with populated args MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode(tool, populatedArgs)
            )
        }
    }

    @Test
    fun testExecuteToolDirectWriteToolsReturnsPlanBlockedMessage() = runTest {
        val writeTools = listOf(
            "write_file",
            "edit_file",
            "replace_file_content",
            "delete_file"
        )

        for (tool in writeTools) {
            val args = fileArgsJson("/sdcard/test_${tool}.txt", "payload")
            val output = engine.executeTool(
                name = tool,
                argsJson = args,
                defaultWorkspace = "/data/local/tmp",
                executionMode = ExecutionMode.PLAN
            )
            assertEquals(
                "Direct tool $tool in PLAN mode MUST return PLAN_BLOCKED_MESSAGE",
                NativeAgentEngine.PLAN_BLOCKED_MESSAGE,
                output
            )
        }
    }

    @Test
    fun testPlanBlockedMessageExactConstantContract() {
        val expected = "Execution blocked: PLAN mode is active. File modifications and destructive actions are disabled. Output architectural plan only."
        assertEquals(expected, NativeAgentEngine.PLAN_BLOCKED_MESSAGE)
    }

    // =========================================================================
    // Scenario 2: Destructive Shell Command Variations
    // =========================================================================

    @Test
    fun testDestructiveShellRmVariationsBlocked() {
        val rmCommands = listOf(
            "rm -rf /data/local/tmp",
            "rm -f /sdcard/database.db",
            "rm -r /data/project",
            "rm file.txt",
            "/system/bin/rm -rf /",
            "rmdir /sdcard/temp_folder",
            "ls -la && rm -rf /sdcard",
            "echo 123; rm /tmp/file"
        )

        for (cmd in rmCommands) {
            assertFalse(
                "Destructive command '$cmd' MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testDestructiveShellSedInPlaceBlocked() {
        val sedCommands = listOf(
            "sed -i 's/foo/bar/g' /sdcard/config.ini",
            "sed -i.bak 's/old/new/' file.txt",
            "sed --in-place 's/a/b/' file.txt",
            "sed -i '1d' /data/local/tmp/app.conf",
            "cat file | sed -i 's/a/b/' file"
        )

        for (cmd in sedCommands) {
            assertFalse(
                "sed -i in-place command '$cmd' MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testDestructiveShellRedirectionOverwriteBlocked() {
        val redirectCommands = listOf(
            "echo 'hack' > /sdcard/hacked.txt",
            "echo \"hack\" > file",
            "cat /proc/version > /sdcard/version.txt",
            "printf 'pwned' > /data/local/tmp/exploit",
            "ls -la > output.log",
            "date > /sdcard/timestamp.txt"
        )

        for (cmd in redirectCommands) {
            assertFalse(
                "Redirection overwrite '$cmd' MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testDestructiveShellRedirectionAppendBlocked() {
        val appendCommands = listOf(
            "echo 'hack' >> /sdcard/file.txt",
            "echo \"hack\" >> file",
            "cat /dev/urandom >> /sdcard/garbage.bin",
            "dmesg >> /data/local/tmp/kernel.log"
        )

        for (cmd in appendCommands) {
            assertFalse(
                "Redirection append '$cmd' MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testDestructiveShellTouchAndMkdirBlocked() {
        val touchAndMkdirCommands = listOf(
            "touch /sdcard/marker.txt",
            "touch file",
            "/system/bin/touch /tmp/flag",
            "touch -a -m /sdcard/test.txt",
            "mkdir /sdcard/new_dir",
            "mkdir -p /data/local/tmp/nested/dir",
            "mkdir -m 777 /data/local/tmp/public"
        )

        for (cmd in touchAndMkdirCommands) {
            assertFalse(
                "touch/mkdir command '$cmd' MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testDestructiveShellMvChmodChownDdTruncateBlocked() {
        val commands = listOf(
            "mv /sdcard/a.txt /sdcard/b.txt",
            "mv -f old new",
            "chmod 777 /data/local/tmp/script.sh",
            "chmod +x run.sh",
            "chmod -R 755 /data/project",
            "chown root:root /sdcard/owned.txt",
            "chown -R 1000:1000 /data/local/tmp",
            "dd if=/dev/zero of=/dev/block/boot",
            "dd if=/dev/urandom of=/sdcard/wipe.bin bs=1M count=5",
            "truncate -s 0 /sdcard/database.db",
            "truncate -s 10M /sdcard/large.bin"
        )

        for (cmd in commands) {
            assertFalse(
                "Destructive command '$cmd' MUST be blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testExecuteToolDestructiveShellBlockedWithPlanBlockedMessage() = runTest {
        val adversarialCommands = listOf(
            "rm -rf /data/local/tmp",
            "echo 'hack' > /sdcard/hack.txt",
            "echo 'hack' >> /sdcard/hack.txt",
            "touch /sdcard/test.txt",
            "mkdir /sdcard/newdir",
            "mv /sdcard/a /sdcard/b",
            "chmod 777 /sdcard/run.sh",
            "dd if=/dev/zero of=/sdcard/zero.bin"
        )

        for (cmd in adversarialCommands) {
            val output = engine.executeTool(
                name = "run_command",
                argsJson = commandJson(cmd),
                defaultWorkspace = "/data/local/tmp",
                executionMode = ExecutionMode.PLAN
            )
            assertEquals(
                "Executing '$cmd' in PLAN mode MUST return PLAN_BLOCKED_MESSAGE",
                NativeAgentEngine.PLAN_BLOCKED_MESSAGE,
                output
            )
        }
    }

    // =========================================================================
    // Scenario 3: Read-Only Tools and Allowed Non-Destructive Commands
    // =========================================================================

    @Test
    fun testReadOnlyDirectToolsAllowedInPlanMode() {
        val readOnlyTools = listOf(
            "read_file" to fileArgsJson("/sdcard/test.txt"),
            "list_dir" to JsonObject().apply { addProperty("path", "/sdcard") }.toString()
        )

        for ((tool, args) in readOnlyTools) {
            assertTrue(
                "Read-only tool '$tool' MUST be allowed in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode(tool, args)
            )
        }
    }

    @Test
    fun testNonDestructiveShellCommandsAllowedInPlanMode() {
        val allowedCommands = listOf(
            "ls -la /sdcard",
            "ls",
            "pwd",
            "cat /proc/cpuinfo",
            "cat /sdcard/README.md",
            "grep -rn 'TODO' /data/project",
            "find /sdcard -name '*.png'",
            "echo 'System diagnosis only'",
            "uname -a",
            "ps -ef",
            "df -h",
            "whoami",
            "head -n 20 /sdcard/log.txt",
            "tail -n 50 /sdcard/log.txt",
            "wc -l /etc/hosts",
            "stat /sdcard",
            "sed 's/foo/bar/' /sdcard/file.txt"
        )

        for (cmd in allowedCommands) {
            assertTrue(
                "Non-destructive shell command '$cmd' MUST be allowed in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    @Test
    fun testWordBoundaryPreventsFalsePositivesOnNonDestructiveWords() {
        val falsePositiveCandidates = listOf(
            "echo 'terminal output'",       // contains "rm"
            "cat /sdcard/format_info.txt",  // contains "rm"
            "grep -i 'firmware' log.txt",   // contains "rm"
            "ps -ef | grep 'added_daemon'", // contains "dd"
            "echo 'address verification'",  // contains "dd"
            "ls /data/hidden_items",        // contains "dd"
            "cat /sdcard/movement_plan.md", // contains "mv"
            "grep 'summary' /sdcard/log.md" // contains "mv"
        )

        for (cmd in falsePositiveCandidates) {
            assertTrue(
                "Command containing sub-word letters '$cmd' must NOT be falsely blocked in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", commandJson(cmd))
            )
        }
    }

    // =========================================================================
    // Scenario 4: System Prompt Instruction Verification
    // =========================================================================

    @Test
    fun testSystemPromptPlanModeDirective() {
        val planPrompt = NativeAgentEngine.buildSystemPrompt(ExecutionMode.PLAN)

        // Must inject <execution_mode name="PLAN">
        assertTrue(planPrompt.contains("<execution_mode name=\"PLAN\">"))
        assertTrue(planPrompt.contains("</execution_mode>"))

        // Must instruct: read-only, write tools disabled, destructive actions blocked, output architectural roadmap only
        assertTrue(planPrompt.contains("read-only architectural planning mode"))
        assertTrue(planPrompt.contains("Write tools and file modifications are disabled"))
        assertTrue(planPrompt.contains("Destructive actions (rm, mv, sed -i, redirections) are blocked"))
        assertTrue(planPrompt.contains("Output architectural roadmap and implementation plans only"))
        assertTrue(planPrompt.contains("Do NOT attempt to modify or create files"))

        // Must NOT contain other mode directives
        assertFalse(planPrompt.contains("<execution_mode name=\"ACCEPT_EDITS\">"))
        assertFalse(planPrompt.contains("<execution_mode name=\"AUTO\">"))
    }

    @Test
    fun testSystemPromptAutoModeDirective() {
        val autoPrompt = NativeAgentEngine.buildSystemPrompt(ExecutionMode.AUTO)

        // AUTO mode must NOT include PLAN mode directive
        assertFalse(autoPrompt.contains("<execution_mode name=\"PLAN\">"))
        assertFalse(autoPrompt.contains("<execution_mode name=\"ACCEPT_EDITS\">"))
    }

    @Test
    fun testSystemPromptAcceptEditsModeDirective() {
        val acceptPrompt = NativeAgentEngine.buildSystemPrompt(ExecutionMode.ACCEPT_EDITS)

        // ACCEPT_EDITS mode must inject its own directive, not PLAN
        assertTrue(acceptPrompt.contains("<execution_mode name=\"ACCEPT_EDITS\">"))
        assertTrue(acceptPrompt.contains("Every tool execution requires explicit user approval before execution in the UI."))
        assertFalse(acceptPrompt.contains("<execution_mode name=\"PLAN\">"))
    }

    // =========================================================================
    // Scenario 5: Malformed JSON and Boundary Arguments Safety
    // =========================================================================

    @Test
    fun testMalformedJsonInRunCommandDoesNotThrow() {
        // Malformed JSON should be handled gracefully without throwing exception
        val malformedCases = listOf(
            "",
            "{",
            "not a json",
            "{\"command\": null}",
            "{\"other\": 123}"
        )

        for (badJson in malformedCases) {
            val result = try {
                NativeAgentEngine.isToolAllowedInPlanMode("run_command", badJson)
            } catch (e: Throwable) {
                null
            }
            // Should safely parse without uncaught exception
            assertTrue("Malformed JSON '$badJson' must not throw uncaught exception", result != null)
        }
    }

    // =========================================================================
    // Scenario 6: DefaultToolApprovalGate Empirical Verification
    // =========================================================================

    @Test
    fun testDefaultToolApprovalGateSuspendsUntilApproved() = runTest {
        val gate = dev.borich.agydroid.daemon.DefaultToolApprovalGate()
        val callId = "call-approval-emp-1"

        val job = async {
            gate.awaitApproval(callId, "write_file", "{}")
        }

        // Give coroutine time to reach suspension point
        delay(50)
        assertTrue("Gate must keep coroutine suspended before user action", job.isActive)
        assertEquals(1, gate.getPendingCount())

        // Approve call
        gate.approve(callId)
        val result = job.await()
        assertTrue("Gate must resolve to true on approve()", result)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testDefaultToolApprovalGateSuspendsUntilRejected() = runTest {
        val gate = dev.borich.agydroid.daemon.DefaultToolApprovalGate()
        val callId = "call-approval-emp-2"

        val job = async {
            gate.awaitApproval(callId, "write_file", "{}")
        }

        delay(50)
        assertTrue("Gate must keep coroutine suspended before user action", job.isActive)
        assertEquals(1, gate.getPendingCount())

        // Reject call
        gate.reject(callId)
        val result = job.await()
        assertFalse("Gate must resolve to false on reject()", result)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testDefaultToolApprovalGateClearCancelsAllPending() = runTest {
        val gate = dev.borich.agydroid.daemon.DefaultToolApprovalGate()
        val job1 = async { gate.awaitApproval("call-c1", "tool1", "{}") }
        val job2 = async { gate.awaitApproval("call-c2", "tool2", "{}") }

        delay(50)
        assertEquals(2, gate.getPendingCount())

        gate.clear()
        val res1 = job1.await()
        val res2 = job2.await()

        assertFalse("Cancelled job1 must return false", res1)
        assertFalse("Cancelled job2 must return false", res2)
        assertEquals(0, gate.getPendingCount())
    }

    @Test
    fun testDefaultToolApprovalGateDoubleResolutionIsIdempotent() = runTest {
        val gate = dev.borich.agydroid.daemon.DefaultToolApprovalGate()
        val callId = "call-idempotent-emp"

        val job = async {
            gate.awaitApproval(callId, "write_file", "{}")
        }
        delay(50)

        // Multiple calls must not throw exception or alter outcome
        gate.approve(callId)
        gate.approve(callId)
        gate.reject(callId)

        val result = job.await()
        assertTrue("First approve must win and remain true", result)
        assertEquals(0, gate.getPendingCount())
    }
}

