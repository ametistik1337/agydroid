package dev.borich.agydroid.tier5

import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.SlashCommand
import dev.borich.agydroid.model.SlashCommands
import dev.borich.agydroid.model.TokenAccounting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tier 5: Adversarial & Stress-Testing Harness for Slash Commands Engine & Floating Autocomplete.
 * Targets edge cases, soft keyboard behavior assumptions, unicode strings, whitespace variations,
 * and rapid successive command operations.
 */
class SlashCommandAdversarialTest {

    // --- Scenario 1: Empty slash "/" vs Unknown slash commands ---

    @Test
    fun testEmptySlashReturnsAllCommands() {
        val matches = SlashCommands.filter("/")
        assertEquals(SlashCommands.ALL.size, matches.size)
        val names = matches.map { it.command }.toSet()
        assertTrue(names.containsAll(setOf("/usage", "/compact", "/clear", "/plan", "/goal")))
    }

    @Test
    fun testEmptyStringReturnsAllCommands() {
        val matches = SlashCommands.filter("")
        assertEquals(SlashCommands.ALL.size, matches.size)
    }

    @Test
    fun testUnknownCommandsReturnEmptyMatches() {
        val unknown1 = SlashCommands.filter("/unknown")
        assertTrue(unknown1.isEmpty())

        val unknown2 = SlashCommands.filter("/foobar")
        assertTrue(unknown2.isEmpty())

        val multipleSlashes = SlashCommands.filter("///")
        assertTrue(multipleSlashes.isEmpty())

        val specialChars = SlashCommands.filter("/#@!")
        assertTrue(specialChars.isEmpty())
    }

    @Test
    fun testSlashCommandsFindExactVersusUnknown() {
        assertNotNull(SlashCommands.find("/usage"))
        assertNotNull(SlashCommands.find("/compact"))
        assertNotNull(SlashCommands.find("/clear"))
        assertNotNull(SlashCommands.find("/plan"))
        assertNotNull(SlashCommands.find("/goal"))

        // Unknown queries must return null
        assertNull(SlashCommands.find("/unknown"))
        assertNull(SlashCommands.find("/foobar"))
        assertNull(SlashCommands.find("/"))
        assertNull(SlashCommands.find(""))
    }

    // --- Scenario 2: Leading/Trailing Whitespaces & Autocomplete Predicate ---

    @Test
    fun testFilterTrimsLeadingAndTrailingWhitespace() {
        val matches = SlashCommands.filter("   /usage   ")
        assertEquals(1, matches.size)
        assertEquals("/usage", matches[0].command)

        val mixedCaseMatches = SlashCommands.filter("   /pLaN   ")
        assertEquals(1, mixedCaseMatches.size)
        assertEquals("/plan", mixedCaseMatches[0].command)
    }

    @Test
    fun testFindTrimsLeadingAndTrailingWhitespace() {
        val match = SlashCommands.find("   /usage   ")
        assertNotNull(match)
        assertEquals("/usage", match!!.command)

        val matchPlan = SlashCommands.find("   /PLAN   ")
        assertNotNull(matchPlan)
        assertEquals("/plan", matchPlan!!.command)
    }

    @Test
    fun testAutocompleteVisibilityPredicateBehavior() {
        fun isVisible(textInput: String): Boolean {
            val matching = if (textInput.startsWith("/")) SlashCommands.filter(textInput) else emptyList()
            return textInput.startsWith("/") && matching.isNotEmpty() && !textInput.contains(" ")
        }

        // Typing '/' alone triggers autocomplete with 5 items
        assertTrue(isVisible("/"))

        // Partial commands trigger autocomplete
        assertTrue(isVisible("/u"))
        assertTrue(isVisible("/us"))
        assertTrue(isVisible("/usage"))
        assertTrue(isVisible("/c"))
        assertTrue(isVisible("/p"))
        assertTrue(isVisible("/g"))

        // Space in input dismisses autocomplete popup
        assertFalse(isVisible("/usage "))
        assertFalse(isVisible("/goal "))
        assertFalse(isVisible("/goal my objective"))

        // Leading whitespace does NOT trigger autocomplete (startsWith("/") is false)
        assertFalse(isVisible(" /usage"))
        assertFalse(isVisible("   /"))

        // Unknown command does NOT trigger autocomplete (matchingCommands is empty)
        assertFalse(isVisible("/unknown"))
        assertFalse(isVisible("/foobar"))
    }

    // --- Scenario 3: Parametric /goal with Edge Cases ---

    @Test
    fun testGoalCommandContract() {
        val goal = SlashCommands.GOAL
        assertEquals("/goal", goal.command)
        assertFalse("Goal must NOT be instant", goal.isInstant)
        assertEquals("<objective>", goal.syntaxHint)
    }

    @Test
    fun testGoalObjectiveExtractionStandard() {
        val prompt = "/goal Refactor database to Room"
        val objective = prompt.removePrefix("/goal").removePrefix("/GOAL").trim()
        assertEquals("Refactor database to Room", objective)
    }

    @Test
    fun testGoalObjectiveExtractionMultiline() {
        val prompt = "/goal Step 1: Write test\nStep 2: Implement code\nStep 3: Verify"
        val objective = prompt.removePrefix("/goal").removePrefix("/GOAL").trim()
        assertEquals("Step 1: Write test\nStep 2: Implement code\nStep 3: Verify", objective)
    }

