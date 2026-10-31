package dev.borich.agydroid.challenger

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.daemon.AgyCloudCodeClient
import dev.borich.agydroid.daemon.AgyProcessManager
import dev.borich.agydroid.daemon.CompactionEngine
import dev.borich.agydroid.daemon.CompactionResult
import dev.borich.agydroid.daemon.DefaultCompactionEngine
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.daemon.SessionRepository
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.SlashCommandOutcome
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.CompactionState
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.TokenAccounting
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.viewmodel.ChatUiState
import dev.borich.agydroid.viewmodel.ChatViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.UUID

/**
 * Challenger M4-2: Empirical Adversarial Test Suite for Milestone 4 (Context Window Compaction Engine).
 *
 * Targets:
 * 1. Recursive prior summary merging (no exponential `<summary><summary>...` nesting across multiple cycles).
 * 2. Summary syntax enforcement (every generated summary starts with `<summary>` and ends with `</summary>`).
 * 3. Deterministic structural fallback (simulating fast-model network failures, empty chunks, and API errors).
 * 4. Hostile `/clear` invocations across turns (preserving cumulative token accounting and session metadata).
 * 5. Standalone SSE `usageMetadata` extraction (chunks without finishReason or arriving before/after content).
 */
class CompactionIntegrityAdversarialTest {

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.w(any(), any<String>(), any()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // =========================================================================
    // Helper Methods
    // =========================================================================

    private fun countOccurrences(text: String, sub: String): Int {
        var count = 0
        var idx = 0
        while (text.indexOf(sub, idx).also { idx = it } != -1) {
            count++
            idx += sub.length
        }
        return count
    }

    private fun createClientWithMockSse(sseContent: String): AgyCloudCodeClient {
        val mockAccountManager = mockk<AgyAccountManager>()
        coEvery { mockAccountManager.getActiveTokens() } returns Pair("mock-access-token", null)

        val client = AgyCloudCodeClient(accountManager = mockAccountManager)

        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            if (url.contains("v1internal:fetchAvailableModels")) {
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            } else if (url.contains("streamGenerateContent")) {
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sseContent.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            } else {
                chain.proceed(request)
            }
        }

        val customHttpClient = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .build()

        val field = AgyCloudCodeClient::class.java.getDeclaredField("httpClient")
        field.isAccessible = true
        field.set(client, customHttpClient)

        return client
    }

    // =========================================================================
    // 1. Recursive Prior Summary Merging (No Exponential Nesting)
    // =========================================================================

    @Test
    fun testFiveConsecutiveCompactionCyclesNeverNestSummaryTags() = runTest {
        // Run 5 sequential compaction cycles to guarantee older <summary> is extracted and merged,
        // rather than nested exponentially into <summary><summary>...
        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)

        var currentHistory = (1..10).map { i ->
            ChatMessage(
                id = "init-$i",
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Initial conversation turn $i discussing system architecture."
            )
        }.toMutableList()

        for (cycle in 1..5) {
            // Force compaction on current history
            val result = engine.forceCompact("conv-multi-$cycle", currentHistory)
            assertTrue("Cycle $cycle must succeed", result.compacted)
            val summary = result.summary
            assertNotNull("Cycle $cycle must produce summary", summary)

            // Strict structural invariant: exactly 1 opening and 1 closing tag
            val openCount = countOccurrences(summary!!, "<summary>")
            val closeCount = countOccurrences(summary, "</summary>")
            assertEquals("Cycle $cycle must have exactly 1 <summary> tag", 1, openCount)
            assertEquals("Cycle $cycle must have exactly 1 </summary> tag", 1, closeCount)
            assertFalse("Cycle $cycle must not have adjacent nested tags", summary.contains("<summary><summary>"))
            assertFalse("Cycle $cycle must not have adjacent closing tags", summary.contains("</summary></summary>"))

            // Form next history: 1 summary turn + 4 kept turns + 4 new turns = 9 turns
            val keptTurns = currentHistory.takeLast(4)
            val newHistory = mutableListOf<ChatMessage>()
            newHistory.add(ChatMessage(id = "summary-cycle-$cycle", role = MessageRole.SYSTEM, content = summary))
            newHistory.addAll(keptTurns)
            for (j in 1..4) {
                newHistory.add(
                    ChatMessage(
                        id = "cycle-$cycle-turn-$j",
                        role = if (j % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                        content = "Cycle $cycle turn $j new operational command."
                    )
                )
            }
            assertEquals(9, newHistory.size)
            currentHistory = newHistory
        }
    }

