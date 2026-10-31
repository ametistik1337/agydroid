package dev.borich.agydroid.harness

import dev.borich.agydroid.contract.PendingApproval
import dev.borich.agydroid.contract.ToolApprovalGate
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

class InMemoryToolApprovalGate : ToolApprovalGate {
    private val pendingCalls = ConcurrentHashMap<String, PendingApproval>()

    override suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val pending = PendingApproval(toolCallId, toolName, argsJson, deferred)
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

    fun getPendingApproval(toolCallId: String): PendingApproval? = pendingCalls[toolCallId]

    fun getFirstPendingCallId(): String? = pendingCalls.keys().toList().firstOrNull()
}
