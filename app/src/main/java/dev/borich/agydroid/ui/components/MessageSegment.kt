package dev.borich.agydroid.ui.components

import dev.borich.agydroid.model.ToolCallInfo

/**
 * Represents a chronological slice of an assistant message, allowing
 * interleaving of assistant text commentary and tool call executions.
 */
sealed interface MessageSegment {
    data class Text(
        val content: String,
        val isStreaming: Boolean = false
    ) : MessageSegment

    data class ToolCluster(
        val tools: List<ToolCallInfo>
    ) : MessageSegment
}

/**
 * Partitions message text and tool calls into chronological segments.
 *
 * Rules:
 * 1. If tool calls are interleaved across text generation, render them right where they occurred:
 *    Text(1) -> Tools(1) -> Text(2) -> Tools(2) -> ...
 * 2. If all tool calls are in a single batch without text preceding them (e.g. executed at offset 0
 *    or legacy session with contentOffset <= 0), stack them at the bottom of the response, NOT at the top:
 *    Text -> Tools (bottom)
 * 3. Consecutive tools without non-blank text between them are grouped into a single ToolCluster.
 */
fun partitionMessageSegments(
    content: String,
    toolCalls: List<ToolCallInfo>,
    isStreaming: Boolean
): List<MessageSegment> {
    if (toolCalls.isEmpty()) {
        return if (content.isNotEmpty() || isStreaming) {
            listOf(MessageSegment.Text(content, isStreaming))
        } else {
            emptyList()
        }
    }

    if (content.isEmpty()) {
        val result = mutableListOf<MessageSegment>(MessageSegment.ToolCluster(toolCalls))
        if (isStreaming) {
            result.add(MessageSegment.Text("", isStreaming = true))
        }
        return result
    }

    // Check if any tool has a recorded offset > 0
    val hasValidOffsets = toolCalls.any { it.contentOffset > 0 }
    if (!hasValidOffsets) {
        // All tools occurred before text or legacy session without offsets.
        // Stack at the bottom of the answer.
        val result = mutableListOf<MessageSegment>()
        result.add(MessageSegment.Text(content, isStreaming = false))
        result.add(MessageSegment.ToolCluster(toolCalls))
        if (isStreaming) {
            result.add(MessageSegment.Text("", isStreaming = true))
        }
        return result
    }

    // Cluster contiguous tool calls that don't have non-blank text between them
    data class RawCluster(
        val offset: Int,
        val tools: MutableList<ToolCallInfo>
    )

    val clusters = mutableListOf<RawCluster>()
    for (tool in toolCalls) {
        val rawOffset = if (tool.contentOffset >= 0) tool.contentOffset else 0
        val clampedOffset = rawOffset.coerceIn(0, content.length)

        if (clusters.isEmpty()) {
            clusters.add(RawCluster(clampedOffset, mutableListOf(tool)))
        } else {
            val last = clusters.last()
            val textBetween = if (clampedOffset > last.offset) {
                content.substring(last.offset, clampedOffset)
            } else ""

            if (textBetween.isBlank()) {
                last.tools.add(tool)
            } else {
                clusters.add(RawCluster(clampedOffset, mutableListOf(tool)))
            }
        }
    }

    // If there is only one cluster, and there is no non-blank text before it:
    // It is a single batch before all text -> stack at the bottom!
    if (clusters.size == 1 && content.substring(0, clusters.first().offset).isBlank()) {
        val result = mutableListOf<MessageSegment>()
        result.add(MessageSegment.Text(content, isStreaming = false))
        result.add(MessageSegment.ToolCluster(clusters.first().tools))
        if (isStreaming) {
            result.add(MessageSegment.Text("", isStreaming = true))
        }
        return result
    }

    // Interleave text and tool clusters chronologically
    val segments = mutableListOf<MessageSegment>()
    var currentPos = 0

    for (cluster in clusters) {
        if (cluster.offset > currentPos) {
            val textChunk = content.substring(currentPos, cluster.offset)
            if (textChunk.isNotBlank()) {
                segments.add(MessageSegment.Text(textChunk, isStreaming = false))
            }
            currentPos = cluster.offset
        }
        segments.add(MessageSegment.ToolCluster(cluster.tools))
    }

    if (currentPos < content.length) {
        val trailing = content.substring(currentPos)
        if (trailing.isNotBlank()) {
            segments.add(MessageSegment.Text(trailing, isStreaming = isStreaming))
        } else if (isStreaming) {
            segments.add(MessageSegment.Text("", isStreaming = true))
        }
    } else if (isStreaming) {
        segments.add(MessageSegment.Text("", isStreaming = true))
    }

    return segments
}
