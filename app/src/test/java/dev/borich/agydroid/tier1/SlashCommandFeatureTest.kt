package dev.borich.agydroid.tier1

import dev.borich.agydroid.contract.SlashCommandRegistry
import dev.borich.agydroid.harness.AgentSessionHarness
import dev.borich.agydroid.harness.SlashCommandOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tier 1: Feature Coverage for Slash Commands Engine & Floating Autocomplete with /usage Modal (F1, F2, F3).
 */
class SlashCommandFeatureTest {

    private lateinit var registry: SlashCommandRegistry
    private lateinit var harness: AgentSessionHarness

    @Before
    fun setUp() {
        registry = SlashCommandRegistry()
        harness = AgentSessionHarness(slashRegistry = registry)
    }

    @Test
    fun testSlashTriggerDisplaysAllFiveCommands() {
        // Typing "/" in PromptInputBar displays floating autocomplete popup with all 5 commands
        val matches = registry.match("/")
        assertEquals(5, matches.size)
        val commandNames = matches.map { it.command }.toSet()
        val expectedNames = setOf("/usage", "/compact", "/clear", "/plan", "/goal")
        assertEquals(expectedNames, commandNames)
    }

    @Test
    fun testInstantCommandsFlaggedCorrectly() {
        // /usage, /compact, /clear, /plan must execute instantly on tap
        val instantCommands = listOf("/usage", "/compact", "/clear", "/plan")
        for (cmdName in instantCommands) {
            val cmd = registry.find(cmdName)
            assertNotNull("Command $cmdName should be found in registry", cmd)
            assertTrue("Command $cmdName should be flagged as isInstant", cmd!!.isInstant)
        }
    }

    @Test
    fun testParametricGoalCommandRequiresObjective() {
        // /goal is a parametric command with syntax hint <objective>
        val goalCmd = registry.find("/goal")
        assertNotNull(goalCmd)
        assertFalse(goalCmd!!.isInstant)
        assertEquals("<objective>", goalCmd.syntaxHint)

        // Tapping /goal in autocomplete populates PromptInputBar with syntax hint
        val outcome = harness.processSlashInput("/goal")
        assertTrue(outcome is SlashCommandOutcome.ParameterPopulated)
        val populated = outcome as SlashCommandOutcome.ParameterPopulated
        assertEquals("/goal <objective>", populated.populatedText)
    }

    @Test
    fun testAutocompletePrefixFiltering() {
        // Typing "/u" returns only /usage
        val uMatches = registry.match("/u")
        assertEquals(1, uMatches.size)
        assertEquals("/usage", uMatches[0].command)

        // Typing "/c" returns /compact and /clear
        val cMatches = registry.match("/c")
        assertEquals(2, cMatches.size)
        val cNames = cMatches.map { it.command }.toSet()
        assertEquals(setOf("/compact", "/clear"), cNames)

        // Typing "/p" returns /plan
        val pMatches = registry.match("/p")
        assertEquals(1, pMatches.size)
        assertEquals("/plan", pMatches[0].command)
    }

    @Test
    fun testUsageTelemetryExtractsAccurateMetrics() {
        // /usage displays active account, token metrics (prompt, candidate, total), 1M context bar, turns, and quotas
        harness.promptTokens = 150_000L
        harness.candidateTokens = 50_000L
        harness.totalTokens = 200_000L
        harness.turnCount = 8

        val telemetry = harness.getUsageTelemetry("developer@google.com")
        assertEquals("developer@google.com", telemetry.activeAccount)
        assertEquals(150_000L, telemetry.promptTokens)
        assertEquals(50_000L, telemetry.candidateTokens)
        assertEquals(200_000L, telemetry.totalTokens)
        assertEquals(1_048_576L, telemetry.maxTokens)
        assertEquals(8, telemetry.turnCount)
        assertEquals("100%", telemetry.geminiQuota)
        assertEquals("95%", telemetry.nonGeminiQuota)

        // Context utilization: 200,000 / 1,048,576 ~ 0.1907
        val expectedRatio = 200_000f / 1_048_576f
        assertEquals(expectedRatio, telemetry.contextUtilizationRatio, 0.001f)
    }

    @Test
    fun testClearPreservesSessionMetadata() {
        // /clear resets conversation message turns while preserving session and token accounting metadata
        harness.promptTokens = 50_000L
        harness.candidateTokens = 10_000L
        harness.totalTokens = 60_000L
        harness.turnCount = 3
        harness.messages.add(dev.borich.agydroid.model.ChatMessage(
            role = dev.borich.agydroid.model.MessageRole.USER,
            content = "Old query"
        ))

        val outcome = harness.processSlashInput("/clear")
        assertTrue(outcome is SlashCommandOutcome.InstantExecuted)
        assertTrue(harness.messages.isEmpty())
        // Session token accounting is preserved
        assertEquals(60_000L, harness.totalTokens)
    }
}
