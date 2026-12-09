package dev.borich.agydroid.existing

import dev.borich.agydroid.daemon.AgyCloudCodeClient
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ModelOption
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.model.isModelSelected
import dev.borich.agydroid.model.modelSupportsEffort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests covering core utility functions in Models.kt and AgyCloudCodeClient.
 */
class AgyModelsAndCloudCodeUnitTest {

    @Test
    fun testIsModelSelectedHandlesEffortSuffixes() {
        // Models with -low, -medium, -high suffixes match the base model
        assertTrue(isModelSelected("gemini-3.8-flash", "gemini-3.8-flash-medium"))
        assertTrue(isModelSelected("gemini-3.8-flash-low", "gemini-3.8-flash-high"))
        assertTrue(isModelSelected("claude-sonnet-4.6", "claude-sonnet-4-6"))
        assertFalse(isModelSelected("gemini-3.8-flash", "claude-sonnet-4.6"))
    }

    @Test
    fun testModelSupportsEffort() {
        assertTrue(modelSupportsEffort("gemini-3.8-flash"))
        assertTrue(modelSupportsEffort("gemini-3.8-pro"))
        assertTrue(modelSupportsEffort("models/gemini-3.8-flash-preview"))
        // Claude and Argon models do not support Gemini effort parameter
        assertFalse(modelSupportsEffort("claude-sonnet-4.6"))
        assertFalse(modelSupportsEffort("gemini-4-argon"))
    }

    @Test
    fun testToolCallInfoEffectiveSummaryExtraction() {
        // Direct toolSummary property
        val tc1 = ToolCallInfo(
            name = "read_file",
            arguments = "{\"path\": \"/sdcard/test.txt\"}",
            toolSummary = "Reading test file"
        )
        assertEquals("Reading test file", tc1.effectiveToolSummary)

        // Extracted from JSON arguments
        val tc2 = ToolCallInfo(
            name = "write_file",
            arguments = "{\"path\": \"/sdcard/test.txt\", \"toolSummary\": \"Writing file from JSON\"}"
        )
        assertEquals("Writing file from JSON", tc2.effectiveToolSummary)

        // Invalid JSON arguments returns null
        val tc3 = ToolCallInfo(
            name = "run_command",
            arguments = "invalid-json"
        )
        assertNull(tc3.effectiveToolSummary)
    }

    @Test
    fun testChatMessageSafeCollections() {
        val msg = ChatMessage(
            role = MessageRole.USER,
            content = "Hello",
            attachments = emptyList(),
            toolCalls = emptyList()
        )
        assertNotNull(msg.safeAttachments)
        assertNotNull(msg.safeToolCalls)
    }

    @Test
    fun testAgyCloudCodeClientIsInternalOrService() {
        assertTrue(AgyCloudCodeClient.isInternalOrService("tab_complete"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("chat_internal"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("audio_speech"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("mquery_service"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("gemini-1.5-pro"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("text-embedding-004"))

        assertFalse(AgyCloudCodeClient.isInternalOrService("gemini-3.8-flash"))
        assertFalse(AgyCloudCodeClient.isInternalOrService("claude-sonnet-4.6"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("gemini-3.1-flash-image"))
        assertTrue(AgyCloudCodeClient.isInternalOrService("gemini-nano-banana-3"))
        assertTrue(modelSupportsEffort("gemini-4-hydrogen-xhigh"))
        assertTrue(modelSupportsEffort("claude-opus-5-5-medium"))
        assertFalse(modelSupportsEffort("gemini-pro-orchestrator-neon"))
    }

    @Test
    fun testAgyCloudCodeClientModelRelevanceRank() {
        val rankFlash = AgyCloudCodeClient.getModelRelevanceRank("gemini-3.8-flash", "Gemini 3.8 Flash")
        val rankSonnet = AgyCloudCodeClient.getModelRelevanceRank("claude-sonnet-4.6", "Claude Sonnet")
        val rankArgon = AgyCloudCodeClient.getModelRelevanceRank("gemini-4-argon", "Gemini 4 Argon")

        assertEquals(1, rankFlash)
        assertEquals(2, rankSonnet)
        assertEquals(99, rankArgon)
    }

    @Test
    fun testAgyCloudCodeClientCleanDisplayName() {
        assertEquals("Gemini 4 Argon", AgyCloudCodeClient.cleanDisplayName("gemini-4-argon", "argon_exp"))
        assertEquals("Claude Sonnet 4.6 (Thinking)", AgyCloudCodeClient.cleanDisplayName("claude-sonnet", "sonnet"))
        assertEquals("Gemini 3.8 Flash", AgyCloudCodeClient.cleanDisplayName("gemini-3.8-flash", "flash-raw"))
    }

    @Test
    fun testAgyCloudCodeClientFilterAndSortModels() {
        val models = listOf(
            ModelOption(id = "tab_jump", displayName = "Tab Jump", description = ""),
            ModelOption(id = "gemini-4-argon", displayName = "Gemini 4 Argon", description = "", isUnavailable = true),
            ModelOption(id = "claude-sonnet", displayName = "Claude Sonnet", description = ""),
            ModelOption(id = "gemini-3.8-flash", displayName = "Gemini 3.8 Flash", description = "")
        )

        val filtered = AgyCloudCodeClient.filterAndSortModels(models)
        val ids = filtered.map { it.id }

        // tab_jump filtered out as service
        assertFalse(ids.contains("tab_jump"))
        // Available flash first, then sonnet, then unavailable argon
        assertEquals("gemini-3.8-flash", ids[0])
        assertEquals("claude-sonnet", ids[1])
        assertEquals("gemini-4-argon", ids[2])
    }
}
