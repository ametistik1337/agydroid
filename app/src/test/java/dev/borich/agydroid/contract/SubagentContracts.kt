package dev.borich.agydroid.contract

import com.google.gson.JsonObject
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.flow.StateFlow

/**
 * Interface contract for Subagent Orchestration Engine (PROJECT.md § Interface Contracts).
 */
enum class SubagentStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class SubagentSpec(
    val typeName: String,
    val role: String = "general",
    val prompt: String,
    val workspace: String = "inherit",
    val model: String? = null,
    val executionMode: ExecutionMode = ExecutionMode.AUTO,
    val runAsTask: Boolean = true
)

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
    val error: String? = null
)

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
}

interface SubagentManagerContract {
    val tasksFlow: StateFlow<List<SubagentTask>>
    suspend fun invokeSubagent(parentConvId: String, entriesJson: String): String
    suspend fun manageSubagents(parentConvId: String, action: String, conversationIds: List<String>): String
    suspend fun defineSubagent(name: String, description: String, prompt: String, toolGroups: List<String>): String
    suspend fun sendMessage(senderConvId: String, recipientConvId: String, message: String): String
    fun cancelSubagent(taskId: String)
}

class SubagentRegistryContract {
    companion object {
        val BUILTIN_ARCHETYPES = listOf(
            "research",
            "DeepCoder",
            "DeepInvestigator",
            "teamwork_preview",
            "self"
        )
    }

    private val customSpecs = mutableMapOf<String, SubagentSpecInfo>()

    fun isRegistered(typeName: String): Boolean {
        return BUILTIN_ARCHETYPES.any { it.equals(typeName, ignoreCase = true) } ||
                customSpecs.containsKey(typeName.lowercase())
    }

    fun register(name: String, info: SubagentSpecInfo) {
        val sanitized = sanitizeBranchName(name)
        customSpecs[sanitized.lowercase()] = info
    }

    fun get(name: String): SubagentSpecInfo? = customSpecs[name.lowercase()]

    fun sanitizeBranchName(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
    }
}
