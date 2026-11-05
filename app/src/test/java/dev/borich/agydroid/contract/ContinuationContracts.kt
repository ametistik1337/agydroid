package dev.borich.agydroid.contract

import com.google.gson.JsonObject

/**
 * Interface contract for CloudCode Continuation Protocol (PROJECT.md § Interface Contracts).
 */
data class ContinuationState(
    var latestToken: String? = null,
    var legIndex: Int = 0,
    var accumulatedPromptTokens: Long = 0,
    var accumulatedCandidateTokens: Long = 0,
    var isSuppressedMaxTokens: Boolean = false,
    var midStreamRetries: Int = 0
) {
    val totalTokens: Long
        get() = accumulatedPromptTokens + accumulatedCandidateTokens
}

sealed class ContinuationSseEvent {
    data class TextDelta(val text: String) : ContinuationSseEvent()
    data class ThoughtDelta(val thought: String) : ContinuationSseEvent()
    data class ToolCall(val callId: String, val toolName: String, val argumentsJson: String) : ContinuationSseEvent()
    data class UsageUpdate(val promptTokens: Long, val candidateTokens: Long, val totalTokens: Long) : ContinuationSseEvent()
    data class LegBoundary(val legIndex: Int, val suppressedFinishReason: String, val continuationToken: String) : ContinuationSseEvent()
    data class Finished(
        val finishReason: String,
        val promptTokens: Long,
        val candidateTokens: Long,
        val totalTokens: Long,
        val totalLegs: Int
    ) : ContinuationSseEvent()
    data class Error(val message: String, val isTransient: Boolean = false) : ContinuationSseEvent()
}

interface ContinuationOrchestratorContract {
    fun recordCandidate(candidate: JsonObject): Boolean
    fun shouldContinue(): Boolean
    fun cloneRequestWithToken(baseRequest: JsonObject, token: String): JsonObject
    fun handleMidStreamError(error: Exception): Boolean
    fun resetForNewTurn()
    val state: ContinuationState
}
