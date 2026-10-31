package dev.borich.agydroid.contract

import dev.borich.agydroid.model.ChatMessage

/**
 * Interface contract for Context Window Compaction Engine (PROJECT.md § Interface Contracts).
 */
data class TokenAccounting(
    val promptTokens: Long,
    val candidateTokens: Long,
    val totalTokens: Long,
    val maxTokens: Long = 1_048_576L
) {
    val utilizationPercent: Float
        get() = (totalTokens.toFloat() / maxTokens.toFloat()) * 100f

    val isThresholdReached: Boolean
        get() = totalTokens >= 750_000L
}

data class CompactionResult(
    val compacted: Boolean,
    val originalTurnCount: Int,
    val remainingTurnCount: Int,
    val summary: String? = null,
    val tokensBefore: Long,
    val tokensAfter: Long
)

interface CompactionEngine {
    val thresholdTokens: Long get() = 750_000L
    val targetKeepTurns: Int get() = 4

    suspend fun maybeCompact(
        conversationId: String,
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult

    suspend fun forceCompact(
        conversationId: String,
        history: List<ChatMessage>
    ): CompactionResult
}