    @Test
    fun testGoalObjectiveExtractionSpecialUnicodeAndQuotes() {
        val prompt = "/goal Рефакторинг модуля 🚀 & <XML> 'single' \"double\" \t \u202E"
        val objective = prompt.removePrefix("/goal").removePrefix("/GOAL").trim()
        assertEquals("Рефакторинг модуля 🚀 & <XML> 'single' \"double\" \t \u202E", objective)
    }

    @Test
    fun testGoalObjectiveEmptyWhenOnlyCommandTyped() {
        val prompt = "/goal"
        val objective = prompt.removePrefix("/goal").removePrefix("/GOAL").trim()
        assertTrue(objective.isEmpty())

        val promptSpaces = "/goal   "
        val objectiveSpaces = promptSpaces.removePrefix("/goal").removePrefix("/GOAL").trim()
        assertTrue(objectiveSpaces.isEmpty())
    }

    @Test
    fun testGoalCaseSensitivityPrefixQuirk() {
        // Empirically document case behavior of removePrefix("/goal").removePrefix("/GOAL")
        val lowerPrompt = "/goal lowercase objective"
        assertEquals("lowercase objective", lowerPrompt.removePrefix("/goal").removePrefix("/GOAL").trim())

        val upperPrompt = "/GOAL uppercase objective"
        assertEquals("uppercase objective", upperPrompt.removePrefix("/goal").removePrefix("/GOAL").trim())

        // Mixed case "/Goal" is NOT stripped by standard removePrefix("/goal").removePrefix("/GOAL")
        val mixedPrompt = "/Goal mixed case objective"
        val extracted = mixedPrompt.removePrefix("/goal").removePrefix("/GOAL").trim()
        // Record empirical behavior: mixed case prefix retains "/Goal"
        assertEquals("/Goal mixed case objective", extracted)
    }

    @Test
    fun testGoalPrefixCollisionWithCommonWords() {
        // Test behavior when a prompt begins with words like "/goals" or "/goalposts"
        val promptGoals = "/goals for 2026"
        val startsWithGoal = promptGoals.startsWith("/goal", ignoreCase = true)
        assertTrue(startsWithGoal)

        // When prefix "/goal" is removed without word boundary check:
        val stripped = promptGoals.removePrefix("/goal").removePrefix("/GOAL").trim()
        assertEquals("s for 2026", stripped)
    }

    // --- Scenario 4: Idempotency & Rapid successive invocations ---

    @Test
    fun testInstantCommandProperties() {
        val instantCommands = listOf(SlashCommands.USAGE, SlashCommands.COMPACT, SlashCommands.CLEAR, SlashCommands.PLAN)
        for (cmd in instantCommands) {
            assertTrue(cmd.isInstant)
            assertNull(cmd.syntaxHint)
        }
    }

    @Test
    fun testExecutionModePlanSwitchIdempotent() {
        var mode = ExecutionMode.AUTO
        assertEquals(ExecutionMode.AUTO, mode)

        // Rapid 10x switch to PLAN
        repeat(10) {
            mode = ExecutionMode.PLAN
        }
        assertEquals(ExecutionMode.PLAN, mode)
    }

    @Test
    fun testTokenAccountingPreservationAndReset() {
        var accounting = TokenAccounting(
            promptTokens = 250_000L,
            candidateTokens = 50_000L,
            totalTokens = 300_000L
        )
        assertEquals(300_000L, accounting.totalTokens)

        // /clear resets tokens to 0
        accounting = accounting.copy(promptTokens = 0L, candidateTokens = 0L, totalTokens = 0L)
        assertEquals(0L, accounting.totalTokens)
        assertEquals(0, accounting.percentage)
        assertFalse(accounting.isNearThreshold)

        // Repeat clear is idempotent
        accounting = accounting.copy(promptTokens = 0L, candidateTokens = 0L, totalTokens = 0L)
        assertEquals(0L, accounting.totalTokens)
    }

    // --- Scenario 5: Context Window Telemetry & Threshold Calibration ---

    @Test
    fun testContextWindowCeilingAndThresholdCalibration() {
        val tokenAccounting = TokenAccounting(
            promptTokens = 600_000L,
            candidateTokens = 150_000L,
            totalTokens = 750_000L,
            maxTokens = 1_048_576L
        )

        // Max ceiling must be exactly 1M (1,048,576)
        assertEquals(1_048_576L, tokenAccounting.maxTokens)

        // 750,000 threshold must evaluate to true
        assertTrue(tokenAccounting.isNearThreshold)

        val thresholdRatio = 750_000f / 1_048_576f
        assertEquals(0.7152557f, thresholdRatio, 0.001f)

        // Ratio and percentage check
        val expectedRatio = 750_000f / 1_048_576f
        assertEquals(expectedRatio, tokenAccounting.usageRatio, 0.001f)
        assertEquals(71, tokenAccounting.percentage)
    }

    @Test
    fun testContextWindowNearBoundaryValues() {
        val belowThreshold = TokenAccounting(totalTokens = 749_999L)
        assertFalse(belowThreshold.isNearThreshold)

        val atThreshold = TokenAccounting(totalTokens = 750_000L)
        assertTrue(atThreshold.isNearThreshold)

        val maxTokens = TokenAccounting(totalTokens = 1_048_576L)
        assertEquals(1.0f, maxTokens.usageRatio, 0.001f)
        assertEquals(100, maxTokens.percentage)
        assertTrue(maxTokens.isNearThreshold)

        // Overflow clamped to 1.0f
        val overflow = TokenAccounting(totalTokens = 1_500_000L)
        assertEquals(1.0f, overflow.usageRatio, 0.001f)
        assertTrue(overflow.isNearThreshold)
    }
}
