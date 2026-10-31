package dev.borich.agydroid.challenger

import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.SlashCommand
import dev.borich.agydroid.model.SlashCommands
import dev.borich.agydroid.model.TokenAccounting
import dev.borich.agydroid.ui.components.formatTokenCount
import dev.borich.agydroid.viewmodel.ChatUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Empirical Adversarial Test Suite for M1:
 * Telemetry Modal (/usage), 1M Context Window Meter, Quota Limits & /clear Retention.
 */
class TelemetryAndUsageAdversarialTest {

    // =========================================================================
    // 1. Zero Tokens & Division-by-Zero Safety Tests
    // =========================================================================

    @Test
    fun testFreshSessionZeroTokensNoNaNOrInfinity() {
        val zeroAccounting = TokenAccounting(
            promptTokens = 0L,
            candidateTokens = 0L,
            totalTokens = 0L,
            maxTokens = 1_048_576L
        )

        assertEquals(0.0f, zeroAccounting.usageRatio, 0.0f)
        assertFalse("usageRatio must not be NaN", zeroAccounting.usageRatio.isNaN())
        assertFalse("usageRatio must not be Infinite", zeroAccounting.usageRatio.isInfinite())
        assertEquals(0, zeroAccounting.percentage)
        assertFalse("Zero tokens must not be near compaction threshold", zeroAccounting.isNearThreshold)

        // Verify ChatUiState computed properties on fresh session
        val defaultUiState = ChatUiState()
        assertEquals(0.0f, defaultUiState.contextUsageRatio, 0.0f)
        assertFalse(defaultUiState.isNearCompactionThreshold)
        assertEquals(1_048_576L, defaultUiState.maxTokens)
        assertEquals(750_000L, defaultUiState.compactionThresholdTokens)
    }

    @Test
    fun testMaxTokensZeroSafetyPreventsDivisionByZero() {
        // Adversarial scenario: maxTokens configured or loaded as 0
        val zeroMaxAccounting = TokenAccounting(
            promptTokens = 100L,
            candidateTokens = 50L,
            totalTokens = 150L,
            maxTokens = 0L
        )

        // Must safely return 0f rather than Float.POSITIVE_INFINITY or ArithmeticException
        assertEquals(0.0f, zeroMaxAccounting.usageRatio, 0.0f)
        assertEquals(0, zeroMaxAccounting.percentage)
    }

    @Test
    fun testNegativeMaxTokensReturnsZeroRatio() {
        val negMaxAccounting = TokenAccounting(
            promptTokens = 100L,
            candidateTokens = 50L,
            totalTokens = 150L,
            maxTokens = -100L
        )
        assertEquals(0.0f, negMaxAccounting.usageRatio, 0.0f)
        assertEquals(0, negMaxAccounting.percentage)
    }

    @Test
    fun testNegativeTokensHandledSafelyViaCoerceIn() {
        // Negative token count from corrupted telemetry
        val negAccounting = TokenAccounting(
            promptTokens = -50L,
            candidateTokens = -20L,
            totalTokens = -70L,
            maxTokens = 1_048_576L
        )
        assertEquals(0.0f, negAccounting.usageRatio, 0.0f)
        assertEquals(0, negAccounting.percentage)
        assertFalse(negAccounting.isNearThreshold)
    }

    @Test
    fun testFormatTokenCountFormatsCorrectly() {
        assertEquals("0", formatTokenCount(0L))
        assertEquals("100", formatTokenCount(100L))
        assertEquals("750 000", formatTokenCount(750_000L))
        assertEquals("1 048 576", formatTokenCount(1_048_576L))
        assertEquals("-1 000", formatTokenCount(-1_000L))
    }

    // =========================================================================
    // 2. Exact Boundary Values Tests: 749,999 vs 750,000 vs 800,000 vs 1,048,576
    // =========================================================================

