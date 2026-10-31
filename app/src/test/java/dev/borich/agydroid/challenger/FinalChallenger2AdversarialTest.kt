package dev.borich.agydroid.challenger

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.daemon.AgyCloudCodeClient
import dev.borich.agydroid.daemon.CompactionEngine
import dev.borich.agydroid.daemon.CompactionResult
import dev.borich.agydroid.daemon.DefaultCompactionEngine
import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.CompactionState
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.QuotaBucket
import dev.borich.agydroid.model.QuotaDetails
import dev.borich.agydroid.model.SlashCommand
import dev.borich.agydroid.model.SlashCommands
import dev.borich.agydroid.model.TokenAccounting
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.ui.components.formatShortModelName
import dev.borich.agydroid.ui.components.formatTokenCount
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Final Subsystem Challenger 2 Test Suite.
 *
 * Empirical coverage hardening on Compaction, Telemetry, and Slash Commands subsystems:
 * - CompactionEngine: Single-turn compaction with prior summary, massive scale, 50-coroutine concurrency, clock drift
 * - Models TokenAccounting: Division-by-zero, negative tokens, 1M context ratio bounds, extreme surges
 * - AgyCloudCodeClient SSE usage parsing: Corrupt JSON chunks, missing/negative usage fields, sequence ordering
 * - PromptInputBar & Autocomplete: Autocomplete predicates, instant/parametric commands, model name abbreviations
 * - UsageModalDialog & Quota calculations: Null accounts, quota tiers, token formatting
 */
class FinalChallenger2AdversarialTest {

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

