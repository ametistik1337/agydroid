package dev.borich.agydroid.tier1

import dev.borich.agydroid.contract.TokenAccounting
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.SlashCommandOutcome
import dev.borich.agydroid.harness.StandardCompactionEngine
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tier 1: Feature Coverage for Context Window Compaction Engine (F14, F15, F16).
 */
class CompactionFeatureTest {

    private lateinit var engine: StandardCompactionEngine
    private lateinit var harness: AgentSessionHarness

    @Before
    fun setUp() {
        engine = StandardCompactionEngine(thresholdTokens = 750_000L, targetKeepTurns = 4)
        harness = AgentSessionHarness(compactionEngine = engine)
    }

    @Test
    fun testTokenAccountingCalculatesAccurateUtilization() {
        // F14: Continuous token accounting against 1M ceiling
        val accounting = TokenAccounting(
            promptTokens = 600_000L,
            candidateTokens = 150_000L,
            totalTokens = 750_000L
        )

        assertEquals(1_048_576L, accounting.maxTokens)
        assertTrue(accounting.isThresholdReached)
        val expectedUtil = (750_000f / 1_048_576f) * 100f
        assertEquals(expectedUtil, accounting.utilizationPercent, 0.01f)

        val belowThreshold = TokenAccounting(
            promptTokens = 400_000L,
            candidateTokens = 100_000L,
            totalTokens = 500_000L
        )
        assertFalse(belowThreshold.isThresholdReached)
    }

    @Test
    fun testAutomatedCompactionTriggersAt750kThreshold() = runTest {
        // F15: Automated background compaction triggers when totalTokens >= 750k
        val history = (1..10).map { i ->
            ChatMessage(
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Message turn $i with significant content to be compressed."
            )
        }

        // Below threshold: 740,000 tokens -> does not compact
        val resBelow = engine.maybeCompact("conv-1", 740_000L, history)
        assertFalse(resBelow.compacted)
        assertEquals(10, resBelow.remainingTurnCount)

        // At threshold: 750,000 tokens -> compacts
        val resAt = engine.maybeCompact("conv-1", 750_000L, history)
        val summary = resAt.summary
        assertNotNull(summary)
        assertTrue(summary!!.startsWith("<summary>"))
        assertTrue(summary.endsWith("</summary>"))
        // Keeps targetKeepTurns (4) + 1 summary turn
        assertEquals(5, resAt.remainingTurnCount)
        assertTrue(resAt.tokensAfter < resAt.tokensBefore)
    }

    @Test
    fun testCompactionRetainsLastFourTurns() = runTest {
        // F15: History retention keeps the 4 most recent turns intact
        val history = mutableListOf<ChatMessage>()
        for (i in 1..8) {
            history.add(ChatMessage(role = MessageRole.USER, content = "User prompt $i"))
            history.add(ChatMessage(role = MessageRole.ASSISTANT, content = "Assistant response $i"))
        }
        assertEquals(16, history.size)

        val result = engine.maybeCompact("conv-1", 800_000L, history)
        assertTrue(result.compacted)
        // 16 turns minus 4 kept = 12 turns compressed into summary
        assertTrue(result.summary!!.contains("12 historical turns"))
        assertEquals(5, result.remainingTurnCount)
    }

    @Test
    fun testManualCompactForcesCompactionBelowThreshold() = runTest {
        // F16: Manual /compact triggers structured context compaction at any time
        val history = (1..6).map { i ->
            ChatMessage(
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Turn $i content"
            )
        }

        val result = engine.forceCompact("conv-1", history)
        assertTrue(result.compacted)
        assertNotNull(result.summary)
        assertTrue(result.summary!!.contains("<summary>"))
    }

    @Test
    fun testManualClearResetsConversationMessages() {
        // F16: /clear clears message turns while preserving session metadata
        harness.messages.add(ChatMessage(role = MessageRole.USER, content = "Prompt 1"))
        harness.messages.add(ChatMessage(role = MessageRole.ASSISTANT, content = "Response 1"))
        harness.turnCount = 1

        val outcome = harness.processSlashInput("/clear")
        assertTrue(outcome is SlashCommandOutcome.InstantExecuted)
        assertTrue(harness.messages.isEmpty())
        assertEquals(0, harness.turnCount)
    }
}
