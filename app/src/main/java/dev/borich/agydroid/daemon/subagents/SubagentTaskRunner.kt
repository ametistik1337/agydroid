package dev.borich.agydroid.daemon.subagents

import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Pluggable executor interface for running a subagent task.
 * In production, delegates to NativeAgentEngine.streamPrompt.
 * In tests, can execute custom simulation logic.
 */
fun interface SubagentExecutor {
    suspend fun execute(
        task: SubagentTask,
        onLog: (String) -> Unit
    ): String
}

/**
 * Production implementation of SubagentExecutor delegating to NativeAgentEngine.streamPrompt.
 */
class DefaultNativeSubagentExecutor(
    private val engineProvider: () -> NativeAgentEngine?
) : SubagentExecutor {
    override suspend fun execute(task: SubagentTask, onLog: (String) -> Unit): String {
        val engine = engineProvider()
        if (engine != null) {
            var fullResponse = ""
            try {
                engine.streamPrompt(
                    prompt = task.prompt,
                    attachments = emptyList(),
                    model = task.model ?: dev.borich.agydroid.daemon.AgyProcessManager.DEFAULT_MODEL_ID,
                    workspace = task.workspace,
                    conversationId = task.conversationId,
                    executionMode = task.executionMode
                ).collect { envelope ->
                    envelope.stepUpdate?.let { update ->
                        update.textDelta?.let { fullResponse += it }
                        update.toolSummary?.let { onLog("Tool: $it") }
                        update.toolName?.let { onLog("Running tool: $it") }
                    }
                    envelope.result?.let { res ->
                        if (!res.response.isNullOrBlank()) {
                            fullResponse = res.response
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                onLog("Execution error: ${e.message}")
                throw e
            }
            return fullResponse.ifBlank { "Subagent [${task.typeName}] completed execution." }
        } else {
            // Standalone fallback (matches harness behavior for tests without full engine)
            return "Subagent [${task.typeName}] completed task for prompt: ${task.prompt.take(40)}..."
        }
    }
}

/**
 * Asynchronous background coroutine task runner for the Subagent Engine.
 * Features:
 * - CoroutineScope with SupervisorJob and Dispatchers.IO
 * - Concurrency control via Semaphore(maxConcurrentTasks)
 * - Nesting depth control via maxNestingDepth
 * - Full lifecycle state transitions (PENDING -> RUNNING -> COMPLETED / CANCELLED / FAILED)
 * - Isolated execution with dedicated conversationId, task log buffering, and Job.cancel() cancellation.
 */
class SubagentTaskRunner(
    val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    val maxConcurrentTasks: Int = 4,
    val maxNestingDepth: Int = 3,
    val eventBus: SubagentEventBus? = null,
    private val executor: SubagentExecutor = DefaultNativeSubagentExecutor { null }
) {
    private val concurrencySemaphore = Semaphore(maxConcurrentTasks)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val taskLogs = ConcurrentHashMap<String, MutableList<String>>()

    /**
     * Calculates nesting depth by traversing the tree of parent conversation IDs.
     */
    fun calculateNestingDepth(convId: String, allTasks: Collection<SubagentTask>): Int {
        var depth = 0
        val visited = HashSet<String>()
        var current = allTasks.firstOrNull { it.conversationId == convId }
        while (current != null && visited.add(current.conversationId)) {
            depth++
            val parentId = current.parentConversationId
            current = allTasks.firstOrNull { it.conversationId == parentId }
        }
        return depth
    }

    /**
     * Validates that spawning another subagent will not violate nesting depth or concurrency limits.
     */
    fun checkCanSpawn(
        parentConvId: String,
        allTasks: Collection<SubagentTask>
    ) {
        val currentDepth = calculateNestingDepth(parentConvId, allTasks)
        if (currentDepth >= maxNestingDepth) {
            throw IllegalStateException("Maximum subagent nesting depth ($maxNestingDepth) exceeded")
        }

        val runningCount = allTasks.count { it.isRunning }
        if (runningCount >= maxConcurrentTasks) {
            throw IllegalStateException("Max concurrent subagent limit reached ($maxConcurrentTasks)")
        }
    }

    /**
     * Launches a subagent task in a background coroutine with lifecycle tracking.
     */
    fun launchTask(
        task: SubagentTask,
        onTaskUpdate: (SubagentTask) -> Unit
    ): Job {
        val initialLogs = taskLogs.getOrPut(task.id) {
            task.logs.toMutableList()
        }

        val job = scope.launch {
            activeJobs[task.id] = coroutineContext.job
            try {
                // Wait for semaphore permit if slots are occupied
                concurrencySemaphore.withPermit {
                    val runningTask = task.copy(
                        status = SubagentStatus.RUNNING,
                        isRunning = true,
                        logs = initialLogs.toList()
                    )
                    onTaskUpdate(runningTask)
                    eventBus?.updateTask(runningTask)

                    // Execute subagent work
                    val report = executor.execute(runningTask) { logMessage ->
                        appendLog(task.id, logMessage)
                        onTaskUpdate(task.copy(logs = getLogs(task.id)))
                    }

                    // Completed successfully
                    appendLog(task.id, "Completed successfully.")
                    val completedTask = task.copy(
                        status = SubagentStatus.COMPLETED,
                        isRunning = false,
                        logs = getLogs(task.id),
                        completedAt = System.currentTimeMillis()
                    )
                    onTaskUpdate(completedTask)
                    eventBus?.emitSubagentFinished(
                        taskId = task.id,
                        typeName = task.typeName,
                        parentConversationId = task.parentConversationId,
                        status = SubagentStatus.COMPLETED,
                        report = report
                    )
                }
            } catch (ce: CancellationException) {
                appendLog(task.id, "Terminated: ${ce.message ?: "Task cancelled"}")
                val cancelledTask = task.copy(
                    status = SubagentStatus.CANCELLED,
                    isRunning = false,
                    logs = getLogs(task.id),
                    completedAt = System.currentTimeMillis()
                )
                onTaskUpdate(cancelledTask)
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    eventBus?.emitSubagentFinished(
                        taskId = task.id,
                        typeName = task.typeName,
                        parentConversationId = task.parentConversationId,
                        status = SubagentStatus.CANCELLED,
                        report = "Terminated: ${ce.message ?: "Task cancelled"}"
                    )
                }
                throw ce
            } catch (e: Throwable) {
                appendLog(task.id, "Failed: ${e.message}")
                val failedTask = task.copy(
                    status = SubagentStatus.FAILED,
                    isRunning = false,
                    error = e.message,
                    logs = getLogs(task.id),
                    completedAt = System.currentTimeMillis()
                )
                onTaskUpdate(failedTask)
                eventBus?.emitSubagentFinished(
                    taskId = task.id,
                    typeName = task.typeName,
                    parentConversationId = task.parentConversationId,
                    status = SubagentStatus.FAILED,
                    report = "Subagent failed: ${e.message}"
                )
            } finally {
                activeJobs.remove(task.id)
            }
        }

        activeJobs[task.id] = job
        return job
    }

    /**
     * Cancels an active task's job.
     */
    fun cancelTask(taskId: String, reason: String = "Cancelled manually"): Boolean {
        val job = activeJobs.remove(taskId)
        if (job != null && job.isActive) {
            job.cancel(CancellationException(reason))
            appendLog(taskId, reason)
            return true
        }
        return false
    }

    /**
     * Appends a log line to a task's log buffer.
     */
    fun appendLog(taskId: String, log: String) {
        val list = taskLogs.getOrPut(taskId) { mutableListOf() }
        synchronized(list) {
            list.add(log)
        }
    }

    /**
     * Returns a snapshot copy of a task's logs.
     */
    fun getLogs(taskId: String): List<String> {
        val list = taskLogs[taskId] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    /**
     * Checks if a task is currently actively executing.
     */
    fun isTaskActive(taskId: String): Boolean {
        return activeJobs[taskId]?.isActive == true
    }
}