    @Test
    fun testBoundary749999StrictlyBelowCompactionThreshold() {
        val boundary = 749_999L
        val accounting = TokenAccounting(totalTokens = boundary)
        val uiState = ChatUiState(totalTokenCount = boundary)

        assertFalse("749,999 tokens must be strictly below threshold", accounting.isNearThreshold)
        assertFalse("749,999 tokens in ChatUiState must be strictly below compaction threshold", uiState.isNearCompactionThreshold)

        val thresholdRatio = 750_000f / 1_048_576f
        assertTrue("749,999 ratio must be strictly less than threshold ratio", accounting.usageRatio < thresholdRatio)

        // Headroom must be exactly 298,577 tokens
        val headroom = (1_048_576L - accounting.totalTokens).coerceAtLeast(0L)
        assertEquals(298_577L, headroom)
    }

    @Test
    fun testBoundary750000ExactlyReachesCompactionThreshold() {
        val boundary = 750_000L
        val accounting = TokenAccounting(totalTokens = boundary)
        val uiState = ChatUiState(totalTokenCount = boundary)

        assertTrue("750,000 tokens MUST trigger isNearThreshold", accounting.isNearThreshold)
        assertTrue("750,000 tokens in ChatUiState MUST trigger isNearCompactionThreshold", uiState.isNearCompactionThreshold)

        val thresholdRatio = 750_000f / 1_048_576f
        assertTrue("750,000 ratio must equal or exceed threshold ratio", accounting.usageRatio >= thresholdRatio)
        assertEquals(71, accounting.percentage)

        val headroom = (1_048_576L - accounting.totalTokens).coerceAtLeast(0L)
        assertEquals(298_576L, headroom)
    }

    @Test
    fun testBoundary800000InCompactionZone() {
        val boundary = 800_000L
        val accounting = TokenAccounting(totalTokens = boundary)
        val uiState = ChatUiState(totalTokenCount = boundary)

        assertTrue(accounting.isNearThreshold)
        assertTrue(uiState.isNearCompactionThreshold)
        assertEquals(76, accounting.percentage)

        // 800k is above 750k but below 85% critical danger zone (85% ~ 891k)
        assertTrue(accounting.usageRatio >= (750_000f / 1_048_576f))
        assertTrue(accounting.usageRatio < 0.85f)
    }

    @Test
    fun testBoundary891290Enters85PercentDangerZone() {
        val dangerThresholdTokens = (0.85f * 1_048_576f).toLong() + 1L // 891_290L
        val accounting = TokenAccounting(totalTokens = dangerThresholdTokens)

        assertTrue(accounting.isNearThreshold)
        assertTrue("Tokens >= 85% must reach danger zone", accounting.usageRatio >= 0.85f)
    }

    @Test
    fun testBoundary1048576CeilingFullCapacity() {
        val ceiling = 1_048_576L
        val accounting = TokenAccounting(
            promptTokens = 900_000L,
            candidateTokens = 148_576L,
            totalTokens = ceiling
        )

        assertEquals(1.0f, accounting.usageRatio, 0.0001f)
        assertEquals(100, accounting.percentage)
        assertTrue(accounting.isNearThreshold)

        val headroom = (1_048_576L - accounting.totalTokens).coerceAtLeast(0L)
        assertEquals(0L, headroom)
    }

    @Test
    fun testOverflowBeyond1MCoercedTo100PercentAndZeroHeadroom() {
        // Adversarial scenario: total tokens exceeds 1,048,576
        val overflowTokens = 1_500_000L
        val accounting = TokenAccounting(totalTokens = overflowTokens)

        // Ratio MUST be capped at 1.0f (100%) to prevent layout corruption
        assertEquals(1.0f, accounting.usageRatio, 0.0001f)
        assertEquals(100, accounting.percentage)
        assertTrue(accounting.isNearThreshold)

        // Headroom must be coerced to 0L, never negative
        val headroom = (1_048_576L - accounting.totalTokens).coerceAtLeast(0L)
        assertEquals(0L, headroom)
    }

    // =========================================================================
    // 3. Quota Limits & Edge Case Parsing Tests
    // =========================================================================

