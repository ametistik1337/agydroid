package dev.borich.agydroid.tier1

import com.google.gson.JsonObject
import dev.borich.agydroid.contract.ContinuationSseEvent
import dev.borich.agydroid.harness.ContinuationStreamHarness
import dev.borich.agydroid.harness.ContinuationStreamHarness.MockLeg
import dev.borich.agydroid.harness.ContinuationStreamHarness.MockLegChunk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * Tier 1: Feature Coverage Tests for Requirement R4 / Feature F25 (CloudCode Continuation Protocol).
 */
class ContinuationProtocolFeatureTest {

    private lateinit var harness: ContinuationStreamHarness

    @Before
    fun setUp() {
        harness = ContinuationStreamHarness(
            maxContinuationAttempts = 5,
            maxMidStreamRetries = 3,
            midStreamRetryBaseBackoffMs = 10L
        )
    }

    @Test
    fun testContinuationTokenExtraction_And_RequestCloning() {
        val candidate = JsonObject().apply {
            addProperty("continuationToken", "token_abc_12345")
        }
        val hasToken = harness.recordCandidate(candidate)
        assertTrue(hasToken)
        assertEquals("token_abc_12345", harness.state.latestToken)

        val baseReq = JsonObject().apply {
            add("request", JsonObject().apply {
                addProperty("model", "gemini-3.8-flash")
            })
        }
        val cloned = harness.cloneRequestWithToken(baseReq, "token_abc_12345")
        val innerReq = cloned.getAsJsonObject("request")
        assertEquals("token_abc_12345", innerReq.get("continuationToken").asString)
    }

    @Test
    fun testMultiLegStreaming_CombinesMultipleLegsIntoSingleFlow() = runTest {
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Part 1 of long answer. "),
                MockLegChunk(
                    promptTokens = 100L,
                    candidateTokens = 200L,
                    continuationToken = "tok_leg_1",
                    finishReason = "MAX_TOKENS"
                )
            )
        )
        val leg2 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Part 2 completing response."),
                MockLegChunk(
                    promptTokens = 300L,
                    candidateTokens = 150L,
                    finishReason = "STOP"
                )
            )
        )

        val events = harness.simulateStreamWithContinuation(listOf(leg1, leg2)).toList()

        // Verify text was yielded seamlessly
        val textDeltas = events.filterIsInstance<ContinuationSseEvent.TextDelta>().map { it.text }
        assertEquals(listOf("Part 1 of long answer. ", "Part 2 completing response."), textDeltas)

        // Verify boundary event
        val boundaries = events.filterIsInstance<ContinuationSseEvent.LegBoundary>()
        assertEquals(1, boundaries.size)
        assertEquals("MAX_TOKENS", boundaries[0].suppressedFinishReason)
        assertEquals("tok_leg_1", boundaries[0].continuationToken)

        // Verify final finished event
        val finished = events.filterIsInstance<ContinuationSseEvent.Finished>().first()
        assertEquals("STOP", finished.finishReason)
        assertEquals(2, finished.totalLegs)
    }

    @Test
    fun testTokenAccumulationAcrossLegs_TracksTotalAccurately() = runTest {
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(promptTokens = 500L, candidateTokens = 1000L, continuationToken = "tok_1", finishReason = "MAX_TOKENS")
            )
        )
        val leg2 = MockLeg(
            listOf(
                MockLegChunk(promptTokens = 1500L, candidateTokens = 800L, continuationToken = "tok_2", finishReason = "MAX_TOKENS")
            )
        )
        val leg3 = MockLeg(
            listOf(
                MockLegChunk(promptTokens = 2300L, candidateTokens = 400L, finishReason = "STOP")
            )
        )

        val events = harness.simulateStreamWithContinuation(listOf(leg1, leg2, leg3)).toList()
        val finished = events.filterIsInstance<ContinuationSseEvent.Finished>().first()

        // Prompt tokens takes maxOf (since CloudCode reports accumulated context in subsequent legs)
        assertEquals(2300L, finished.promptTokens)
        // Candidate tokens accumulate: 1000 + 800 + 400 = 2200
        assertEquals(2200L, finished.candidateTokens)
        assertEquals(4500L, finished.totalTokens)
        assertEquals(3, finished.totalLegs)
    }

    @Test
    fun testFinishReasonMaxTokens_SuppressedUntilLegCompletion() = runTest {
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Output fragment A", continuationToken = "tok_a", finishReason = "MAX_TOKENS")
            )
        )
        val leg2 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Output fragment B", finishReason = "STOP")
            )
        )

        val events = harness.simulateStreamWithContinuation(listOf(leg1, leg2)).toList()

        // Finished event MUST have finishReason = STOP, not MAX_TOKENS
        val finished = events.filterIsInstance<ContinuationSseEvent.Finished>().first()
        assertEquals("STOP", finished.finishReason)
        assertFalse(harness.state.isSuppressedMaxTokens)
    }

    @Test
    fun testMidStreamErrorRetry_ResumesWithContinuationToken() = runTest {
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Generating chunk 1... ", continuationToken = "checkpoint_tok_1"),
                MockLegChunk(simulatedException = IOException("Connection reset by peer")),
                MockLegChunk(textDelta = "Generating chunk 2...", finishReason = "STOP")
            )
        )

        val events = harness.simulateStreamWithContinuation(listOf(leg1)).toList()

        // Should have emitted a transient error warning, then resumed
        val errors = events.filterIsInstance<ContinuationSseEvent.Error>()
        assertEquals(1, errors.size)
        assertTrue(errors[0].isTransient)
        assertTrue(errors[0].message.contains("Resuming stream from checkpoint"))

        val text = events.filterIsInstance<ContinuationSseEvent.TextDelta>().map { it.text }.joinToString("")
        assertEquals("Generating chunk 1... Generating chunk 2...", text)
        assertEquals(1, harness.state.midStreamRetries)
    }

    @Test
    fun testFatalError_EmittedWhenRetriesExhausted() = runTest {
        val leg1 = MockLeg(
            listOf(
                MockLegChunk(textDelta = "Start... ", continuationToken = "checkpoint_tok_x"),
                MockLegChunk(simulatedException = IOException("Persistent failure 1")),
                MockLegChunk(simulatedException = IOException("Persistent failure 2")),
                MockLegChunk(simulatedException = IOException("Persistent failure 3")),
                MockLegChunk(simulatedException = IOException("Persistent failure 4 (exhausted)"))
            )
        )

        val events = harness.simulateStreamWithContinuation(listOf(leg1)).toList()
        val fatal = events.filterIsInstance<ContinuationSseEvent.Error>().last()
        assertFalse(fatal.isTransient)
        assertTrue(fatal.message.contains("Stream fatal error"))
    }
}
