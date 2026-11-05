package dev.borich.agydroid.daemon.subagents

import dev.borich.agydroid.model.ExecutionMode

/**
 * Status of a subagent background task lifecycle.
 */
enum class SubagentStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

/**
 * Specification for launching a subagent instance via invoke_subagent.
 */
data class SubagentSpec(
    val typeName: String,
    val role: String = "general",
    val prompt: String,
    val workspace: String = "inherit",
    val model: String? = null,
    val executionMode: ExecutionMode = ExecutionMode.AUTO,
    val runAsTask: Boolean = true
)

/**
 * Active or completed subagent task representation for runtime tracking and UI presentation.
 */
data class SubagentTask(
    val id: String,
    val typeName: String,
    val role: String,
    val prompt: String,
    val parentConversationId: String,
    val conversationId: String,
    val workspace: String,
    val model: String?,
    val executionMode: ExecutionMode,
    val status: SubagentStatus,
    val isRunning: Boolean,
    val logs: List<String> = emptyList(),
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
)

/**
 * Metadata and prompt definition for a registered subagent archetype.
 */
data class SubagentSpecInfo(
    val archetype: String,
    val role: String,
    val description: String,
    val defaultModelTier: String = "heavy",
    val systemPromptTemplate: String,
    val toolGroups: List<String> = emptyList(),
    val isBuiltin: Boolean = false,
    val isHidden: Boolean = false,
    val allowedTools: List<String> = emptyList(),
    val enableWriteTools: Boolean = false,
    val enableSubagentTools: Boolean = false,
    val enableMcpTools: Boolean = false
)

/**
 * Reactive wakeup events emitted on SubagentEventBus to resume parent execution without active polling.
 */
sealed class WakeupEvent {
    data class SubagentFinished(
        val taskId: String,
        val typeName: String,
        val parentConversationId: String,
        val status: SubagentStatus,
        val report: String
    ) : WakeupEvent()

    data class MessageReceived(
        val senderConversationId: String,
        val recipientConversationId: String,
        val message: String
    ) : WakeupEvent()

    data class ScheduleTrigger(
        val taskId: String,
        val conversationId: String,
        val notification: String,
        val isCron: Boolean,
        val iteration: Int
    ) : WakeupEvent()
}
