package dev.borich.agydroid.harness

import dev.borich.agydroid.contract.CompactionEngine
import dev.borich.agydroid.contract.CompactionResult
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole

class StandardCompactionEngine(
    override val thresholdTokens: Long = 750_000L,
    override val targetKeepTurns: Int = 4
) : CompactionEngine {

    override suspend fun maybeCompact(
        conversationId: String,
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult {
        if (currentTokens < thresholdTokens) {
            return CompactionResult(
                compacted = false,
                originalTurnCount = history.size,
                remainingTurnCount = history.size,
                summary = null,
                tokensBefore = currentTokens,
                tokensAfter = currentTokens
            )
        }

        return performCompaction(currentTokens, history)
    }

    override suspend fun forceCompact(
        conversationId: String,
        history: List<ChatMessage>
    ): CompactionResult {
        val estimatedTokens = estimateTokens(history)
        return performCompaction(estimatedTokens, history)
    }

    private fun performCompaction(
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult {
        if (history.size <= targetKeepTurns) {
            // Not enough turns to prune while retaining targetKeepTurns
            return CompactionResult(
                compacted = false,
                originalTurnCount = history.size,
                remainingTurnCount = history.size,
                summary = null,
                tokensBefore = currentTokens,
                tokensAfter = currentTokens
            )
        }

        val splitIndex = history.size - targetKeepTurns
        val turnsToCompact = history.subList(0, splitIndex)
        val turnsToKeep = history.subList(splitIndex, history.size)

        val summaryContent = buildString {
            appendLine("<summary>")
            appendLine("Compressed session history (${turnsToCompact.size} historical turns):")
            turnsToCompact.forEachIndexed { idx, msg ->
                val snippet = msg.content.take(80).replace("\n", " ")
                appendLine("- Turn ${idx + 1} [${msg.role}]: $snippet")
            }
            appendLine("Preserved active state and decisions.")
            append("</summary>")
        }

        // Retained tokens = token fraction of kept turns + summary overhead (~500 tokens)
        val compressionRatio = targetKeepTurns.toDouble() / history.size.toDouble()
        val tokensAfter = (currentTokens * compressionRatio).toLong().coerceAtLeast(1000L) + 500L

        return CompactionResult(
            compacted = true,
            originalTurnCount = history.size,
            remainingTurnCount = turnsToKeep.size + 1, // kept turns + 1 summary turn
            summary = summaryContent,
            tokensBefore = currentTokens,
            tokensAfter = tokensAfter
        )
    }

    private fun estimateTokens(history: List<ChatMessage>): Long {
        var charCount = 0L
        for (m in history) {
            charCount += m.content.length
            m.safeToolCalls.forEach {
                charCount += it.name.length + it.arguments.length + (it.output?.length ?: 0)
            }
        }
        return (charCount / 4L).coerceAtLeast(100L)
    }
}