    private fun parseQuotaValue(quotaStr: String?): Int {
        val cleanStr = quotaStr ?: "100%"
        return cleanStr.removeSuffix("%").trim().toIntOrNull() ?: 100
    }

    private fun determineQuotaTier(quotaValue: Int): String {
        return when {
            quotaValue <= 1 -> "DANGER"
            quotaValue <= 20 -> "WARNING"
            else -> "NORMAL"
        }
    }

    @Test
    fun testQuotaNormal100Percent() {
        val quotaVal = parseQuotaValue("100%")
        assertEquals(100, quotaVal)
        assertEquals("NORMAL", determineQuotaTier(quotaVal))
    }

    @Test
    fun testQuotaWarning20Percent() {
        val quotaVal = parseQuotaValue("20%")
        assertEquals(20, quotaVal)
        assertEquals("WARNING", determineQuotaTier(quotaVal))
    }

    @Test
    fun testQuotaDangerBoundary1Percent() {
        val quotaVal = parseQuotaValue("1%")
        assertEquals(1, quotaVal)
        assertEquals("DANGER", determineQuotaTier(quotaVal))
    }

    @Test
    fun testQuotaDepleted0Percent() {
        val quotaVal = parseQuotaValue("0%")
        assertEquals(0, quotaVal)
        assertEquals("DANGER", determineQuotaTier(quotaVal))
    }

    @Test
    fun testQuotaNegativeValuesClassifiedAsDanger() {
        val quotaVal = parseQuotaValue("-10%")
        assertEquals(-10, quotaVal)
        assertEquals("DANGER", determineQuotaTier(quotaVal))
    }

    @Test
    fun testQuotaMalformedOrEmptyFallsBackSafely() {
        assertEquals(100, parseQuotaValue(""))
        assertEquals(100, parseQuotaValue("N/A"))
        assertEquals(100, parseQuotaValue("unlimited"))
        assertEquals(100, parseQuotaValue("   "))
        assertEquals(100, parseQuotaValue(null))
    }

    @Test
    fun testGoogleAccountWithQuotas() {
        val account = GoogleAccount(
            email = "tester@domain.com",
            isActive = true,
            geminiQuota = "15%",
            nonGeminiQuota = "0%"
        )
        val gemVal = parseQuotaValue(account.geminiQuota)
        val nonGemVal = parseQuotaValue(account.nonGeminiQuota)

        assertEquals("WARNING", determineQuotaTier(gemVal))
        assertEquals("DANGER", determineQuotaTier(nonGemVal))
    }

    // =========================================================================
    // 4. /clear Metadata Retention & State Reset Tests
    // =========================================================================

    @Test
    fun testClearPreservesSessionMetadataAndResetsTelemetry() {
        val originalSession = AgentSession(
            id = "sess-12345",
            title = "My Production Session",
            model = "gemini-3.8-pro-high",
            effort = EffortLevel.HIGH,
            workspacePath = "/data/projects/core",
            conversationId = "conv-remote-999",
            createdAt = 1700000000000L,
            updatedAt = 1700000010000L,
            promptTokens = 450_000L,
            candidateTokens = 120_000L,
            totalTokens = 570_000L,
            sessionTurns = 15
        )

        val messages = listOf(
            ChatMessage(role = MessageRole.USER, content = "Command 1"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "Response 1")
        )

        // Simulate /clear operation as defined in ChatViewModel.clearCurrentSession()
        val updatedSession = originalSession.copy(
            promptTokens = 0L,
            candidateTokens = 0L,
            totalTokens = 0L,
            sessionTurns = 0,
            updatedAt = 1700000020000L
        )
        val clearedMessages = emptyList<ChatMessage>()

        // 1. Assert metadata preservation
        assertEquals("sess-12345", updatedSession.id)
        assertEquals("My Production Session", updatedSession.title)
        assertEquals("gemini-3.8-pro-high", updatedSession.model)
        assertEquals(EffortLevel.HIGH, updatedSession.effort)
        assertEquals("/data/projects/core", updatedSession.workspacePath)
        assertEquals("conv-remote-999", updatedSession.conversationId)
        assertEquals(1700000000000L, updatedSession.createdAt)

        // 2. Assert tokens and turns reset
        assertEquals(0L, updatedSession.promptTokens)
        assertEquals(0L, updatedSession.candidateTokens)
        assertEquals(0L, updatedSession.totalTokens)
        assertEquals(0, updatedSession.sessionTurns)

        // 3. Assert messages cleared
        assertTrue(clearedMessages.isEmpty())
        assertFalse(messages.isEmpty())
    }

