package dev.borich.agydroid.tier2

import com.google.gson.JsonObject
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
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Tier 2: Boundary & Corner Cases Test Suite for Phase 2 Subsystems (Features F19–F25).
 * Tests stress conditions, boundary limits, invalid inputs, and error cascading.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Phase2BoundaryAndCornerCasesTest {

    private lateinit var testScope: TestScope
    private lateinit var subagentHarness: SubagentEngineHarness
    private lateinit var scheduler: SchedulerHarness
    private lateinit var continuationHarness: ContinuationStreamHarness
    private lateinit var cronEvaluator: CronEvaluatorContract

    @Before
    fun setUp() {
        val dispatcher = StandardTestDispatcher()
        testScope = TestScope(dispatcher)
        subagentHarness = SubagentEngineHarness(scope = testScope, maxNestingDepth = 3, maxConcurrentTasks = 4)
        scheduler = SchedulerHarness()
        continuationHarness = ContinuationStreamHarness(maxContinuationAttempts = 3, maxMidStreamRetries = 2, midStreamRetryBaseBackoffMs = 5L)
        cronEvaluator = CronEvaluatorContract()
    }

    // ==========================================
    // F19: Reverse-Engineering Pipeline Boundaries
    // ==========================================

    @Test
    fun testF19_CorruptOrTruncatedBinary_FailsSafely() {
        val tempCorruptFile = File.createTempFile("corrupt_agy", ".bin")
        tempCorruptFile.writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x01)) // truncated ELF header
        tempCorruptFile.deleteOnExit()

        val repoRoot = findRepoRootDir()
        val script = File(repoRoot, "tools/re_agy.py")
        if (script.exists()) {
            val tempOut = File.createTempFile("corrupt_out", "")
            tempOut.delete()
            tempOut.mkdirs()
            var process: Process? = null
            try {
                process = ProcessBuilder(
                    "python3",
                    script.absolutePath,
                    "--binary",
                    tempCorruptFile.absolutePath,
                    "--out-dir",
                    tempOut.absolutePath,
                    "descriptors"
                ).start()
                val result = process.waitForWithDraining(30, TimeUnit.SECONDS)
                assertTrue("Process timed out", result.completed)
                assertNotEquals("Corrupt ELF binary must fail with non-zero exit code", 0, result.exitCode)
            } finally {
                process?.destroyForcibly()
                tempOut.deleteRecursively()
            }
        }

        val extractor = DiskArtifactReverseEngineeringExtractor(repoRoot)
        val descriptors = extractor.extractDescriptors(tempCorruptFile)
        // Corrupt truncated files cannot be parsed and safely return empty list
        assertTrue("Corrupt binary must return empty descriptors list", descriptors.isEmpty())
    }

    @Test
    fun testF19_ZeroEmbeddedDescriptors_ReturnsEmptyList() {
        val nonExistent = File("/tmp/non_existent_binary_xyz_987")
        val extractor = DiskArtifactReverseEngineeringExtractor(findRepoRootDir())
        val descriptors = extractor.extractDescriptors(nonExistent)
        assertTrue("Non-existent binary must return empty descriptor list", descriptors.isEmpty())
    }

    @Test
    fun testF19_MalformedProtoTagOrLength_HandledWithoutCrash() {
        val badVarintData = byteArrayOf(0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte())
        val result = ProtobufWireUtil.parseVarint(badVarintData)
        assertNull("Malformed truncated varint with MSB set must safely return null without hanging or crashing", result)

        val validVarint = byteArrayOf(0x08)
        val validResult = ProtobufWireUtil.parseVarint(validVarint)
        assertNotNull(validResult)
        assertEquals(8L, validResult!!.first)
        assertEquals(1, validResult.second)
    }

    @Test
    fun testF19_MissingContinuationSymbols_DetectedInIncompleteBinary() {
        val nonExistent = File("/tmp/incomplete_dummy_binary_456")
        val extractor = DiskArtifactReverseEngineeringExtractor(findRepoRootDir())
        val found = extractor.verifyContinuationSymbols(nonExistent)
        assertTrue("Incomplete or missing binary should not have continuation symbols", found.isEmpty())

        val agyBinary = File("/home/ametist1337/.local/bin/agy")
        val realSymbols = extractor.verifyContinuationSymbols(agyBinary)
        assertFalse("Real symbols must not contain fictitious methods", realSymbols.contains("nonExistentContinuationMethodXYZ"))
    }

    @Test
    fun testF19_SubagentArchetypeNotFound_ReturnsNull() {
        val registry = SubagentRegistryContract()
        assertFalse(registry.isRegistered("NonExistentArchetype_XYZ"))
        assertNull(registry.get("NonExistentArchetype_XYZ"))
    }

    // ==========================================
    // F20: Subagent Models & Schemas Boundaries
    // ==========================================

    @Test
    fun testF20_EmptySubagentsInvocationArray_ThrowsException() = testScope.runTest {
        try {
            subagentHarness.invokeSubagent("conv_b_1", "[]")
            fail("Empty array must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("No subagents defined"))
        }
    }

    @Test
    fun testF20_MalformedJsonInvocation_ThrowsException() = testScope.runTest {
        try {
            subagentHarness.invokeSubagent("conv_b_2", "{typeName: unquoted_bad_json")
            fail("Malformed JSON must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Invalid JSON"))
        }
    }

    @Test
    fun testF20_PathTraversalInSubagentName_SanitizedProperly() = testScope.runTest {
        val registry = SubagentRegistryContract()
        val sanitized = registry.sanitizeBranchName("../../../etc/passwd!@#")
        assertEquals("etc_passwd", sanitized)
        assertFalse(sanitized.contains(".."))
        assertFalse(sanitized.contains("/"))
    }

    @Test
    fun testF20_MissingTypeNameProperty_ThrowsException() = testScope.runTest {
        val json = """{"prompt": "Do something without typeName"}"""
        try {
            subagentHarness.invokeSubagent("conv_b_3", json)
            fail("Missing typeName must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Missing required property 'typeName'"))
        }
    }

    @Test
    fun testF20_MissingPromptProperty_ThrowsException() = testScope.runTest {
        val json = """{"typeName": "research"}"""
        try {
            subagentHarness.invokeSubagent("conv_b_4", json)
            fail("Missing prompt must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Missing required property 'prompt'"))
        }
    }

    // ==========================================
    // F21: Asynchronous Task Runner Boundaries
    // ==========================================

    @Test
    fun testF21_ExactConcurrencyLimitSaturation_BlocksNext() = testScope.runTest {
        for (i in 1..4) {
            subagentHarness.invokeSubagent("conv_b_5", """{"typeName": "research", "prompt": "P $i", "runAsTask": false}""")
        }
        assertEquals(4, subagentHarness.tasksFlow.value.size)

        try {
            subagentHarness.invokeSubagent("conv_b_5", """{"typeName": "research", "prompt": "P 5", "runAsTask": false}""")
            fail("Must block 5th subagent when limit is 4")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Max concurrent subagent limit reached"))
        }
    }

    @Test
    fun testF21_KillActionIdempotency_KillingAlreadyKilledTaskIsSafe() = testScope.runTest {
        subagentHarness.invokeSubagent("conv_b_6", """{"typeName": "research", "prompt": "P", "runAsTask": false}""")
        val task = subagentHarness.tasksFlow.value.first()

        val kill1 = subagentHarness.manageSubagents("conv_b_6", "kill", listOf(task.id))
        assertTrue(kill1.contains("Terminated 1 subagents"))

        val kill2 = subagentHarness.manageSubagents("conv_b_6", "kill", listOf(task.id))
        assertTrue(kill2.contains("Terminated 0 subagents"))
    }

    @Test
    fun testF21_PlanModeInheritance_ChildTaskPreservesPlanMode() = testScope.runTest {
        val json = """{"typeName": "DeepCoder", "prompt": "Plan only", "executionMode": "plan", "runAsTask": false}"""
        subagentHarness.invokeSubagent("conv_b_7", json)

        val task = subagentHarness.tasksFlow.value.first()
        assertEquals(ExecutionMode.PLAN, task.executionMode)
    }

    @Test
    fun testF21_InvalidActionInManageSubagents_ThrowsException() = testScope.runTest {
        try {
            subagentHarness.manageSubagents("conv_b_8", "explode_universe", listOf("task-1"))
            fail("Unknown action must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Unknown manage_subagents action"))
        }
    }

    @Test
    fun testF21_KillActionWithEmptyConversationIds_ThrowsException() = testScope.runTest {
        try {
            subagentHarness.manageSubagents("conv_b_9", "kill", emptyList())
            fail("Empty IDs for kill must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("ConversationIds required for kill action"))
        }
    }

    // ==========================================
    // F22: Reactive Wakeup Boundaries
    // ==========================================

    @Test
    fun testF22_SendMessage_BlankRecipientThrowsException() = testScope.runTest {
        try {
            subagentHarness.sendMessage("sender_1", "", "Hello")
            fail("Blank recipient must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Recipient cannot be blank"))
        }
    }

    @Test
    fun testF22_SendMessage_BlankMessageThrowsException() = testScope.runTest {
        try {
            subagentHarness.sendMessage("sender_1", "recipient_1", "   ")
            fail("Blank message must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Message content cannot be blank"))
        }
    }

    @Test
    fun testF22_BroadcastToChildrenWithNoChildren_ReturnsZeroDelivery() = testScope.runTest {
        val result = subagentHarness.sendMessage("lonely_parent", "@children", "Anyone there?")
        assertTrue(result.contains("delivered to 0 child subagents"))
    }

    @Test
    fun testF22_HighVolumeMessaging_NoBufferOverflow() = testScope.runTest {
        for (i in 1..50) {
            subagentHarness.sendMessage("sender_$i", "inbox", "Msg $i")
        }
        val msgs = subagentHarness.getMessages("inbox")
        assertEquals(50, msgs.size)
    }

    @Test
    fun testF22_LargeReportString_DeliveredIntact() = testScope.runTest {
        val largeReport = "A".repeat(10_000)
        subagentHarness.sendMessage("worker", "boss", largeReport)

        val msgs = subagentHarness.getMessages("boss")
        assertEquals(1, msgs.size)
        assertTrue(msgs[0].contains(largeReport))
    }

    // ==========================================
    // F23: Tasks Modal UI Boundaries
    // ==========================================

    @Test
    fun testF23_EmptyTasksState_ReturnsEmptyList() {
        val tasks = subagentHarness.tasksFlow.value
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun testF23_LargeLogHistory_MaintainsLogsSafely() = testScope.runTest {
        subagentHarness.invokeSubagent("conv_log", """{"typeName": "research", "prompt": "Logs", "runAsTask": false}""")
        val task = subagentHarness.tasksFlow.value.first()

        val manyLogs = (1..500).map { "Log entry $it" }
        val bigTask = task.copy(logs = task.logs + manyLogs)
        assertEquals(501, bigTask.logs.size)
    }

    @Test
    fun testF23_StatusActionWithEmptyIds_ThrowsException() = testScope.runTest {
        try {
            subagentHarness.manageSubagents("conv_stat", "status", emptyList())
            fail("Empty IDs for status must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("ConversationIds required for status action"))
        }
    }

    @Test
    fun testF23_NonExistentTaskIdInCancel_SafelyIgnored() {
        subagentHarness.cancelSubagent("non_existent_task_99999")
        assertTrue(subagentHarness.tasksFlow.value.isEmpty())
    }

    @Test
    fun testF23_MultipleSubagentsWithSameTypeName_DifferentiatedByTaskAndConversationId() = testScope.runTest {
        val json = """
            [
                {"typeName": "research", "prompt": "R1", "runAsTask": false},
                {"typeName": "research", "prompt": "R2", "runAsTask": false}
            ]
        """.trimIndent()
        subagentHarness.invokeSubagent("conv_dups", json)

        val tasks = subagentHarness.tasksFlow.value
        assertEquals(2, tasks.size)
        assertNotEquals(tasks[0].id, tasks[1].id)
        assertNotEquals(tasks[0].conversationId, tasks[1].conversationId)
    }

    // ==========================================
    // F24: Scheduling & Timers Boundaries
    // ==========================================

    @Test
    fun testF24_ZeroOrMissingDurationAndCron_ThrowsException() = runTest {
        try {
            scheduler.schedule("c1", ScheduleArgs(prompt = "Missing both"))
            fail("Must reject when neither duration nor cron is provided")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Either DurationSeconds or CronExpression must be provided"))
        }
    }

    @Test
    fun testF24_BlankPrompt_ThrowsException() = runTest {
        try {
            scheduler.schedule("c2", ScheduleArgs(prompt = "   ", durationSeconds = 10L))
            fail("Must reject blank prompt")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Prompt is required"))
        }
    }

    @Test
    fun testF24_MaxIterationsOnDurationSeconds_ThrowsException() = runTest {
        try {
            scheduler.schedule("c3", ScheduleArgs(prompt = "P", durationSeconds = 10L, maxIterations = 5))
            fail("MaxIterations on duration must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("MaxIterations cannot be used with DurationSeconds"))
        }
    }

    @Test
    fun testF24_IsDaemonOnDurationSeconds_ThrowsException() = runTest {
        try {
            scheduler.schedule("c4", ScheduleArgs(prompt = "P", durationSeconds = 10L, isDaemon = true))
            fail("IsDaemon on duration must throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("IsDaemon cannot be true for one-shot timer"))
        }
    }

    @Test
    fun testF24_InvalidCronExpressions_BoundaryChecks() {
        assertFalse(cronEvaluator.isValid(""))
        assertFalse(cronEvaluator.isValid("0 0 32 1 *")) // day 32
        assertFalse(cronEvaluator.isValid("0 0 1 13 *")) // month 13
        assertFalse(cronEvaluator.isValid("0 0 1 1 8"))  // dow 8
        assertFalse(cronEvaluator.isValid("10-5 * * * *")) // invalid range start > end
    }

    // ==========================================
    // F25: Continuation Protocol Boundaries
    // ==========================================

    @Test
    fun testF25_EmptyCandidatesArray_HandledGracefully() {
        val emptyCandidateObj = JsonObject()
        val recorded = continuationHarness.recordCandidate(emptyCandidateObj)
        assertFalse(recorded)
        assertNull(continuationHarness.state.latestToken)
    }

    @Test
    fun testF25_WhitespaceOnlyContinuationToken_NotRecorded() {
        val obj = JsonObject().apply { addProperty("continuationToken", "   ") }
        val recorded = continuationHarness.recordCandidate(obj)
        assertFalse(recorded)
        assertNull(continuationHarness.state.latestToken)
    }

    @Test
    fun testF25_MaxContinuationLegsCeiling_StrictlyEnforced() = runTest {
        // maxContinuationAttempts is 3
        val leg1 = MockLeg(listOf(MockLegChunk(textDelta = "L1 ", continuationToken = "t1", finishReason = "MAX_TOKENS")))
        val leg2 = MockLeg(listOf(MockLegChunk(textDelta = "L2 ", continuationToken = "t2", finishReason = "MAX_TOKENS")))
        val leg3 = MockLeg(listOf(MockLegChunk(textDelta = "L3 ", continuationToken = "t3", finishReason = "MAX_TOKENS")))
        val leg4 = MockLeg(listOf(MockLegChunk(textDelta = "L4 ", continuationToken = "t4", finishReason = "STOP")))

        val events = continuationHarness.simulateStreamWithContinuation(listOf(leg1, leg2, leg3, leg4)).toList()

        // Should not exceed 3 legs
        val finished = events.filterIsInstance<ContinuationSseEvent.Finished>().first()
        assertEquals(3, finished.totalLegs)
    }

    @Test
    fun testF25_ExhaustedMidStreamRetries_ThrowsFatalError() = runTest {
        // maxMidStreamRetries is 2
        val leg = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Start", continuationToken = "checkpoint"),
                MockLegChunk(simulatedException = IOException("Fail 1")),
                MockLegChunk(simulatedException = IOException("Fail 2")),
                MockLegChunk(simulatedException = IOException("Fail 3 (Fatal)"))
            )
        )
        val events = continuationHarness.simulateStreamWithContinuation(listOf(leg)).toList()
        val error = events.filterIsInstance<ContinuationSseEvent.Error>().last()
        assertFalse(error.isTransient)
        assertTrue(error.message.contains("Stream fatal error"))
    }

    @Test
    fun testF25_StopFinishReasonWithContinuationToken_TerminatesWithoutExtraLeg() = runTest {
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Complete text", continuationToken = "unused_token", finishReason = "STOP")
            )
        )
        val leg2 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Should not run", finishReason = "STOP")
            )
        )

        val events = continuationHarness.simulateStreamWithContinuation(listOf(leg1, leg2)).toList()
        val finished = events.filterIsInstance<ContinuationSseEvent.Finished>().first()
        assertEquals(1, finished.totalLegs)
        assertEquals("STOP", finished.finishReason)
    }

    @Test
    fun testF19_SubprocessLargeOutput_DrainedWithoutPipeBufferDeadlock() {
        // Generates 128KB on stdout and 128KB on stderr (256KB total, well over Linux 64KB pipe capacity)
        val pyScript = """
            import sys
            sys.stdout.write('O' * 131072)
            sys.stderr.write('E' * 131072)
            sys.stdout.flush()
            sys.stderr.flush()
            sys.exit(0)
        """.trimIndent()

        val process = ProcessBuilder("python3", "-c", pyScript).start()
        val result = process.waitForWithDraining(5, TimeUnit.SECONDS)

        assertTrue("Subprocess with >64KB output must not deadlock or time out", result.completed)
        assertEquals(0, result.exitCode)
        assertEquals(131072, result.stdout.size)
        assertEquals(131072, result.stderr.size)
    }
}