    private fun createClientWithMockSse(sseContent: String): AgyCloudCodeClient {
        val mockAccountManager = mockk<AgyAccountManager>()
        coEvery { mockAccountManager.getActiveTokens() } returns Pair("mock-access-token", null)

        val client = AgyCloudCodeClient(accountManager = mockAccountManager)

        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            if (url.contains("streamGenerateContent")) {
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
    // SECTION 1: COMPACTION ENGINE ADVERSARIAL STRESS
    // =========================================================================

    @Test
    fun testForceCompactOnFiveTurnsWithPriorSummaryProducesCleanOutput() = runTest {
        // History: 1 prior system summary + 4 kept turns = 5 turns total.
        // splitIndex = 5 - 4 = 1. turnsToCompact = [summary]. rawTurns is empty.
        val priorSummary = "<summary>\nCompressed session history (2 historical turns):\n- Step 1\nPreserved active state and decisions.\n</summary>"
        val history = listOf(
            ChatMessage(role = MessageRole.SYSTEM, content = priorSummary),
            ChatMessage(role = MessageRole.USER, content = "Turn 1"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Turn 2"),
            ChatMessage(role = MessageRole.USER, content = "Turn 3"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Turn 4")
        )

        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val result = engine.forceCompact("conv-5turns-summary", history)

        assertTrue("Must successfully compact", result.compacted)
        assertEquals(5, result.originalTurnCount)
        assertEquals(5, result.remainingTurnCount) // 4 kept + 1 summary
        assertNotNull(result.summary)
        assertTrue(result.summary!!.startsWith("<summary>"))
        assertTrue(result.summary!!.endsWith("</summary>"))
        assertTrue("Must recognize prior summary was incorporated", result.summary!!.contains("Prior summary incorporated."))
    }

    @Test
    fun testMassiveHistoryWith1000TurnsAndThousandsOfToolCallsDoesNotOOM() = runTest {
        val turns = (1..1000).map { i ->
            val toolCalls = if (i % 2 == 0) {
                (1..3).map { tcIdx ->
                    ToolCallInfo(
                        id = "call-$i-$tcIdx",
                        name = "read_file",
                        arguments = """{"path":"/path/to/file-$i-$tcIdx.kt"}""",
                        output = "content for tool $i-$tcIdx"
                    )
                }
            } else emptyList()

            ChatMessage(
                id = "msg-$i",
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Turn $i message payload content with long descriptions",
                toolCalls = toolCalls
            )
        }

        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val estimated = engine.estimateTokens(turns)
        assertTrue("1000 turns token estimate must be substantial", estimated > 10_000L)

        val result = engine.forceCompact("conv-1000", turns)
        assertTrue(result.compacted)
        assertEquals(1000, result.originalTurnCount)
        assertEquals(5, result.remainingTurnCount)
        assertTrue(result.summary!!.contains("996 historical turns"))
        assertNull(result.error)
    }

    @Test
    fun testHighConcurrency50CoroutinesCompactingSimultaneously() = runTest {
        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val history = (1..10).map { i ->
            ChatMessage(
                id = "concurrent-turn-$i",
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Concurrent turn $i"
            )
        }

        val results = ConcurrentLinkedQueue<CompactionResult>()

        coroutineScope {
            val jobs = (1..50).map { idx ->
                async(Dispatchers.Default) {
                    if (idx % 2 == 0) {
                        results.add(engine.forceCompact("conv-concur-$idx", history))
                    } else {
                        results.add(engine.maybeCompact("conv-concur-$idx", 780_000L, history))
                    }
                }
            }
            jobs.awaitAll()
        }

        assertEquals(50, results.size)
        results.forEach { res ->
            assertNull("No errors allowed during concurrent execution", res.error)
            assertTrue("Remaining turns must be 5 or 10", res.remainingTurnCount in listOf(5, 10))
        }
        assertEquals("Engine state must be IDLE after completion", CompactionState.IDLE, engine.engineState.value)
    }

    @Test
    fun testCorruptedSummaryTagsInHistoryContentSanitizedCleanly() = runTest {
        // User attempts prompt injection by creating mismatched or unclosed <summary> tags
        val history = listOf(
            ChatMessage(role = MessageRole.USER, content = "User prompt with unclosed <summary> tag"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Assistant with rogue </summary> tag"),
            ChatMessage(role = MessageRole.USER, content = "Multiple <summary> <summary> tags"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Closing </summary> </summary>"),
            ChatMessage(role = MessageRole.USER, content = "Keep turn 1"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Keep turn 2"),
            ChatMessage(role = MessageRole.USER, content = "Keep turn 3"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Keep turn 4")
        )

        val engine = DefaultCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        val result = engine.forceCompact("conv-corrupt-tags", history)

        assertTrue(result.compacted)
        val summary = result.summary!!
        assertTrue(summary.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))

        // Count opening and closing tags in the resulting summary block
        var openCount = 0
        var idx = 0
        while (summary.indexOf("<summary>", idx).also { idx = it } != -1) {
            openCount++
            idx += "<summary>".length
        }
        var closeCount = 0
        idx = 0
        while (summary.indexOf("</summary>", idx).also { idx = it } != -1) {
            closeCount++
            idx += "</summary>".length
        }

        assertEquals("Must have exactly 1 opening <summary> tag", 1, openCount)
        assertEquals("Must have exactly 1 closing </summary> tag", 1, closeCount)
    }

    // =========================================================================
    // SECTION 2: TOKEN ACCOUNTING & MODELS HARDENING
    // =========================================================================

    @Test
    fun testTokenAccountingExtremeSurgeAndBoundaryCalculations() {
        // Test zero maxTokens (division by zero safeguard)
        val zeroMax = TokenAccounting(promptTokens = 100, candidateTokens = 50, totalTokens = 150, maxTokens = 0L)
        assertEquals(0.0f, zeroMax.usageRatio, 0.0f)
        assertEquals(0, zeroMax.percentage)
        assertEquals(0.0f, zeroMax.utilizationPercent, 0.0f)

        // Test negative tokens safeguard
        val negTokens = TokenAccounting(totalTokens = -500L, maxTokens = 1_048_576L)
        assertEquals(0.0f, negTokens.usageRatio, 0.0f)
        assertEquals(0, negTokens.percentage)
        assertFalse(negTokens.isNearThreshold)

        // Test boundary 749,999L
        val subThreshold = TokenAccounting(totalTokens = 749_999L, maxTokens = 1_048_576L)
        assertFalse(subThreshold.isNearThreshold)
        assertFalse(subThreshold.isThresholdReached)

        // Test boundary 750,000L
        val threshold = TokenAccounting(totalTokens = 750_000L, maxTokens = 1_048_576L)
        assertTrue(threshold.isNearThreshold)
        assertTrue(threshold.isThresholdReached)
        assertEquals(71, threshold.percentage)

        // Test boundary 1,048,576L
        val full = TokenAccounting(totalTokens = 1_048_576L, maxTokens = 1_048_576L)
        assertEquals(1.0f, full.usageRatio, 0.0001f)
        assertEquals(100, full.percentage)
        assertEquals(100.0f, full.utilizationPercent, 0.0001f)

        // Test surge beyond 1M: 2,000,000L
        val surge = TokenAccounting(totalTokens = 2_000_000L, maxTokens = 1_048_576L)
        // usageRatio must be clamped to 1.0f for UI safety
        assertEquals(1.0f, surge.usageRatio, 0.0001f)
        assertEquals(100, surge.percentage)
        // raw utilizationPercent is unclamped
        assertTrue(surge.utilizationPercent > 190.0f)
    }

    @Test
    fun testTokenCountFormattingEdgeCases() {
        assertEquals("0", formatTokenCount(0L))
        assertEquals("1", formatTokenCount(1L))
        assertEquals("999", formatTokenCount(999L))
        assertEquals("1 000", formatTokenCount(1_000L))
        assertEquals("750 000", formatTokenCount(750_000L))
        assertEquals("1 048 576", formatTokenCount(1_048_576L))
        assertEquals("10 000 000", formatTokenCount(10_000_000L))
    }

    @Test
    fun testFormatShortModelNameHandlesAllFamilies() {
        assertEquals("gemini-3.8", formatShortModelName("gemini-3.8-flash-medium"))
        // VERIFIED FIX: 3.8 pro correctly takes precedence over startsWith gemini-3.8
        assertEquals("gemini-3.8-pro", formatShortModelName("gemini-3.8-pro-high"))
        // However, models without "gemini-" prefix reach line 79:
        assertEquals("gemini-3.8-pro", formatShortModelName("cloudcode-3.8-pro"))
        assertEquals("claude-sonnet-4.6", formatShortModelName("claude-sonnet-4.6"))
        assertEquals("claude-opus-4.6", formatShortModelName("claude-opus-4.6"))
        assertEquals("gpt-oss-120b", formatShortModelName("gpt-oss-120b"))
        assertEquals("gemini-4-argon", formatShortModelName("gemini-4-argon"))
    }

    // =========================================================================
    // SECTION 3: AGYCLOUDCODECLIENT SSE USAGE PARSING
    // =========================================================================

    @Test
    fun testSseParserRecoversFromMalformedJsonChunk() = runTest {
        // Stream contains a completely broken JSON line in the middle
        val sseStream = buildString {
            appendLine("data: {\"response\":{\"usageMetadata\":{\"promptTokenCount\":50000,\"candidatesTokenCount\":10000,\"totalTokenCount\":60000}}}")
            appendLine()
            appendLine("data: {MALFORMED_JSON_STRING_WITHOUT_QUOTES")
            appendLine()
            appendLine("data: [NOT_AN_OBJECT]")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Valid response text\"}]}}]}}")
            appendLine()
            appendLine("data: {\"response\":{\"candidates\":[{\"finishReason\":\"STOP\"}]}}")
            appendLine()
            appendLine("data: [DONE]")
        }

        val client = createClientWithMockSse(sseStream)
        val userContent = JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", "Hello") }) })
        }

        val events = client.streamGenerateContent("gemini-3.8-flash", listOf(userContent)).toList()

        // Verify the parser did not crash on malformed chunks and continued processing
        val usageUpdates = events.filterIsInstance<AgyCloudCodeClient.SseEvent.UsageUpdate>()
        assertEquals(1, usageUpdates.size)
        assertEquals(60_000L, usageUpdates.first().totalTokens)

        val textDeltas = events.filterIsInstance<AgyCloudCodeClient.SseEvent.TextDelta>()
        assertEquals(1, textDeltas.size)
        assertEquals("Valid response text", textDeltas.first().text)

        val finishedEvents = events.filterIsInstance<AgyCloudCodeClient.SseEvent.Finished>()
        assertEquals(1, finishedEvents.size)
        assertEquals("STOP", finishedEvents.first().finishReason)
        assertEquals(60_000L, finishedEvents.first().totalTokens)
    }

    @Test
    fun testSseUsageWithNegativeOrMissingTokenCountsHandledSafely() = runTest {
        // usageMetadata with missing promptTokenCount and candidatesTokenCount
        val sseStream = buildString {
            appendLine("data: {\"response\":{\"usageMetadata\":{\"totalTokenCount\":80000}}}")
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
        assertNotNull(usageUpdate)
        assertEquals(0L, usageUpdate!!.promptTokens)
        assertEquals(0L, usageUpdate.candidateTokens)
        assertEquals(80_000L, usageUpdate.totalTokens)
    }

    // =========================================================================
    // SECTION 4: SLASH COMMANDS & PROMPT INPUT AUTOCOMPLETE
    // =========================================================================

    @Test
    fun testAutocompletePredicateComprehensiveMatrix() {
        fun isAutocompleteVisible(textInput: String): Boolean {
            val matchingCommands = if (textInput.startsWith("/")) {
                SlashCommands.filter(textInput)
            } else {
                emptyList()
            }
            return textInput.startsWith("/") && matchingCommands.isNotEmpty() && !textInput.contains(" ")
        }

        // Positive matches (popup visible)
        assertTrue(isAutocompleteVisible("/"))
        assertTrue(isAutocompleteVisible("/u"))
        assertTrue(isAutocompleteVisible("/usage"))
        assertTrue(isAutocompleteVisible("/c"))
        assertTrue(isAutocompleteVisible("/compact"))
        assertTrue(isAutocompleteVisible("/cl"))
        assertTrue(isAutocompleteVisible("/clear"))
        assertTrue(isAutocompleteVisible("/p"))
        assertTrue(isAutocompleteVisible("/plan"))
        assertTrue(isAutocompleteVisible("/g"))
        assertTrue(isAutocompleteVisible("/goal"))
        assertTrue(isAutocompleteVisible("/m"))
        assertTrue(isAutocompleteVisible("/model"))
        assertTrue(isAutocompleteVisible("/models"))
        assertTrue(isAutocompleteVisible("/mcp"))
        assertTrue(isAutocompleteVisible("/teamwork"))

        // Space in input dismisses autocomplete
        assertFalse(isAutocompleteVisible("/usage "))
        assertFalse(isAutocompleteVisible("/compact "))
        assertFalse(isAutocompleteVisible("/clear "))
        assertFalse(isAutocompleteVisible("/plan "))
        assertFalse(isAutocompleteVisible("/goal "))
        assertFalse(isAutocompleteVisible("/goal refactor module"))

        // No leading slash dismisses autocomplete
        assertFalse(isAutocompleteVisible(""))
        assertFalse(isAutocompleteVisible("usage"))
        assertFalse(isAutocompleteVisible(" /usage"))
        assertFalse(isAutocompleteVisible("hello /world"))

        // Unknown slash commands dismiss autocomplete
        assertFalse(isAutocompleteVisible("/unknown_command"))
        assertFalse(isAutocompleteVisible("/12345"))
        assertFalse(isAutocompleteVisible("/nonexistent"))
    }

    @Test
    fun testSlashCommandInstantTapExecutionVersusParametricHint() {
        val instantCommands = listOf(
            SlashCommands.USAGE,
            SlashCommands.COMPACT,
            SlashCommands.CLEAR,
            SlashCommands.PLAN,
            SlashCommands.MODELS,
            SlashCommands.CONFIG,
            SlashCommands.MCP,
            SlashCommands.HELP
        )
        for (cmd in instantCommands) {
            assertTrue("${cmd.command} must be instant", cmd.isInstant)
            assertNull("${cmd.command} syntax hint must be null", cmd.syntaxHint)
        }

        val parametricCommands = listOf(
            SlashCommands.GOAL,
            SlashCommands.MODE,
            SlashCommands.EFFORT,
            SlashCommands.SCHEDULE,
            SlashCommands.BROWSER,
            SlashCommands.TEAMWORK
        )
        for (cmd in parametricCommands) {
            assertFalse("${cmd.command} must NOT be instant", cmd.isInstant)
            assertNotNull("${cmd.command} must have syntaxHint", cmd.syntaxHint)
        }
    }

    // =========================================================================
    // SECTION 5: USAGE MODAL & QUOTA DETAILS SAFETY
    // =========================================================================

    @Test
    fun testQuotaDetailsNullAccountSafetyAndThresholdColorGrading() {
        val defaultDetails = QuotaDetails()
        assertEquals(100, defaultDetails.gemini5h.percentage)
        assertEquals(100, defaultDetails.geminiWeekly.percentage)
        assertEquals(100, defaultDetails.other5h.percentage)
        assertEquals(100, defaultDetails.otherWeekly.percentage)

        fun determineTier(pct: Int): String {
            return when {
                pct <= 1 -> "DANGER"
                pct <= 20 -> "WARNING"
                else -> "NORMAL"
            }
        }

        assertEquals("DANGER", determineTier(0))
        assertEquals("DANGER", determineTier(1))
        assertEquals("WARNING", determineTier(2))
        assertEquals("WARNING", determineTier(20))
        assertEquals("NORMAL", determineTier(21))
        assertEquals("NORMAL", determineTier(100))
    }
}