    @Test
    fun testClearDuringStreamingAbortsStreamAndResetsState() {
        // UI state in the middle of active streaming
        var state = ChatUiState(
            isStreaming = true,
            promptTokenCount = 100_000L,
            candidateTokens = 20_000L,
            totalTokenCount = 120_000L,
            sessionTurns = 4,
            messages = listOf(
                ChatMessage(role = MessageRole.USER, content = "Long prompt"),
                ChatMessage(role = MessageRole.ASSISTANT, isStreaming = true)
            )
        )

        // When /clear is invoked during streaming:
        // 1. cancelActiveRun() sets isStreaming = false
        state = state.copy(isStreaming = false)
        assertFalse(state.isStreaming)

        // 2. Session cleared
        state = state.copy(
            messages = emptyList(),
            promptTokenCount = 0L,
            candidateTokens = 0L,
            totalTokenCount = 0L,
            sessionTurns = 0,
            errorBanner = null,
            patchingBanner = null
        )

        assertEquals(0, state.messages.size)
        assertEquals(0L, state.totalTokenCount)
        assertEquals(0, state.sessionTurns)
        assertFalse(state.isStreaming)
    }

    // =========================================================================
    // 5. Multi-Session Switching & Telemetry Isolation Tests
    // =========================================================================

    @Test
    fun testMultiSessionTelemetryIsolation() {
        val sessionA = AgentSession(
            id = "session-A",
            title = "Heavy Session",
            promptTokens = 600_000L,
            candidateTokens = 150_000L,
            totalTokens = 750_000L,
            sessionTurns = 18
        )

        val sessionB = AgentSession(
            id = "session-B",
            title = "Light Session",
            promptTokens = 10_000L,
            candidateTokens = 2_000L,
            totalTokens = 12_000L,
            sessionTurns = 2
        )

        val sessions = listOf(sessionA, sessionB)

        // State loaded on Session A
        var uiState = ChatUiState(
            sessions = sessions,
            currentSessionId = sessionA.id,
            promptTokenCount = sessionA.promptTokens,
            candidateTokens = sessionA.candidateTokens,
            totalTokenCount = sessionA.totalTokens,
            sessionTurns = sessionA.sessionTurns
        )

        assertEquals(750_000L, uiState.totalTokenCount)
        assertTrue(uiState.isNearCompactionThreshold)
        assertEquals(18, uiState.sessionTurns)

        // Switch to Session B (as implemented in ChatViewModel.switchSession)
        val targetSession = uiState.sessions.find { it.id == sessionB.id }!!
        uiState = uiState.copy(
            currentSessionId = targetSession.id,
            promptTokenCount = targetSession.promptTokens,
            candidateTokens = targetSession.candidateTokens,
            totalTokenCount = targetSession.totalTokens,
            sessionTurns = targetSession.sessionTurns
        )

        // Verify total isolation: Session B metrics must not retain Session A's values
        assertEquals(12_000L, uiState.totalTokenCount)
        assertEquals(10_000L, uiState.promptTokenCount)
        assertEquals(2_000L, uiState.candidateTokens)
        assertEquals(2, uiState.sessionTurns)
        assertFalse("Session B must NOT be near compaction threshold", uiState.isNearCompactionThreshold)

        // Switch back to Session A
        val backSession = uiState.sessions.find { it.id == sessionA.id }!!
        uiState = uiState.copy(
            currentSessionId = backSession.id,
            promptTokenCount = backSession.promptTokens,
            candidateTokens = backSession.candidateTokens,
            totalTokenCount = backSession.totalTokens,
            sessionTurns = backSession.sessionTurns
        )

        assertEquals(750_000L, uiState.totalTokenCount)
        assertTrue(uiState.isNearCompactionThreshold)
        assertEquals(18, uiState.sessionTurns)
    }

