package dev.borich.agydroid.harness

import com.google.gson.JsonObject
import dev.borich.agydroid.contract.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * In-memory test double and simulation harness for CloudCode Continuation Streaming Protocol (Feature F25).
 */
class ContinuationStreamHarness(
    val maxContinuationAttempts: Int = 10,
    val maxMidStreamRetries: Int = 3,
    val midStreamRetryBaseBackoffMs: Long = 50L // fast for unit tests
) : ContinuationOrchestratorContract {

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

    data class MockLegChunk(
        val textDelta: String? = null,
        val thoughtDelta: String? = null,
        val toolCall: Pair<String, String>? = null, // name to args
        val promptTokens: Long = 0,
        val candidateTokens: Long = 0,
        val continuationToken: String? = null,
        val finishReason: String? = null,
        val simulatedException: Exception? = null
    )

    data class MockLeg(
        val chunks: List<MockLegChunk>
    )

    /**
     * Executes multi-leg streaming across the provided planned mock legs.
     */
    fun simulateStreamWithContinuation(
        legs: List<MockLeg>
    ): Flow<ContinuationSseEvent> = flow {
        var currentLeg = 0
        var continueStreaming = true

        while (continueStreaming && currentLeg < legs.size && currentLeg < maxContinuationAttempts) {
            val leg = legs[currentLeg]
            state.legIndex = currentLeg + 1
            var legFinishReason: String? = null

            for (chunk in leg.chunks) {
                // Simulate mid-stream exception if specified
                if (chunk.simulatedException != null) {
                    if (handleMidStreamError(chunk.simulatedException)) {
                        val backoff = midStreamRetryBaseBackoffMs * (1L shl (state.midStreamRetries - 1))
                        delay(backoff)
                        emit(ContinuationSseEvent.Error("Resuming stream from checkpoint: ${chunk.simulatedException.message}", isTransient = true))
                        continue
                    } else {
                        emit(ContinuationSseEvent.Error("Stream fatal error: ${chunk.simulatedException.message}", isTransient = false))
                        return@flow
                    }
                }

                chunk.textDelta?.let { emit(ContinuationSseEvent.TextDelta(it)) }
                chunk.thoughtDelta?.let { emit(ContinuationSseEvent.ThoughtDelta(it)) }
                chunk.toolCall?.let {
                    emit(ContinuationSseEvent.ToolCall("call_${System.currentTimeMillis()}", it.first, it.second))
                }

                if (chunk.promptTokens > 0 || chunk.candidateTokens > 0) {
                    state.accumulatedPromptTokens = maxOf(state.accumulatedPromptTokens, chunk.promptTokens)
                    state.accumulatedCandidateTokens += chunk.candidateTokens
                    emit(
                        ContinuationSseEvent.UsageUpdate(
                            state.accumulatedPromptTokens,
                            state.accumulatedCandidateTokens,
                            state.totalTokens
                        )
                    )
                }

                if (!chunk.continuationToken.isNullOrBlank()) {
                    state.latestToken = chunk.continuationToken
                }

                if (chunk.finishReason != null) {
                    legFinishReason = chunk.finishReason
                }
            }

            // Leg termination logic
            if (legFinishReason == "MAX_TOKENS" && !state.latestToken.isNullOrBlank()) {
                state.isSuppressedMaxTokens = true
                emit(ContinuationSseEvent.LegBoundary(state.legIndex, "MAX_TOKENS", state.latestToken!!))
                currentLeg++
            } else {
                state.isSuppressedMaxTokens = false
                continueStreaming = false
                emit(
                    ContinuationSseEvent.Finished(
                        finishReason = legFinishReason ?: "STOP",
                        promptTokens = state.accumulatedPromptTokens,
                        candidateTokens = state.accumulatedCandidateTokens,
                        totalTokens = state.totalTokens,
                        totalLegs = state.legIndex
                    )
                )
            }
        }

        // If loop terminated due to reaching maxContinuationAttempts
        if (continueStreaming && currentLeg >= maxContinuationAttempts) {
            emit(
                ContinuationSseEvent.Finished(
                    finishReason = "MAX_TOKENS",
                    promptTokens = state.accumulatedPromptTokens,
                    candidateTokens = state.accumulatedCandidateTokens,
                    totalTokens = state.totalTokens,
                    totalLegs = currentLeg
                )
            )
        }
    }
}
