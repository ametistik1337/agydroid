package dev.borich.agydroid.daemon.continuation

import com.google.gson.JsonObject

/**
 * State tracking for multi-leg CloudCode continuation streaming sessions.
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

/**
 * SSE Events for continuation-aware stream flows.
 */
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

/**
 * Interface contract for CloudCode Continuation Protocol Orchestration.
 */
interface ContinuationOrchestrator {
    fun recordCandidate(candidate: JsonObject): Boolean
    fun shouldContinue(): Boolean
    fun cloneRequestWithToken(baseRequest: JsonObject, token: String): JsonObject
    fun handleMidStreamError(error: Exception): Boolean
    fun resetForNewTurn()
    val state: ContinuationState
}

/**
 * Production implementation of ContinuationOrchestrator.
 */
open class DefaultContinuationOrchestrator(
    val maxContinuationAttempts: Int = 10,
    val maxMidStreamRetries: Int = 3
) : ContinuationOrchestrator {
    override val state = ContinuationState()

    override fun recordCandidate(candidate: JsonObject): Boolean {
        val cTok = candidate.get("continuationToken")?.asString
            ?: candidate.get("continuation_token")?.asString
        if (!cTok.isNullOrBlank()) {
            state.latestToken = cTok
            return true
        }
        return false
    }

    override fun shouldContinue(): Boolean {
        return state.isSuppressedMaxTokens &&
                !state.latestToken.isNullOrBlank() &&
                state.legIndex < maxContinuationAttempts
    }

    override fun cloneRequestWithToken(baseRequest: JsonObject, token: String): JsonObject {
        val cloned = baseRequest.deepCopy()
        val innerReq = if (cloned.has("request")) cloned.getAsJsonObject("request") else cloned
        innerReq.addProperty("continuationToken", token)
        return cloned
    }

    override fun handleMidStreamError(error: Exception): Boolean {
        if (state.latestToken != null && state.midStreamRetries < maxMidStreamRetries) {
            state.midStreamRetries++
            return true
        }
        return false
    }

    override fun resetForNewTurn() {
        state.latestToken = null
        state.legIndex = 0
        state.accumulatedPromptTokens = 0
        state.accumulatedCandidateTokens = 0
        state.isSuppressedMaxTokens = false
        state.midStreamRetries = 0
    }
}