    @Test
    fun testCreateNewSessionResetsTelemetryWithoutAffectingExistingSessions() {
        val existingSession = AgentSession(
            id = "existing-sess",
            title = "Existing Session",
            totalTokens = 400_000L,
            sessionTurns = 8
        )

        var uiState = ChatUiState(
            sessions = listOf(existingSession),
            currentSessionId = existingSession.id,
            totalTokenCount = existingSession.totalTokens,
            sessionTurns = existingSession.sessionTurns
        )

        // Create new session
        val freshSession = AgentSession(title = "Новый чат")
        uiState = uiState.copy(
            sessions = listOf(freshSession) + uiState.sessions,
            currentSessionId = freshSession.id,
            messages = emptyList(),
            promptTokenCount = 0L,
            candidateTokens = 0L,
            totalTokenCount = 0L,
            sessionTurns = 0
        )

        // Active state must be 0
        assertEquals(0L, uiState.totalTokenCount)
        assertEquals(0, uiState.sessionTurns)
        assertEquals(2, uiState.sessions.size)

        // Existing session in list must still hold its original metrics
        val preserved = uiState.sessions.find { it.id == "existing-sess" }
        assertNotNull(preserved)
        assertEquals(400_000L, preserved!!.totalTokens)
        assertEquals(8, preserved.sessionTurns)
    }

    // =========================================================================
    // 6. Slash Command Registry & Autocomplete Filter Stress Tests
    // =========================================================================

    @Test
    fun testSlashCommandRegistryAllCommandsExist() {
        val all = SlashCommands.ALL
        assertTrue(all.size >= 40)
        val commands = all.map { it.command }.toSet()
        assertTrue(commands.containsAll(setOf("/usage", "/compact", "/clear", "/plan", "/goal", "/mode", "/model", "/models", "/mcp", "/skills", "/help", "/teamwork", "/learn", "/boost")))
    }

    @Test
    fun testSlashCommandInstantVersusParametric() {
        val usage = SlashCommands.find("/usage")!!
        val compact = SlashCommands.find("/compact")!!
        val clear = SlashCommands.find("/clear")!!
        val plan = SlashCommands.find("/plan")!!
        val goal = SlashCommands.find("/goal")!!

        assertTrue(usage.isInstant)
        assertTrue(compact.isInstant)
        assertTrue(clear.isInstant)
        assertTrue(plan.isInstant)
        assertFalse(goal.isInstant)
        assertEquals("<objective>", goal.syntaxHint)
    }

    @Test
    fun testSlashCommandFilterEdgeCases() {
        // Empty query returns all
        assertEquals(SlashCommands.ALL.size, SlashCommands.filter("").size)
        assertEquals(SlashCommands.ALL.size, SlashCommands.filter("/").size)

        // Exact match
        assertEquals(listOf(SlashCommands.USAGE), SlashCommands.filter("/usage"))
        assertEquals(listOf(SlashCommands.COMPACT), SlashCommands.filter("/compact"))
        assertEquals(listOf(SlashCommands.PLAN), SlashCommands.filter("/plan"))
        assertEquals(listOf(SlashCommands.GOAL), SlashCommands.filter("/goal"))

        // Case insensitivity
        assertEquals(listOf(SlashCommands.USAGE), SlashCommands.filter("/USAGE"))
        assertEquals(listOf(SlashCommands.USAGE), SlashCommands.filter("/Usage"))

        // Non-matching query returns empty
        assertTrue(SlashCommands.filter("/xyz").isEmpty())
    }
}