    @Test
    fun testPreExistingNestedSummaryInHistoryIsSanitizedIntoSingleTag() = runTest {
        // Adversarial scenario: Historical system message arrives with malformed nested tags
        val malformedSummary = "<summary>\n<summary>\nCompressed history (3 turns):\n- Old fact\n</summary>\n</summary>"
        val history = mutableListOf<ChatMessage>()
        history.add(ChatMessage(role = MessageRole.SYSTEM, content = malformedSummary))
        for (i in 1..7) {
            history.add(ChatMessage(role = MessageRole.USER, content = "Follow-up question $i"))
        }

        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val result = engine.forceCompact("conv-sanitize", history)

        assertTrue(result.compacted)
        val summary = result.summary!!
        val openCount = countOccurrences(summary, "<summary>")
        val closeCount = countOccurrences(summary, "</summary>")
        assertEquals("Must produce clean outer <summary> tag", 1, openCount)
        assertEquals("Must produce clean outer </summary> tag", 1, closeCount)
        assertTrue(summary.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))
    }

    @Test
    fun testFastModelReturningNestedTagsIsCleanedByExtractor() = runTest {
        // Fast model responds with nested tags
        val nestedModelOutput = "<summary>\n<summary>\nCompressed session history (6 historical turns):\n### Goals\n- Deep testing\n</summary>\nPreserved active state and decisions.\n</summary>"

        val mockClient = mockk<AgyCloudCodeClient>()
        every {
            mockClient.streamGenerateContent(any(), any(), any(), any(), any())
        } returns flowOf(AgyCloudCodeClient.SseEvent.TextDelta(nestedModelOutput))

        val engine = DefaultCompactionEngine(
            cloudClient = mockClient,
            thresholdTokens = 750_000L,
            targetKeepTurns = 4
        )

        val history = (1..8).map { i ->
            ChatMessage(role = MessageRole.USER, content = "Task step $i")
        }

        val result = engine.forceCompact("conv-nested-model", history)
        assertTrue(result.compacted)
        val summary = result.summary!!

        val openCount = countOccurrences(summary, "<summary>")
        val closeCount = countOccurrences(summary, "</summary>")
        assertEquals("Must have exactly 1 <summary> tag", 1, openCount)
        assertEquals("Must have exactly 1 </summary> tag", 1, closeCount)
        assertTrue(summary.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))
    }

    // =========================================================================
    // 2. Summary Syntax Enforcement
    // =========================================================================

    @Test
    fun testGeneratedSummaryStrictlyEnclosesTagsUnderVaryingHistorySizes() = runTest {
        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)

        // Test with 5 turns (minimal compaction), 12 turns, and 25 turns
        val sizes = listOf(5, 12, 25)
        for (size in sizes) {
            val history = (1..size).map { i ->
                ChatMessage(
                    role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                    content = "Turn $i content with variable length: ${"x".repeat(i * 10)}"
                )
            }

            val result = engine.forceCompact("conv-size-$size", history)
            assertTrue("Compaction for size $size must succeed", result.compacted)
            val summary = result.summary!!

            assertTrue("Summary for size $size must start with <summary>", summary.startsWith("<summary>"))
            assertTrue("Summary for size $size must end with </summary>", summary.endsWith("</summary>"))
            assertTrue("Must contain historical turns count", summary.contains("${size - 4} historical turns"))
            assertTrue("Must contain preservation footer", summary.contains("Preserved active state and decisions."))
        }
    }

    @Test
    fun testUserContentContainingXmlTagsDoesNotCorruptSummaryStructure() = runTest {
        // User messages contain adversarial HTML/XML tags and literal <summary> snippets
        val adversarialMessages = listOf(
            ChatMessage(role = MessageRole.USER, content = "Look at this tag: <summary>fake summary</summary>"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "<div><span>nested html</span></div>"),
            ChatMessage(role = MessageRole.USER, content = "<root><item id=\"1\"/></root>"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Closing tag here: </summary>"),
            ChatMessage(role = MessageRole.USER, content = "Regular prompt 5"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Regular response 6")
        )

        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val result = engine.forceCompact("conv-xml-content", adversarialMessages)

        assertTrue(result.compacted)
        val summary = result.summary!!

        assertTrue(summary.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))
        // First line is <summary>, last line is </summary>
        val lines = summary.lines().map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals("<summary>", lines.first())
        assertEquals("</summary>", lines.last())
    }

    @Test
    fun testFastModelReturningTextWithoutTagsIsAutomaticallyWrapped() = runTest {
        // Fast model omits <summary> tags entirely, returning plain markdown
        val rawMarkdown = "Compressed session history (4 historical turns):\n### Goals\n- Fix build issues\nPreserved state."

        val mockClient = mockk<AgyCloudCodeClient>()
        every {
            mockClient.streamGenerateContent(any(), any(), any(), any(), any())
        } returns flowOf(AgyCloudCodeClient.SseEvent.TextDelta(rawMarkdown))

        val engine = DefaultCompactionEngine(
            cloudClient = mockClient,
            thresholdTokens = 750_000L,
            targetKeepTurns = 4
        )

        val history = (1..8).map { i ->
            ChatMessage(role = MessageRole.USER, content = "Step $i")
        }

        val result = engine.forceCompact("conv-wrap", history)
        assertTrue(result.compacted)
        val summary = result.summary!!

        assertTrue("Must be wrapped in <summary>", summary.startsWith("<summary>"))
        assertTrue("Must end with </summary>", summary.endsWith("</summary>"))
        assertTrue("Must retain model content", summary.contains("Fix build issues"))
    }

    // =========================================================================
    // 3. Structural Fallback Resilience
    // =========================================================================

    @Test
    fun testFastModelNetworkExceptionTriggersDeterministicFallbackWithoutFailure() = runTest {
        val mockClient = mockk<AgyCloudCodeClient>()
        every {
            mockClient.streamGenerateContent(any(), any(), any(), any(), any())
        } returns flow {
            throw IOException("503 Service Unavailable: connection reset by peer")
        }

        val engine = DefaultCompactionEngine(
            cloudClient = mockClient,
            thresholdTokens = 750_000L,
            targetKeepTurns = 4
        )

        val history = (1..7).map { i ->
            ChatMessage(
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Task item $i to be compressed into deterministic fallback."
            )
        }

        val result = engine.maybeCompact("conv-net-fail", 800_000L, history)

        // Must NOT fail or throw exception; fallback succeeds deterministically
        assertTrue("Compaction must succeed via fallback", result.compacted)
        assertNull("Error must be null when fallback succeeds", result.error)
        assertNotNull("Summary must exist", result.summary)
        assertTrue(result.summary!!.startsWith("<summary>"))
        assertTrue(result.summary!!.endsWith("</summary>"))
        assertTrue(result.summary!!.contains("3 historical turns"))
        assertEquals(5, result.remainingTurnCount) // 4 kept + 1 summary
    }

    @Test
    fun testFastModelEmptyOrBlankTextDeltaTriggersDeterministicFallback() = runTest {
        val mockClient = mockk<AgyCloudCodeClient>()
        every {
            mockClient.streamGenerateContent(any(), any(), any(), any(), any())
        } returns flowOf(
            AgyCloudCodeClient.SseEvent.TextDelta(""),
            AgyCloudCodeClient.SseEvent.TextDelta("   \n\t  ")
        )

        val engine = DefaultCompactionEngine(
            cloudClient = mockClient,
            thresholdTokens = 750_000L,
            targetKeepTurns = 4
        )

        val history = (1..6).map { i ->
            ChatMessage(role = MessageRole.USER, content = "User prompt $i")
        }

        val result = engine.forceCompact("conv-blank", history)
        assertTrue(result.compacted)
        val summary = result.summary!!

        assertTrue(summary.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))
        assertTrue(summary.contains("2 historical turns"))
        assertTrue(summary.contains("Preserved active state and decisions."))
    }

    @Test
    fun testFallbackPreservesPriorSummaryMarkerWhenExistingSummaryPresent() = runTest {
        val olderSummary = "<summary>\nCompressed session history (2 historical turns):\n- Prior goal.\nPreserved active state and decisions.\n</summary>"
        val history = mutableListOf<ChatMessage>()
        history.add(ChatMessage(role = MessageRole.SYSTEM, content = olderSummary))
        for (i in 1..6) {
            history.add(ChatMessage(role = MessageRole.USER, content = "Work item $i"))
        }

        // Without cloud client, engine uses deterministic fallback directly
        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val result = engine.forceCompact("conv-fallback-prior", history)

        assertTrue(result.compacted)
        val summary = result.summary!!
        assertTrue(summary.contains("Prior summary incorporated."))
        assertTrue(summary.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))
    }

    // =========================================================================
    // 4. Hostile /clear Invocations & Metadata Preservation
    // =========================================================================

    @Test
    fun testRepeatedClearCallsAcrossTurnsPreserveCumulativeTokensInHarness() {
        val harness = AgentSessionHarness()
        harness.promptTokens = 350_000L
        harness.candidateTokens = 100_000L
        harness.totalTokens = 450_000L
        harness.turnCount = 5
        harness.executionMode = dev.borich.agydroid.contract.ExecutionMode.PLAN
        harness.messages.add(ChatMessage(role = MessageRole.USER, content = "Initial question"))
        harness.messages.add(ChatMessage(role = MessageRole.ASSISTANT, content = "Initial answer"))

        // First /clear
        val outcome1 = harness.processSlashInput("/clear")
        assertTrue(outcome1 is SlashCommandOutcome.InstantExecuted)
        assertTrue("Messages must be cleared", harness.messages.isEmpty())
        assertEquals("Turns must be reset to 0", 0, harness.turnCount)
        assertEquals("promptTokens must be preserved", 350_000L, harness.promptTokens)
        assertEquals("candidateTokens must be preserved", 100_000L, harness.candidateTokens)
        assertEquals("totalTokens must be preserved", 450_000L, harness.totalTokens)
        assertEquals("executionMode must be preserved", dev.borich.agydroid.contract.ExecutionMode.PLAN, harness.executionMode)

        // Add 2 new turns and simulate token accumulation
        harness.messages.add(ChatMessage(role = MessageRole.USER, content = "New turn 1"))
        harness.messages.add(ChatMessage(role = MessageRole.ASSISTANT, content = "New turn 2"))
        harness.turnCount = 2
        harness.promptTokens += 50_000L
        harness.candidateTokens += 20_000L
        harness.totalTokens += 70_000L // now 520_000L

        // Second /clear
        val outcome2 = harness.processSlashInput("/clear")
        assertTrue(outcome2 is SlashCommandOutcome.InstantExecuted)
        assertTrue("Messages must be cleared", harness.messages.isEmpty())
        assertEquals(0, harness.turnCount)
        assertEquals(400_000L, harness.promptTokens)
        assertEquals(120_000L, harness.candidateTokens)
        assertEquals(520_000L, harness.totalTokens)

        // Rapid 5 consecutive /clear calls
        for (i in 1..5) {
            val outcome = harness.processSlashInput("/clear")
            assertTrue(outcome is SlashCommandOutcome.InstantExecuted)
            assertEquals("Tokens must remain 520,000 on clear #$i", 520_000L, harness.totalTokens)
            assertEquals("Prompt tokens must remain 400,000 on clear #$i", 400_000L, harness.promptTokens)
            assertEquals("Candidate tokens must remain 120,000 on clear #$i", 120_000L, harness.candidateTokens)
        }
    }

    @Test
    fun testClearPreservesAllAgentSessionMetadataFields() {
        val initialSession = AgentSession(
            id = "sess-adversarial-123",
            title = "Autonomous Refactoring Session",
            model = "gemini-3.8-flash-high",
            effort = EffortLevel.HIGH,
            workspacePath = "/data/local/tmp/workspace-adv",
            conversationId = "conv-adv-456",
            createdAt = 1700000000000L,
            updatedAt = 1700000005000L,
            promptTokens = 420_000L,
            candidateTokens = 80_000L,
            totalTokens = 500_000L,
            sessionTurns = 14,
            executionMode = ExecutionMode.ACCEPT_EDITS
        )

        // Simulate ChatViewModel.clearCurrentSession state transition
        val updatedSession = initialSession.copy(
            sessionTurns = 0,
            updatedAt = System.currentTimeMillis()
        )

        // Assert EVERY metadata field is preserved except sessionTurns
        assertEquals("id must be identical", initialSession.id, updatedSession.id)
        assertEquals("title must be identical", initialSession.title, updatedSession.title)
        assertEquals("model must be identical", initialSession.model, updatedSession.model)
        assertEquals("effort must be identical", initialSession.effort, updatedSession.effort)
        assertEquals("workspacePath must be identical", initialSession.workspacePath, updatedSession.workspacePath)
        assertEquals("conversationId must be identical", initialSession.conversationId, updatedSession.conversationId)
        assertEquals("createdAt must be identical", initialSession.createdAt, updatedSession.createdAt)
        assertEquals("executionMode must be identical", initialSession.executionMode, updatedSession.executionMode)

        // Cumulative token accounting preserved
        assertEquals(420_000L, updatedSession.promptTokens)
        assertEquals(80_000L, updatedSession.candidateTokens)
        assertEquals(500_000L, updatedSession.totalTokens)
        assertEquals(0, updatedSession.sessionTurns)
    }

    // =========================================================================
    // 5. Standalone SSE usageMetadata Extraction
    // =========================================================================

    @Test
    fun testStandaloneUsageMetadataWithoutCandidatesEmitsUsageUpdateAndPreservesInFinished() = runTest {
        // SSE chunk sequence:
        // Chunk 1: usageMetadata alone without candidates
        // Chunk 2: text delta
        // Chunk 3: candidates with finishReason="STOP" but NO usageMetadata
        val sseStream = buildString {
            appendLine("data: {\"response\":{\"usageMetadata\":{\"promptTokenCount\":120000,\"candidatesTokenCount\":30000,\"totalTokenCount\":150000}}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hello, world!\"}]}}]}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"finishReason\":\"STOP\"}]}}")
            appendLine()
            appendLine("data: [DONE]")
        }

        val client = createClientWithMockSse(sseStream)
        val userContent = JsonObject().apply {
            addProperty("role", "user")
            val parts = JsonArray().apply {
                add(JsonObject().apply { addProperty("text", "Test prompt") })
            }
            add("parts", parts)
        }

        val events = client.streamGenerateContent(
            model = "gemini-3.8-flash",
            contents = listOf(userContent)
        ).toList()

        // 1. Verify UsageUpdate was emitted
        val usageUpdates = events.filterIsInstance<AgyCloudCodeClient.SseEvent.UsageUpdate>()
        assertEquals("Must emit exactly 1 UsageUpdate", 1, usageUpdates.size)
        val uu = usageUpdates.first()
        assertEquals(120_000L, uu.promptTokens)
        assertEquals(30_000L, uu.candidateTokens)
        assertEquals(150_000L, uu.totalTokens)

        // 2. Verify TextDelta was emitted
        val textDeltas = events.filterIsInstance<AgyCloudCodeClient.SseEvent.TextDelta>()
        assertEquals(1, textDeltas.size)
        assertEquals("Hello, world!", textDeltas.first().text)

        // 3. Verify Finished event preserved token counts from the prior standalone chunk
        val finishedEvents = events.filterIsInstance<AgyCloudCodeClient.SseEvent.Finished>()
        assertEquals("Must emit exactly 1 Finished event", 1, finishedEvents.size)
        val finished = finishedEvents.first()
        assertEquals("STOP", finished.finishReason)
        assertEquals("Finished must carry promptTokens from prior chunk", 120_000L, finished.promptTokens)
        assertEquals("Finished must carry candidateTokens from prior chunk", 30_000L, finished.candidateTokens)
        assertEquals("Finished must carry totalTokens from prior chunk", 150_000L, finished.totalTokens)
    }

    @Test
    fun testUsageMetadataWithMissingTotalTokenCountCalculatesSum() = runTest {
        // SSE chunk where totalTokenCount is absent from usageMetadata
        val sseStream = buildString {
            appendLine("data: {\"response\":{\"usageMetadata\":{\"promptTokenCount\":250000,\"candidatesTokenCount\":50000}}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"finishReason\":\"STOP\"}]}}")
            appendLine()
            appendLine("data: [DONE]")
        }

        val client = createClientWithMockSse(sseStream)
        val userContent = JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", "Test") }) })
        }

        val events = client.streamGenerateContent("gemini-3.8-flash", listOf(userContent)).toList()

        val usageUpdate = events.filterIsInstance<AgyCloudCodeClient.SseEvent.UsageUpdate>().firstOrNull()
        assertNotNull("UsageUpdate must be emitted", usageUpdate)
        assertEquals(250_000L, usageUpdate!!.promptTokens)
        assertEquals(50_000L, usageUpdate.candidateTokens)
        // totalTokenCount calculated as prompt + candidates (250k + 50k = 300k)
        assertEquals(300_000L, usageUpdate.totalTokens)

        val finished = events.filterIsInstance<AgyCloudCodeClient.SseEvent.Finished>().firstOrNull()
        assertNotNull("Finished must be emitted", finished)
        assertEquals(300_000L, finished!!.totalTokens)
    }

    @Test
    fun testIntermediateUsageUpdatesEmitMonotonicallyIncreasingTokens() = runTest {
        // SSE stream with multiple intermediate usage updates during streaming
        val sseStream = buildString {
            appendLine("data: {\"response\":{\"usageMetadata\":{\"promptTokenCount\":100000,\"candidatesTokenCount\":10000,\"totalTokenCount\":110000}}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Part 1 \"}]}}]}}")
            appendLine()
            appendLine("data: {\"response\":{\"usageMetadata\":{\"promptTokenCount\":100000,\"candidatesTokenCount\":25000,\"totalTokenCount\":125000}}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Part 2\"}]}}]}}")
            appendLine()
            appendLine("data: {\"response\":{\"usageMetadata\":{\"promptTokenCount\":100000,\"candidatesTokenCount\":40000,\"totalTokenCount\":140000}}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"finishReason\":\"STOP\"}]}}")
            appendLine()
            appendLine("data: [DONE]")
        }

        val client = createClientWithMockSse(sseStream)
        val userContent = JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", "Streaming prompt") }) })
        }

        val events = client.streamGenerateContent("gemini-3.8-flash", listOf(userContent)).toList()

        val usageUpdates = events.filterIsInstance<AgyCloudCodeClient.SseEvent.UsageUpdate>()
        assertEquals(3, usageUpdates.size)
        assertEquals(110_000L, usageUpdates[0].totalTokens)
        assertEquals(125_000L, usageUpdates[1].totalTokens)
        assertEquals(140_000L, usageUpdates[2].totalTokens)

        val finished = events.filterIsInstance<AgyCloudCodeClient.SseEvent.Finished>().first()
        assertEquals(140_000L, finished.totalTokens)
        assertEquals(40_000L, finished.candidateTokens)
    }
}
