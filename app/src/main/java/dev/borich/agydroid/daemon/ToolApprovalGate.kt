package dev.borich.agydroid.daemon

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

data class PendingToolApproval(
    val toolCallId: String,
    val toolName: String,
    val argsJson: String,
    val deferred: CompletableDeferred<Boolean> = CompletableDeferred()
)

/**
 * Asynchronous gate pausing agent loop during ACCEPT_EDITS mode until user confirms.
 */
interface ToolApprovalGate {
    suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
    fun approve(toolCallId: String)
    fun reject(toolCallId: String)
    fun getPendingCount(): Int = 0
    fun clear() {}
}

class DefaultToolApprovalGate : ToolApprovalGate {
    private val pendingCalls = ConcurrentHashMap<String, PendingToolApproval>()

    override suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val pending = PendingToolApproval(toolCallId, toolName, argsJson, deferred)
        pendingCalls[toolCallId] = pending
        return try {
            deferred.await()
        } finally {
            pendingCalls.remove(toolCallId)
        }
    }

    override fun approve(toolCallId: String) {
        val pending = pendingCalls[toolCallId]
        if (pending != null && !pending.deferred.isCompleted) {
            pending.deferred.complete(true)
        }
    }

    override fun reject(toolCallId: String) {
        val pending = pendingCalls[toolCallId]
        if (pending != null && !pending.deferred.isCompleted) {
            pending.deferred.complete(false)
        }
    }

    override fun getPendingCount(): Int = pendingCalls.size

    override fun clear() {
        pendingCalls.values.forEach { pending ->
            if (!pending.deferred.isCompleted) {
                pending.deferred.complete(false)
            }
        }
        pendingCalls.clear()
    }
}
